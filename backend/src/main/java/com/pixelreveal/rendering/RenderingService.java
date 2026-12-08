package com.pixelreveal.rendering;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.ExportRecord;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.publishing.PublishingService;
import com.pixelreveal.storage.StorageService;
import com.pixelreveal.thumbnail.ThumbnailService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.rendering.RenderJob.Stage;
import com.pixelreveal.rendering.RenderJob.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

@Service
public class RenderingService {
    private static final Logger log = LoggerFactory.getLogger(RenderingService.class);

    private final Map<String, RenderJob> jobs = new ConcurrentHashMap<>();
    private final Executor renderingExecutor;
    private final ProjectService projectService;
    private final TimelineGenerator timelineGenerator;
    private final FrameRenderer frameRenderer;
    private final AudioMixService audioMixService;
    private final FfmpegService ffmpegService;
    private final StorageService storage;
    private final ChannelProfileService channelProfiles;
    private final ThumbnailService thumbnails;
    private final PublishingService publishing;
    private final AppProperties props;
    private final ObjectMapper mapper;

    public RenderingService(
            @Qualifier("renderingExecutor") Executor renderingExecutor,
            ProjectService projectService,
            TimelineGenerator timelineGenerator,
            FrameRenderer frameRenderer,
            AudioMixService audioMixService,
            FfmpegService ffmpegService,
            StorageService storage,
            ChannelProfileService channelProfiles,
            ThumbnailService thumbnails,
            PublishingService publishing,
            AppProperties props,
            ObjectMapper mapper
    ) {
        this.renderingExecutor = renderingExecutor;
        this.projectService = projectService;
        this.timelineGenerator = timelineGenerator;
        this.frameRenderer = frameRenderer;
        this.audioMixService = audioMixService;
        this.ffmpegService = ffmpegService;
        this.storage = storage;
        this.channelProfiles = channelProfiles;
        this.thumbnails = thumbnails;
        this.publishing = publishing;
        this.props = props;
        this.mapper = mapper;
    }

    public RenderJob start(String projectId, List<String> languages) {
        Project project = projectService.get(projectId);
        if (project.challenges.isEmpty() || project.challenges.getFirst().grid == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Project has no pixel grid to render");
        }
        List<String> langs = languages == null || languages.isEmpty() ? project.outputLanguages : languages;
        RenderJob parent = newJob(projectId, null, null);
        parent.status = Status.RUNNING;
        parent.update(Stage.VALIDATING, 0.01, "Validating multi-language render");
        for (String lang : langs) {
            RenderJob child = newJob(projectId, lang, parent.id);
            parent.childJobIds.add(child.id);
            renderingExecutor.execute(() -> runJob(child));
        }
        renderingExecutor.execute(() -> watchParent(parent));
        return parent;
    }

    public RenderJob get(String id) {
        RenderJob job = jobs.get(id);
        if (job == null) throw new ApiException(HttpStatus.NOT_FOUND, "Render job not found");
        return job;
    }

    public List<RenderJob> list() {
        return new ArrayList<>(jobs.values());
    }

    public void cancel(String id) {
        RenderJob job = get(id);
        job.cancelRequested.set(true);
        job.status = Status.CANCELLED;
        job.update(job.stage, job.progress, "Cancellation requested");
        for (String childId : job.childJobIds) {
            RenderJob child = jobs.get(childId);
            if (child != null) {
                child.cancelRequested.set(true);
                child.status = Status.CANCELLED;
            }
        }
    }

    public RenderJob retry(String id) {
        RenderJob old = get(id);
        if (old.language == null) {
            return start(old.projectId, null);
        }
        RenderJob job = newJob(old.projectId, old.language, old.parentId);
        renderingExecutor.execute(() -> runJob(job));
        return job;
    }

