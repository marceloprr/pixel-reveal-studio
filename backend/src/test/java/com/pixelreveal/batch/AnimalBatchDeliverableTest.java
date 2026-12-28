package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.audio.ProceduralSoundGenerator;
import com.pixelreveal.batch.BatchImportService.BatchImportResult;
import com.pixelreveal.batch.BatchImportService.ImportRequest;
import com.pixelreveal.batch.BatchImportService.ImportedProject;
import com.pixelreveal.batch.BatchImportService.ManifestSource;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.publishing.PublishingService;
import com.pixelreveal.rendering.FfmpegService;
import com.pixelreveal.rendering.FrameRenderer;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.thumbnail.ThumbnailService;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Renders every MP4 of the real animal batch (4 projects x en-US + pt-BR) through the real pipeline.
 * Needs FFmpeg/FFprobe and takes several minutes, so it only runs when
 * {@code PIXEL_REVEAL_RUN_FULL_BATCH=true}. Optional: {@code FFMPEG_PATH}, {@code FFPROBE_PATH},
 * {@code PIXEL_REVEAL_BATCH_OUTPUT} (default {@code ../samples/animal-batch}).
 */
@Tag("slow")
@EnabledIfEnvironmentVariable(named = "PIXEL_REVEAL_RUN_FULL_BATCH", matches = "true")
class AnimalBatchDeliverableTest {
    @TempDir Path temp;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    @Test
    void rendersAllAnimalMp4s() throws Exception {
        Path res = temp.resolve("res");
        Files.createDirectories(res);
        try (Stream<Path> files = Files.list(AnimalBatchSmokeTest.REAL_RES)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                Files.copy(f, res.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        BatchTestSupport t = new BatchTestSupport(temp.resolve("data"), res);
        AppProperties props = new AppProperties(t.props.storage(),
                new AppProperties.Ffmpeg(env("FFMPEG_PATH", "ffmpeg"), env("FFPROBE_PATH", "ffprobe")),
                new AppProperties.Rendering(1, 10, 30), t.props.limits(), t.props.resources());
        FfmpegService ffmpeg = new FfmpegService(props);
        ffmpeg.ensureAvailable();

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            TimelineGenerator timelines = new TimelineGenerator(t.localization, new EngagementRules(t.localization),
                    new PaintingOrderService());
            FrameRenderer frames = new FrameRenderer();
            RenderingService rendering = new RenderingService(executor, t.projects, timelines, frames,
                    new AudioMixService(new ProceduralSoundGenerator(),
                            new NarrationService(List.of(new NoOpTextToSpeechProvider()))),
                    ffmpeg, t.storage, t.profiles, new ThumbnailService(new PaintingOrderService()),
                    new PublishingService(t.mapper), new ContactSheetService(frames), props, t.mapper);
            BatchRenderService renders = new BatchRenderService(rendering, t.storage, props, t.mapper);
            BatchImportService importer = new BatchImportService(t.resolver, t.paths, t.projects, t.images,
                    t.storage, renders);

            ImportRequest request = new ImportRequest();
            request.manifestPath = "pixel-reveal-batch.json";
            request.startRender = true;
            BatchImportResult result = importer.importBatch(request, ManifestSource.path(request.manifestPath));
            assertTrue(result.renderStarted);

            long deadline = System.currentTimeMillis() + 60 * 60_000L;
            BatchJobState state;
            do {
                Thread.sleep(2_000);
                state = renders.get(result.batchId);
            } while ((state.status == BatchJobState.Status.QUEUED || state.status == BatchJobState.Status.RUNNING)
                    && System.currentTimeMillis() < deadline);

            assertEquals(BatchJobState.Status.COMPLETED, state.status,
                    state.jobs.stream().map(j -> j.projectId + "/" + j.language + ": " + j.error).toList().toString());
            assertEquals(8, state.jobs.size());

            Path target = Path.of(env("PIXEL_REVEAL_BATCH_OUTPUT", "../samples/animal-batch")).toAbsolutePath().normalize();
            Files.createDirectories(target);
            for (BatchJobState.ChildJob job : state.jobs) {
                Path mp4 = Path.of(job.videoPath);
                assertTrue(Files.size(mp4) > 200_000, mp4.toString());
                String raw = ffmpeg.probe(mp4);
                JsonNode probe = t.mapper.readTree(raw.substring(raw.indexOf('{')));
                JsonNode video = null;
                boolean audio = false;
                for (JsonNode s : probe.get("streams")) {
                    if ("video".equals(s.path("codec_type").asText()) || s.has("width")) video = s;
                    if ("aac".equals(s.path("codec_name").asText())) audio = true;
                }
                assertNotNull(video, mp4.toString());
                assertEquals("h264", video.path("codec_name").asText());
                assertEquals(1080, video.path("width").asInt());
                assertEquals(1920, video.path("height").asInt());
                assertTrue(audio, "aac audio in " + mp4);
                assertTrue(probe.path("format").path("duration").asDouble() >= 20, mp4.toString());

                Path dest = target.resolve(Path.of(job.outputDirectory).getFileName());
                Files.createDirectories(dest);
                Files.copy(mp4, dest.resolve(mp4.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
            for (ImportedProject ip : result.projects) {
                assertTrue(Files.isDirectory(Path.of(ip.outputDirectory)));
            }
            Path summary = Path.of(state.summaryDirectory).resolve(BatchRenderService.SUMMARY_FILE);
            assertTrue(Files.exists(summary), "summary written: " + summary);
        } finally {
            executor.shutdownNow();
        }
    }
}
