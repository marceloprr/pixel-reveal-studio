package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.audio.ProceduralSoundGenerator;
import com.pixelreveal.batch.BatchImportService.BatchImportResult;
import com.pixelreveal.batch.BatchImportService.ImportRequest;
import com.pixelreveal.batch.BatchImportService.ManifestSource;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.narration.NarrationLibrary;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Full animal batch against the real repository {@code res/} directory.
 * Enabled with {@code PIXEL_REVEAL_RUN_REAL_RES_BATCH=true}. Requires ffmpeg/ffprobe.
 */
@Tag("slow")
@EnabledIfEnvironmentVariable(named = "PIXEL_REVEAL_RUN_REAL_RES_BATCH", matches = "true")
class AnimalBatchRealResTest {
    @TempDir Path temp;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    @Test
    void importAndRenderIntoRealRes() throws Exception {
        Path res = AnimalBatchSmokeTest.REAL_RES;
        assertTrue(Files.isDirectory(res), "res/ missing: " + res);
        assertTrue(Files.isRegularFile(res.resolve("pixel-reveal-batch.json")));

        Path data = temp.resolve("data");
        BatchTestSupport t = new BatchTestSupport(data, res);
        AppProperties props = new AppProperties(
                t.props.storage(),
                new AppProperties.Ffmpeg(env("FFMPEG_PATH", "ffmpeg"), env("FFPROBE_PATH", "ffprobe")),
                new AppProperties.Rendering(1, 180, 30),
                t.props.limits(),
                t.props.resources());
        FfmpegService ffmpeg = new FfmpegService(props);
        ffmpeg.ensureAvailable();

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            NarrationLibrary library = new NarrationLibrary(res.resolve("audio").resolve("narration"));
            TimelineGenerator timelines = new TimelineGenerator(t.localization, new EngagementRules(t.localization),
                    new PaintingOrderService(), library);
            FrameRenderer frames = new FrameRenderer();
            RenderingService rendering = new RenderingService(executor, t.projects, timelines, frames,
                    new AudioMixService(new ProceduralSoundGenerator(),
                            new NarrationService(List.of(new NoOpTextToSpeechProvider())), library),
                    ffmpeg, t.storage, t.profiles, new ThumbnailService(new PaintingOrderService()),
                    new PublishingService(t.mapper), new ContactSheetService(frames), props, t.mapper);
            BatchRenderService renders = new BatchRenderService(rendering, t.storage, props, t.mapper);
            BatchImportService importer = new BatchImportService(t.resolver, t.paths, t.projects, t.images,
                    t.storage, renders);

            ImportRequest request = new ImportRequest();
            request.manifestPath = "pixel-reveal-batch.json";
            request.startRender = true;
            request.duplicatePolicy = BatchImportService.DuplicatePolicy.UPDATE;
            request.overwritePolicy = OverwritePolicy.OVERWRITE;
            BatchImportResult result = importer.importBatch(request, ManifestSource.path(request.manifestPath));
            assertTrue(result.renderStarted, "render should start");
            assertEquals(4, result.projects.size());

            long deadline = System.currentTimeMillis() + 3 * 60 * 60_000L;
            BatchJobState state;
            do {
                Thread.sleep(5_000);
                state = renders.get(result.batchId);
                System.out.printf("batch %s progress=%.0f%% status=%s%n",
                        state.id, state.progress * 100, state.status);
                for (BatchJobState.ChildJob j : state.jobs) {
                    if (j.status == BatchJobState.ChildStatus.RUNNING) {
                        System.out.printf("  rendering %s %s %.0f%% %s%n",
                                j.projectName, j.language, j.progress * 100, j.message);
                    }
                }
            } while ((state.status == BatchJobState.Status.QUEUED || state.status == BatchJobState.Status.RUNNING)
                    && System.currentTimeMillis() < deadline);

            assertEquals(BatchJobState.Status.COMPLETED, state.status,
                    state.jobs.stream().map(j -> j.projectId + "/" + j.language + ": " + j.error).toList().toString());
            assertEquals(8, state.jobs.size());

            for (String folder : List.of("dinosaur", "elephant", "turtle", "lion")) {
                Path dir = res.resolve(folder);
                assertTrue(Files.isDirectory(dir), dir.toString());
                assertTrue(Files.isRegularFile(dir.resolve("processed-artwork.png")), folder + " artwork");
                assertTrue(Files.isRegularFile(dir.resolve("contact-sheet.png")), folder + " contact sheet");
                assertTrue(Files.isRegularFile(dir.resolve("project.json")), folder + " project.json");
                assertTrue(Files.isRegularFile(dir.resolve("publishing-en-US.json")), folder + " publishing EN");
                assertTrue(Files.isRegularFile(dir.resolve("publishing-pt-BR.json")), folder + " publishing PT");
                assertTrue(Files.isRegularFile(dir.resolve(folder + "-challenge-en-US.mp4")), folder + " EN mp4");
                assertTrue(Files.isRegularFile(dir.resolve(folder + "-challenge-pt-BR.mp4")), folder + " PT mp4");
                assertTrue(Files.isRegularFile(dir.resolve(folder + "-challenge-en-US-thumbnail.png")), folder + " EN thumb");
                assertTrue(Files.isRegularFile(dir.resolve(folder + "-challenge-pt-BR-thumbnail.png")), folder + " PT thumb");
            }

            Path summary = res.resolve(BatchRenderService.SUMMARY_FILE);
            assertTrue(Files.isRegularFile(summary), "batch-render-summary.json");

            for (BatchJobState.ChildJob job : state.jobs) {
                Path mp4 = Path.of(job.videoPath);
                assertTrue(Files.size(mp4) > 200_000, mp4.toString());
                String raw = ffmpeg.probe(mp4);
                JsonNode probe = t.mapper.readTree(raw.substring(raw.indexOf('{')));
                boolean h264 = false;
                boolean aac = false;
                int width = 0;
                int height = 0;
                for (JsonNode stream : probe.get("streams")) {
                    String codec = stream.path("codec_name").asText();
                    if ("h264".equals(codec)) {
                        h264 = true;
                        width = stream.path("width").asInt();
                        height = stream.path("height").asInt();
                    }
                    if ("aac".equals(codec)) aac = true;
                }
                assertTrue(h264, "h264 " + mp4);
                assertTrue(aac, "aac " + mp4);
                assertEquals(1080, width, mp4.toString());
                assertEquals(1920, height, mp4.toString());
            }

            // Original source images must remain untouched.
            for (String image : List.of(
                    "Dinossauro Fofo na Selva Colorida-1.png",
                    "Leão Feliz na Savana Colorida-2.png",
                    "Elefante Feliz no Prado Ensolarado-3.png",
                    "Tartaruga Feliz na Praia Colorida-4.png")) {
                assertTrue(Files.isRegularFile(res.resolve(image)), image);
            }
            assertTrue(Files.isRegularFile(res.resolve("pixel-reveal-batch.json")));
        } finally {
            executor.shutdownNow();
        }
    }
}