    private void watchParent(RenderJob parent) {
        while (true) {
            boolean allDone = true;
            double sum = 0;
            int failed = 0;
            int cancelled = 0;
            for (String childId : parent.childJobIds) {
                RenderJob child = jobs.get(childId);
                if (child == null) continue;
                sum += child.progress;
                if (child.status == Status.RUNNING || child.status == Status.QUEUED) allDone = false;
                if (child.status == Status.FAILED) failed++;
                if (child.status == Status.CANCELLED) cancelled++;
            }
            parent.progress = parent.childJobIds.isEmpty() ? 1 : sum / parent.childJobIds.size();
            parent.updatedAt = Instant.now();
            parent.message = "Multi-language progress";
            for (RenderJob.ProgressListener l : parent.listeners) l.onProgress(parent);
            if (allDone) {
                if (cancelled == parent.childJobIds.size()) parent.status = Status.CANCELLED;
                else if (failed > 0) parent.status = Status.FAILED;
                else {
                    parent.status = Status.COMPLETED;
                    parent.update(Stage.DONE, 1.0, "All languages completed");
                }
                return;
            }
            try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    private void runJob(RenderJob job) {
        Path work = null;
        Process ffmpeg = null;
        try {
            job.status = Status.RUNNING;
            job.update(Stage.VALIDATING, 0.02, "Validating configuration");
            ffmpegService.ensureAvailable();
            if (job.cancelRequested.get()) return;

            Project project = projectService.get(job.projectId);
            ChannelProfile profile = resolveProfile(project, job.language);

            job.update(Stage.PREPARING_ASSETS, 0.05, "Preparing assets");
            work = storage.tempDir().resolve(job.id);
            Files.createDirectories(work);

            job.update(Stage.GENERATING_TIMELINE, 0.1, "Generating timeline");
            Timeline timeline = timelineGenerator.generate(project, job.language);
            mapper.writerWithDefaultPrettyPrinter().writeValue(work.resolve("timeline.json").toFile(), timeline);
            if (job.cancelRequested.get()) return;

            job.update(Stage.PREPARING_AUDIO, 0.18, "Preparing audio");
            Path audioWav = work.resolve("audio.wav");
            int throttle = project.challenges.getFirst().audio.throttleMs;
            audioMixService.mixTimeline(timeline, audioWav, throttle);

            job.update(Stage.RENDERING_FRAMES, 0.25, "Rendering frames");
            Path silentVideo = work.resolve("video-silent.mp4");
            int fps = project.video.fps;
            int totalFrames = Math.max(1, (int) Math.ceil(timeline.durationMs / 1000.0 * fps));
            ffmpeg = ffmpegService.startFrameEncode(silentVideo, project.video.width, project.video.height, fps);
            try (OutputStream stdin = ffmpeg.getOutputStream()) {
                for (int i = 0; i < totalFrames; i++) {
                    if (job.cancelRequested.get()) {
                        ffmpeg.destroyForcibly();
                        job.status = Status.CANCELLED;
                        return;
                    }
                    long timeMs = (long) (i * 1000.0 / fps);
                    Challenge challenge = frameRenderer.challengeAt(project, timeline, timeMs);
                    var painted = frameRenderer.paintedAt(timeline, challenge.id, timeMs);
                    BufferedImage frame = frameRenderer.renderFrame(project, challenge, timeline, timeMs, profile, painted);
                    byte[] bytes = ((DataBufferByte) frame.getRaster().getDataBuffer()).getData();
                    stdin.write(bytes);
                    if (i % 10 == 0) {
                        double p = 0.25 + 0.45 * ((double) i / totalFrames);
                        job.update(Stage.RENDERING_FRAMES, p, "Frame " + i + "/" + totalFrames);
                    }
                }
            }
            String ffmpegLog = new String(ffmpeg.getInputStream().readAllBytes());
            int code = ffmpeg.waitFor();
            ffmpeg = null;
            if (code != 0) {
                throw new IllegalStateException("FFmpeg encode failed: " + ffmpegLog);
            }

            job.update(Stage.COMBINING_AV, 0.78, "Combining audio and video");
            String baseName = storage.sanitizeFilename(project.name) + "-" + job.language;
            Path outDir = storage.rendersDir().resolve(project.id).resolve(job.id);
            Files.createDirectories(outDir);
            Path finalVideo = outDir.resolve(baseName + ".mp4");
            ffmpegService.combineAv(silentVideo, audioWav, finalVideo);

            job.update(Stage.VALIDATING_OUTPUT, 0.9, "Validating output");
            String probe = ffmpegService.probe(finalVideo);
            Files.writeString(outDir.resolve("ffprobe.json"), probe);

            job.update(Stage.PREPARING_DOWNLOADS, 0.95, "Preparing downloads");
            Path thumb = outDir.resolve(baseName + "-thumbnail.png");
            thumbnails.generate(project, challengeSafe(project), job.language, profile, thumb);
            Path meta = outDir.resolve(baseName + "-metadata.json");
            publishing.export(project, job.language, finalVideo.getFileName().toString(), thumb.getFileName().toString(), meta);

            job.outputVideoPath = finalVideo.toString();
            job.outputThumbnailPath = thumb.toString();
            job.metadataPath = meta.toString();
            job.status = Status.COMPLETED;
            job.update(Stage.DONE, 1.0, "Render completed");

            ExportRecord record = new ExportRecord();
            record.id = job.id;
            record.createdAt = Instant.now();
            record.language = job.language;
            record.videoPath = job.outputVideoPath;
            record.thumbnailPath = job.outputThumbnailPath;
            record.status = "COMPLETED";
            project.exportHistory.add(record);
            projectService.save(project);

            log.info("Render {} completed: {}", job.id, finalVideo);
        } catch (Exception e) {
            log.error("Render failed {}", job.id, e);
            job.status = job.cancelRequested.get() ? Status.CANCELLED : Status.FAILED;
            job.error = e.getMessage();
            job.update(job.stage, job.progress, "Failed: " + e.getMessage());
            if (ffmpeg != null) ffmpeg.destroyForcibly();
        } finally {
            if (work != null) {
                try { storage.deleteRecursive(work); } catch (Exception ignored) {}
            }
        }
    }

    private Challenge challengeSafe(Project project) {
        return project.challenges.getFirst();
    }

    private ChannelProfile resolveProfile(Project project, String language) {
        String id = project.languageChannelProfileIds.getOrDefault(language, project.channelProfileId);
        if (id == null) return channelProfiles.defaultForLanguage(language);
        return channelProfiles.get(id);
    }

    private RenderJob newJob(String projectId, String language, String parentId) {
        RenderJob job = new RenderJob();
        job.id = Ids.newId();
        job.projectId = projectId;
        job.language = language;
        job.parentId = parentId;
        jobs.put(job.id, job);
        return job;
    }

    public Optional<Path> videoPath(String jobId) {
        RenderJob job = get(jobId);
        if (job.outputVideoPath == null) return Optional.empty();
        return Optional.of(Path.of(job.outputVideoPath));
    }

    public Optional<Path> thumbPath(String jobId) {
        RenderJob job = get(jobId);
        if (job.outputThumbnailPath == null) return Optional.empty();
        return Optional.of(Path.of(job.outputThumbnailPath));
    }

    public Optional<Path> metaPath(String jobId) {
        RenderJob job = get(jobId);
        if (job.metadataPath == null) return Optional.empty();
        return Optional.of(Path.of(job.metadataPath));
    }
}
