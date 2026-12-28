package com.pixelreveal.rendering;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.batch.ContactSheetService;
import com.pixelreveal.batch.OutputFilePolicy;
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
import java.io.IOException;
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
    private final Map<String, RenderOptions> jobOptions = new ConcurrentHashMap<>();
    private final ContactSheetService contactSheets;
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
            ContactSheetService contactSheets,
            AppProperties props,
            ObjectMapper mapper
    ) {
        this.contactSheets = contactSheets;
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
        return start(projectId, languages, null);
    }

    /** Start one parent job (child per language). {@code options == null} keeps the classic renders/ layout. */
    public RenderJob start(String projectId, List<String> languages, RenderOptions options) {
        Project project = projectService.get(projectId);
        if (project.challenges.isEmpty() || project.challenges.getFirst().grid == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Project has no pixel grid to render");
        }
        // Free render slots: cancel prior in-flight jobs for this project (and orphans).
        cancelActiveJobsForProject(projectId);
        List<String> langs = languages == null || languages.isEmpty() ? project.outputLanguages : languages;
        RenderJob parent = newJob(projectId, null, null);
        parent.status = Status.RUNNING;
        parent.update(Stage.VALIDATING, 0.01, "Validating multi-language render");
        for (String lang : langs) {
            RenderJob child = newJob(projectId, lang, parent.id);
            if (options != null) jobOptions.put(child.id, options);
            parent.childJobIds.add(child.id);
            renderingExecutor.execute(() -> runJob(child));
        }
        // Must not use renderingExecutor: with maxConcurrentJobs=1, watchParent would
        // hold the only worker while children stay QUEUED forever (UI looks frozen).
        Thread.ofVirtual().name("render-watch-" + parent.id).start(() -> watchParent(parent));
        return parent;
    }

    /**
     * Queue a single project×language job without cancelling other jobs of the project
     * (batch scheduling). The caller owns pacing; {@code options.onComplete} fires on any terminal state.
     */
    public RenderJob enqueue(String projectId, String language, RenderOptions options) {
        Project project = projectService.get(projectId);
        if (project.challenges.isEmpty() || project.challenges.getFirst().grid == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Project has no pixel grid to render");
        }
        RenderJob job = newJob(projectId, language, null);
        if (options != null) jobOptions.put(job.id, options);
        renderingExecutor.execute(() -> runJob(job));
        return job;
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
        cancelJobTree(job);
    }

    private void cancelActiveJobsForProject(String projectId) {
        for (RenderJob job : jobs.values()) {
            if (!projectId.equals(job.projectId)) continue;
            if (job.status == Status.RUNNING || job.status == Status.QUEUED) {
                cancelJobTree(job);
            }
        }
    }

    private void cancelJobTree(RenderJob job) {
        job.cancelRequested.set(true);
        job.status = Status.CANCELLED;
        job.update(job.stage, job.progress, "Cancellation requested");
        for (String childId : job.childJobIds) {
            RenderJob child = jobs.get(childId);
            if (child != null) {
                child.cancelRequested.set(true);
                child.status = Status.CANCELLED;
                child.update(child.stage, child.progress, "Cancellation requested");
            }
        }
    }

    public RenderJob retry(String id) {
        RenderJob old = get(id);
        RenderOptions options = jobOptions.get(old.id);
        if (old.language == null) {
            return start(old.projectId, null, options);
        }
        RenderJob job = newJob(old.projectId, old.language, old.parentId);
        if (options != null) jobOptions.put(job.id, options);
        renderingExecutor.execute(() -> runJob(job));
        return job;
    }

    private void watchParent(RenderJob parent) {
        String lastFingerprint = "";
        while (true) {
            boolean allDone = true;
            double sum = 0;
            int failed = 0;
            int cancelled = 0;
            int queued = 0;
            Stage worstStage = Stage.DONE;
            StringBuilder summary = new StringBuilder();
            for (String childId : parent.childJobIds) {
                RenderJob child = jobs.get(childId);
                if (child == null) continue;
                sum += child.progress;
                if (child.status == Status.RUNNING || child.status == Status.QUEUED) allDone = false;
                if (child.status == Status.QUEUED) queued++;
                if (child.status == Status.FAILED) failed++;
                if (child.status == Status.CANCELLED) cancelled++;
                if (child.status == Status.RUNNING || child.status == Status.QUEUED) {
                    if (stageOrder(child.stage) < stageOrder(worstStage)) {
                        worstStage = child.stage;
                    }
                }
                if (!summary.isEmpty()) summary.append(" · ");
                summary.append(child.language == null ? "?" : child.language)
                        .append(' ')
                        .append(child.status.name())
                        .append(' ')
                        .append(Math.round(child.progress * 100))
                        .append('%');
            }
            parent.progress = parent.childJobIds.isEmpty() ? 1 : sum / parent.childJobIds.size();
            parent.updatedAt = Instant.now();
            if (!allDone) {
                parent.stage = worstStage == Stage.DONE ? Stage.VALIDATING : worstStage;
                parent.message = queued > 0
                        ? "Waiting for free render slot (" + summary + ")"
                        : summary.toString();
            }
            // Only push SSE when something actually changed (avoids identical event spam).
            String fingerprint = parent.status + "|" + parent.stage + "|"
                    + Math.round(parent.progress * 1000) + "|" + parent.message;
            if (!fingerprint.equals(lastFingerprint)) {
                lastFingerprint = fingerprint;
                for (RenderJob.ProgressListener l : parent.listeners) {
                    l.onProgress(parent);
                }
            }
            if (allDone) {
                if (cancelled == parent.childJobIds.size()) parent.status = Status.CANCELLED;
                else if (failed > 0) parent.status = Status.FAILED;
                else {
                    parent.status = Status.COMPLETED;
                    parent.update(Stage.DONE, 1.0, "All languages completed");
                }
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static int stageOrder(Stage stage) {
        return switch (stage) {
            case VALIDATING -> 0;
            case PREPARING_ASSETS -> 1;
            case GENERATING_AUDIO -> 2;
            case GENERATING_TIMELINE -> 3;
            case PREPARING_AUDIO -> 4;
            case RENDERING_FRAMES -> 5;
            case MIXING_AUDIO -> 6;
            case ENCODING_VIDEO -> 7;
            case COMBINING_AV -> 8;
            case VALIDATING_OUTPUT -> 9;
            case PREPARING_DOWNLOADS -> 10;
            case DONE -> 11;
        };
    }

    private void runJob(RenderJob job) {
        Path work = null;
        Process ffmpeg = null;
        RenderOptions options = jobOptions.get(job.id);
        boolean batchMode = options != null && options.outputDirectory() != null;
        try {
            if (job.cancelRequested.get()) {
                job.status = Status.CANCELLED;
                job.update(job.stage, job.progress, "Cancelled before start");
                return;
            }
            job.status = Status.RUNNING;
            log.info("Render {} started language={}", job.id, job.language);
            job.update(Stage.VALIDATING, 0.02, "Validating configuration");

            Project project = projectService.get(job.projectId);
            ChannelProfile profile = resolveProfile(project, job.language);

            Path batchDir = null;
            Path videoDir = null;
            String batchBase = null;
            OutputFilePolicy.Target batchTarget = null;
            if (batchMode) {
                batchDir = options.outputDirectory().toAbsolutePath().normalize();
                videoDir = options.effectiveVideoDirectory().toAbsolutePath().normalize();
                String base = options.filenameBase() != null && !options.filenameBase().isBlank()
                        ? options.filenameBase()
                        : RenderOptions.applyPattern(options.filenamePattern(), project.externalId != null
                                ? project.externalId : project.id, project.name, job.language);
                batchBase = RenderOptions.sanitizeFileStem(base);
                Files.createDirectories(batchDir);
                Files.createDirectories(videoDir);
                batchTarget = OutputFilePolicy.resolveTargetPath(videoDir.resolve(batchBase + ".mp4"),
                        options.overwritePolicy());
                String currentFingerprint = computeFingerprint(project, job.language);
                if (batchTarget.skipped() && isFingerprintUnchanged(batchDir, batchBase, currentFingerprint)) {
                    Path existing = batchTarget.path();
                    job.skipped = true;
                    job.outputVideoPath = existing.toString();
                    Path existingThumb = batchDir.resolve(batchBase + "-thumbnail.png");
                    if (Files.exists(existingThumb)) job.outputThumbnailPath = existingThumb.toString();
                    Path existingMeta = batchDir.resolve("publishing-" + job.language + ".json");
                    if (Files.exists(existingMeta)) job.metadataPath = existingMeta.toString();
                    Path existingSheet = batchDir.resolve("contact-sheet.png");
                    if (!Files.exists(existingSheet)) existingSheet = batchDir.resolve(batchBase + "-contact-sheet.png");
                    if (Files.exists(existingSheet)) job.contactSheetPath = existingSheet.toString();
                    job.status = Status.COMPLETED;
                    job.update(Stage.DONE, 1.0, "Skipped — unchanged output already exists");
                    log.info("Render {} skipped, unchanged output exists: {}", job.id, existing);
                    return;
                } else if (batchTarget.skipped()) {
                    // Existing output is stale (project config or audio changed) — re-render in place.
                    batchTarget = OutputFilePolicy.resolveTargetPath(videoDir.resolve(batchBase + ".mp4"),
                            OutputFilePolicy.OverwritePolicy.OVERWRITE);
                }
                batchBase = OutputFilePolicy.stem(batchTarget.path());
            }

            ffmpegService.ensureAvailable();
            if (job.cancelRequested.get()) return;

            job.update(Stage.PREPARING_ASSETS, 0.05, "Preparing assets");
            work = storage.tempDir().resolve(job.id);
            Files.createDirectories(work);

            job.update(Stage.GENERATING_TIMELINE, 0.1, "Building timeline");
            Timeline timeline = timelineGenerator.generate(project, job.language);
            mapper.writerWithDefaultPrettyPrinter().writeValue(work.resolve("timeline.json").toFile(), timeline);
            if (job.cancelRequested.get()) return;

            job.update(Stage.MIXING_AUDIO, 0.18, "Mixing audio layers");
            Path audioWav = work.resolve("audio.wav");
            var audio = project.challenges.getFirst().audio;
            int throttle = audio.throttleMs;
            audioMixService.mixTimeline(timeline, audioWav, throttle, audio);

            Path silentVideo = work.resolve("video-silent.mp4");
            int fps = project.video.fps;
            int width = project.video.width & ~1;
            int height = project.video.height & ~1;
            if (width != project.video.width || height != project.video.height) {
                log.warn("Adjusting encode size from {}x{} to even {}x{} for libx264",
                        project.video.width, project.video.height, width, height);
            }
            int totalFrames = Math.max(1, (int) Math.ceil(timeline.durationMs / 1000.0 * fps));
            int expectedFrameBytes = width * height * 3;
            log.info("Render {} language={} encoding {} frames at {}x{}@{}fps (this can take several minutes)",
                    job.id, job.language, totalFrames, width, height, fps);
            job.update(Stage.RENDERING_FRAMES, 0.25, "Rendering frame 0/" + totalFrames);
            Process encodeProc = ffmpegService.startFrameEncode(silentVideo, width, height, fps);
            ffmpeg = encodeProc;
            // Drain FFmpeg stdout/stderr while writing frames — otherwise the pipe buffer
            // fills, FFmpeg blocks/exits, and Java fails with "O pipe está sendo fechado".
            StringBuilder ffmpegLog = new StringBuilder();
            Thread drain = Thread.ofVirtual().name("ffmpeg-drain-" + job.id).start(() -> {
                try {
                    byte[] buf = encodeProc.getInputStream().readAllBytes();
                    ffmpegLog.append(new String(buf));
                } catch (Exception ignored) {
                }
            });
            try {
                try (OutputStream stdin = encodeProc.getOutputStream()) {
                    for (int i = 0; i < totalFrames; i++) {
                        if (job.cancelRequested.get()) {
                            encodeProc.destroyForcibly();
                            job.status = Status.CANCELLED;
                            return;
                        }
                        long timeMs = (long) (i * 1000.0 / fps);
                        Challenge challenge = frameRenderer.challengeAt(project, timeline, timeMs);
                        var painted = frameRenderer.paintedAt(timeline, challenge.id, timeMs);
                        BufferedImage frame = frameRenderer.renderFrame(project, challenge, timeline, timeMs, profile, painted);
                        if (frame.getWidth() != width || frame.getHeight() != height) {
                            BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
                            java.awt.Graphics2D g = scaled.createGraphics();
                            g.drawImage(frame, 0, 0, width, height, null);
                            g.dispose();
                            frame = scaled;
                        }
                        byte[] bytes = ((DataBufferByte) frame.getRaster().getDataBuffer()).getData();
                        if (bytes.length != expectedFrameBytes) {
                            throw new IllegalStateException(
                                    "Frame byte size mismatch: got " + bytes.length + " expected " + expectedFrameBytes);
                        }
                        stdin.write(bytes);
                        if (i % 30 == 0 || i + 1 == totalFrames) {
                            double p = 0.25 + 0.45 * ((double) i / totalFrames);
                            job.update(Stage.RENDERING_FRAMES, p, "Frame " + i + "/" + totalFrames);
                            if (i % 90 == 0) {
                                log.info("Render {} language={} frame {}/{}", job.id, job.language, i, totalFrames);
                            }
                        }
                    }
                } catch (IOException pipeError) {
                    try { drain.join(2_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    throw new IllegalStateException(
                            "FFmpeg pipe closed while writing frames: " + pipeError.getMessage()
                                    + (ffmpegLog.isEmpty() ? "" : "\n" + ffmpegLog),
                            pipeError);
                }
                try { drain.join(15_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                int code = encodeProc.waitFor();
                ffmpeg = null;
                if (code != 0) {
                    throw new IllegalStateException("FFmpeg encode failed (exit " + code + "): " + ffmpegLog);
                }
            } finally {
                if (drain.isAlive()) {
                    drain.interrupt();
                }
            }

            job.update(Stage.ENCODING_VIDEO, 0.72, "Encoding video & AAC audio");
            Path finalVideo;
            Path thumb = null;
            Path meta = null;
            if (batchMode) {
                // Encode into the work dir, validate, then publish via temp sibling + atomic move.
                Path combined = work.resolve("final.mp4");
                ffmpegService.combineAv(silentVideo, audioWav, combined, timeline.durationMs, pct -> {
                    double p = 0.72 + 0.18 * Math.max(0.0, Math.min(1.0, pct));
                    job.update(Stage.ENCODING_VIDEO, p, "Encoding video " + Math.round(pct * 100) + "%");
                });
                job.update(Stage.VALIDATING_OUTPUT, 0.92, "Validating output with FFprobe");
                validateProbe(mapper, ffmpegService.probe(combined), width, height, timeline.durationMs);
                if (job.cancelRequested.get()) return;

                job.update(Stage.PREPARING_DOWNLOADS, 0.96, "Publishing output files");
                finalVideo = batchTarget.path();
                OutputFilePolicy.publish(combined, finalVideo);
                writeFingerprint(batchDir, batchBase, computeFingerprint(project, job.language));
                if (options.produceThumbnail()) {
                    thumb = batchDir.resolve(batchBase + "-thumbnail.png");
                    Path thumbFinal = thumb;
                    OutputFilePolicy.writeAtomically(thumbFinal, tmp ->
                            thumbnails.generate(project, challengeSafe(project), job.language, profile, tmp));
                }
                if (options.writePublishingMetadata()) {
                    Path workMeta = work.resolve("publishing-" + job.language + ".json");
                    publishing.export(project, job.language, finalVideo.getFileName().toString(),
                            thumb == null ? null : thumb.getFileName().toString(), workMeta);
                    meta = batchDir.resolve(workMeta.getFileName());
                    OutputFilePolicy.publish(workMeta, meta);
                    Path workTxt = work.resolve("publishing-" + job.language + ".txt");
                    if (Files.exists(workTxt)) {
                        OutputFilePolicy.publish(workTxt, batchDir.resolve(workTxt.getFileName()));
                    }
                }
                if (options.produceContactSheet()) {
                    Path sheet = batchDir.resolve("contact-sheet.png");
                    contactSheets.write(project, timeline, profile, sheet);
                    job.contactSheetPath = sheet.toString();
                }
            } else {
                String baseName = storage.sanitizeFilename(project.name) + "-" + job.language;
                Path outDir = storage.rendersDir().resolve(project.id).resolve(job.id);
                Files.createDirectories(outDir);
                finalVideo = outDir.resolve(baseName + ".mp4");
                ffmpegService.combineAv(silentVideo, audioWav, finalVideo);

                job.update(Stage.VALIDATING_OUTPUT, 0.9, "Validating output");
                String probe = ffmpegService.probe(finalVideo);
                Files.writeString(outDir.resolve("ffprobe.json"), probe);

                job.update(Stage.PREPARING_DOWNLOADS, 0.95, "Preparing downloads");
                thumb = outDir.resolve(baseName + "-thumbnail.png");
                thumbnails.generate(project, challengeSafe(project), job.language, profile, thumb);
                meta = outDir.resolve(baseName + "-metadata.json");
                publishing.export(project, job.language, finalVideo.getFileName().toString(), thumb.getFileName().toString(), meta);
            }

            job.outputVideoPath = finalVideo.toString();
            job.outputThumbnailPath = thumb == null ? null : thumb.toString();
            job.metadataPath = meta == null ? null : meta.toString();
            job.status = Status.COMPLETED;
            job.update(Stage.DONE, 1.0, "Render completed");

            ExportRecord record = new ExportRecord();
            record.id = job.id;
            record.createdAt = Instant.now();
            record.language = job.language;
            record.videoPath = job.outputVideoPath;
            record.thumbnailPath = job.outputThumbnailPath;
            record.status = "COMPLETED";
            // Parallel language jobs must not race the same project.json
            projectService.appendExportRecord(project.id, record);

            log.info("Render {} completed: {}", job.id, finalVideo);
        } catch (Exception e) {
            log.error("Render failed {}", job.id, e);
            job.status = job.cancelRequested.get() ? Status.CANCELLED : Status.FAILED;
            job.error = e.getMessage();
            job.update(job.stage, job.progress, "Failed: " + e.getMessage());
            if (ffmpeg != null) ffmpeg.destroyForcibly();
        } finally {
            if (job.cancelRequested.get() && job.status == Status.RUNNING) {
                job.status = Status.CANCELLED;
                job.update(job.stage, job.progress, "Cancelled");
            }
            if (work != null) {
                try { storage.deleteRecursive(work); } catch (Exception ignored) {}
            }
            if (options != null && options.onComplete() != null) {
                try {
                    options.onComplete().accept(job);
                } catch (Exception e) {
                    log.warn("Render {} onComplete callback failed: {}", job.id, e.toString());
                }
            }
        }
    }

    /**
     * Validate ffprobe JSON (from {@link FfmpegService#probe}): h264 video at the expected size,
     * aac audio, and a duration close to the timeline.
     */
    static void validateProbe(ObjectMapper mapper, String probeOutput, int width, int height, long expectedMs) {
        List<String> problems = new ArrayList<>();
        try {
            int start = probeOutput.indexOf('{');
            if (start < 0) throw new IllegalStateException("ffprobe returned no JSON");
            var root = mapper.readTree(probeOutput.substring(start));
            boolean video = false;
            boolean audio = false;
            for (var stream : root.path("streams")) {
                String codec = stream.path("codec_name").asText("");
                if (stream.has("width") && stream.path("width").asInt() > 0) {
                    video = true;
                    if (!"h264".equalsIgnoreCase(codec)) problems.add("video codec " + codec + " (expected h264)");
                    if (stream.path("width").asInt() != width || stream.path("height").asInt() != height) {
                        problems.add("resolution " + stream.path("width").asInt() + "x" + stream.path("height").asInt()
                                + " (expected " + width + "x" + height + ")");
                    }
                } else if ("aac".equalsIgnoreCase(codec)) {
                    audio = true;
                }
            }
            if (!video) problems.add("no video stream");
            if (!audio) problems.add("no aac audio stream");
            double seconds = root.path("format").path("duration").asDouble(0);
            double expected = expectedMs / 1000.0;
            double tolerance = Math.max(1.5, expected * 0.05);
            if (seconds <= 0) problems.add("missing duration");
            else if (Math.abs(seconds - expected) > tolerance) {
                problems.add(String.format("duration %.2fs (expected ~%.2fs)", seconds, expected));
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Output validation failed: cannot parse ffprobe output: " + e.getMessage(), e);
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Output validation failed: " + String.join("; ", problems));
        }
    }

    private String computeFingerprint(Project project, String language) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            // Hash deterministic content only — exclude ephemeral UUIDs (project.id, imageAssetId)
            // so re-importing the same unchanged manifest skips already completed videos.
            md.update((String.valueOf(project.name) + "|" + language + "|").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (project.video != null) md.update(mapper.writeValueAsBytes(project.video));
            if (project.engagement != null) md.update(mapper.writeValueAsBytes(project.engagement));
            if (!project.challenges.isEmpty()) {
                Challenge ch = project.challenges.getFirst();
                md.update((ch.gridWidth + "x" + ch.gridHeight + "|").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (ch.grid != null) md.update(mapper.writeValueAsBytes(ch.grid));
                if (ch.palette != null) md.update(mapper.writeValueAsBytes(ch.palette));
                if (ch.audio != null) md.update(mapper.writeValueAsBytes(ch.audio));
                if (ch.quiz != null) md.update(mapper.writeValueAsBytes(ch.quiz));
                if (ch.animation != null) md.update(mapper.writeValueAsBytes(ch.animation));
                if (ch.finalReveal != null) md.update(mapper.writeValueAsBytes(ch.finalReveal));
                if (ch.localized != null && ch.localized.containsKey(language)) {
                    md.update(mapper.writeValueAsBytes(ch.localized.get(language)));
                }
            }
            byte[] dig = md.digest();
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isFingerprintUnchanged(Path batchDir, String base, String current) {
        if (batchDir == null || base == null || current == null || current.isBlank()) return true;
        Path fp = batchDir.resolve(base + ".fingerprint");
        if (!Files.isRegularFile(fp)) return true; // backward compatible with outputs without fingerprint
        try {
            return current.equals(Files.readString(fp).trim());
        } catch (Exception e) {
            return true;
        }
    }

    private static void writeFingerprint(Path batchDir, String base, String fingerprint) {
        if (batchDir == null || base == null || fingerprint == null || fingerprint.isBlank()) return;
        try {
            Files.writeString(batchDir.resolve(base + ".fingerprint"), fingerprint);
        } catch (Exception ignored) {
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
