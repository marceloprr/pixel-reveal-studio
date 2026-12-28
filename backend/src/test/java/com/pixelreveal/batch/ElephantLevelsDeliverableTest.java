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
import com.pixelreveal.narration.NarrationAssetService;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.publishing.PublishingService;
import com.pixelreveal.rendering.FfmpegService;
import com.pixelreveal.rendering.FrameRenderer;
import com.pixelreveal.rendering.OriginalArtworkService;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.thumbnail.ThumbnailService;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Renders the three English elephant difficulty videos from
 * {@code res/elephant-english-levels_20261211.json} through the real pipeline (in a temp copy of res/), validates them
 * with FFprobe and copies the outputs to {@code res/elephant/}.
 * Runs only with {@code PIXEL_REVEAL_RENDER_ELEPHANT=true}; frames for inspection go to {@code target/elephant-frames}.
 */
@Tag("slow")
@EnabledIfEnvironmentVariable(named = "PIXEL_REVEAL_RENDER_ELEPHANT", matches = "true")
class ElephantLevelsDeliverableTest {
    static final Path REAL_RES = ElephantLevelsManifestTest.REAL_RES;
    static final String MANIFEST = ElephantLevelsManifestTest.DATED_MANIFEST;
    static final String SOUNDTRACK = "audio/music/pixel-reveal-theme-2.wav";
    static final List<String> LEVELS = List.of("easy", "medium", "hard");

    @TempDir Path temp;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    @Test
    void rendersEasyMediumHardEnglishElephantVideos() throws Exception {
        Path res = temp.resolve("res");
        Files.createDirectories(res.resolve("audio/music"));
        for (String f : List.of(MANIFEST, ElephantLevelsManifestTest.IMAGE)) {
            Files.copy(REAL_RES.resolve(f), res.resolve(f));
        }
        BatchTestSupport.copyNarrationLibrary(res);
        Files.copy(REAL_RES.resolve("audio/narration/pixel-reveal-en-US.mp3"), res.resolve("audio/narration/pixel-reveal-en-US.mp3"));
        Files.copy(REAL_RES.resolve(SOUNDTRACK), res.resolve(SOUNDTRACK));

        BatchTestSupport t = new BatchTestSupport(temp.resolve("data"), res);
        AppProperties props = new AppProperties(t.props.storage(),
                new AppProperties.Ffmpeg(env("FFMPEG_PATH", "ffmpeg"), env("FFPROBE_PATH", "ffprobe")),
                new AppProperties.Rendering(1, 10, 30), t.props.limits(), t.props.resources());
        FfmpegService ffmpeg = new FfmpegService(props);
        ffmpeg.ensureAvailable();

        NarrationLibrary library = new NarrationLibrary(res.resolve("audio").resolve("narration"));
        TimelineGenerator timelines = new TimelineGenerator(t.localization, new EngagementRules(t.localization),
                new PaintingOrderService(), library);
        OriginalArtworkService originals = new OriginalArtworkService(t.projects, t.images);
        FrameRenderer frames = new FrameRenderer(originals, t.localization);
        ContactSheetService sheets = new ContactSheetService(frames);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            RenderingService rendering = new RenderingService(executor, t.projects, timelines, frames,
                    new AudioMixService(new ProceduralSoundGenerator(),
                            new NarrationService(List.of(new NoOpTextToSpeechProvider())), library),
                    ffmpeg, t.storage, t.profiles, new ThumbnailService(new PaintingOrderService()),
                    new PublishingService(t.mapper), sheets, props, t.mapper);
            BatchRenderService renders = new BatchRenderService(rendering, t.storage, props, t.mapper);
            BatchImportService importer = new BatchImportService(t.resolver, t.paths, t.projects, t.images,
                    t.storage, renders, new NarrationAssetService(props), originals);

            ImportRequest request = new ImportRequest();
            request.manifestPath = MANIFEST;
            request.startRender = true;
            System.out.println("=== Elephant levels batch ===");
            System.out.println("Manifest: " + MANIFEST);
            System.out.println("Soundtrack: " + SOUNDTRACK);
            System.out.flush();
            BatchImportResult result = importer.importBatch(request, ManifestSource.path(request.manifestPath));
            assertTrue(result.renderStarted, result.projects.stream().map(p -> p.errors).toList().toString());
            Map<String, String> labels = new LinkedHashMap<>();
            for (ImportedProject ip : result.projects) labels.put(ip.projectId, ip.externalId);
            System.out.println("Queued " + result.projects.size() + " projects (batch " + result.batchId + ")");
            System.out.flush();

            long deadline = System.currentTimeMillis() + 45 * 60_000L;
            long started = System.currentTimeMillis();
            BatchJobState state = renders.get(result.batchId);
            CliProgress progress = CliProgress.open(Math.max(1, state.jobs.size()));
            try {
                do {
                    Thread.sleep(400);
                    state = renders.get(result.batchId);
                    progress.tick(state, labels, started);
                } while ((state.status == BatchJobState.Status.QUEUED || state.status == BatchJobState.Status.RUNNING)
                        && System.currentTimeMillis() < deadline);
                progress.tick(state, labels, started);
            } finally {
                progress.close();
            }
            assertEquals(BatchJobState.Status.COMPLETED, state.status,
                    state.jobs.stream().map(j -> j.projectId + "/" + j.language + ": " + j.error).toList().toString());
            assertEquals(3, state.jobs.size(), "three English videos only");
            System.out.println("Batch completed — validating and copying to res/elephant/ ...");
            System.out.flush();

            Path inspect = Path.of("target", "elephant-frames").toAbsolutePath();
            Files.createDirectories(inspect);
            Map<String, Object> report = new LinkedHashMap<>();
            List<Project> levelProjects = new ArrayList<>();
            List<Timeline> levelTimelines = new ArrayList<>();
            for (String level : LEVELS) {
                ImportedProject ip = result.projects.stream().filter(p -> p.externalId.equals("elephant-" + level))
                        .findFirst().orElseThrow();
                BatchJobState.ChildJob job = state.jobs.stream().filter(j -> j.projectId.equals(ip.projectId))
                        .findFirst().orElseThrow();
                Project project = t.projects.get(ip.projectId);
                Timeline tl = timelines.generate(project, "en-US");
                levelProjects.add(project);
                levelTimelines.add(tl);

                Path mp4 = Path.of(job.videoPath);
                assertEquals("elephant-" + level + "-en-US.mp4", mp4.getFileName().toString());
                Map<String, Object> probe = probe(ffmpeg, t, mp4, project.video.durationSeconds);
                report.put("elephant-" + level, Map.of(
                        "probe", probe,
                        "durationMs", tl.durationMs,
                        "durationAdjusted", String.valueOf(tl.metadata.get("durationAdjusted")),
                        "narration", tl.metadata.get("narration"),
                        "events", eventSummary(tl)));
                t.mapper.writerWithDefaultPrettyPrinter()
                        .writeValue(Path.of(job.outputDirectory).resolve("timeline.json").toFile(), tl);

                Challenge ch = project.challenges.getFirst();
                for (ContactSheetService.Stage s : ContactSheetService.stages(tl)) {
                    BufferedImage frame = frames.renderFrame(project, ch, tl, s.timeMs(), null,
                            frames.paintedAt(tl, ch.id, s.timeMs()));
                    ImageIO.write(frame, "PNG", inspect.resolve(level + "-" + s.label().replace("%", "pct") + ".png").toFile());
                }
            }
            t.mapper.writerWithDefaultPrettyPrinter().writeValue(inspect.resolve("render-report.json").toFile(), report);
            writeComparison(frames, levelProjects, levelTimelines, res.resolve("elephant").resolve("elephant-levels-comparison.png"));

            // Publish: copy the generated outputs (never the inputs) into the real res/elephant folder.
            Path target = REAL_RES.resolve("elephant");
            try (Stream<Path> files = Files.walk(res.resolve("elephant"))) {
                for (Path f : files.filter(Files::isRegularFile).toList()) {
                    Path dest = target.resolve(res.resolve("elephant").relativize(f).toString());
                    Files.createDirectories(dest.getParent());
                    Files.copy(f, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.copy(inspect.resolve("render-report.json"), target.resolve("render-report.json"), StandardCopyOption.REPLACE_EXISTING);
            for (String level : LEVELS) {
                assertTrue(Files.isRegularFile(target.resolve(level).resolve("elephant-" + level + "-en-US.mp4")));
                assertTrue(Files.isRegularFile(target.resolve(level).resolve("contact-sheet.png")));
            }
            System.out.println("Done. Videos in " + target.toAbsolutePath());
            System.out.flush();
        } finally {
            executor.shutdownNow();
        }
    }


    private static Map<String, Object> probe(FfmpegService ffmpeg, BatchTestSupport t, Path mp4, int targetSeconds)
            throws Exception {
        String raw = ffmpeg.probe(mp4);
        JsonNode probe = t.mapper.readTree(raw.substring(raw.indexOf('{')));
        JsonNode video = null;
        JsonNode audio = null;
        for (JsonNode s : probe.get("streams")) {
            if ("video".equals(s.path("codec_type").asText())) video = s;
            if ("audio".equals(s.path("codec_type").asText())) audio = s;
        }
        assertNotNull(video, mp4.toString());
        assertNotNull(audio, mp4.toString());
        assertEquals("h264", video.path("codec_name").asText());
        assertEquals(1080, video.path("width").asInt());
        assertEquals(1920, video.path("height").asInt());
        assertEquals("30/1", video.path("r_frame_rate").asText());
        assertEquals("aac", audio.path("codec_name").asText());
        assertEquals(48_000, audio.path("sample_rate").asInt());
        assertEquals(2, audio.path("channels").asInt());
        double duration = probe.path("format").path("duration").asDouble();
        assertTrue(duration >= targetSeconds - 0.1, mp4 + " duration " + duration + " < " + targetSeconds);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("video", video.path("codec_name").asText() + " " + video.path("width").asInt() + "x"
                + video.path("height").asInt() + " @" + video.path("r_frame_rate").asText());
        out.put("audio", audio.path("codec_name").asText() + " " + audio.path("sample_rate").asText() + " Hz "
                + audio.path("channels").asInt() + "ch " + audio.path("bit_rate").asText() + " bps");
        out.put("durationSeconds", duration);
        out.put("sizeBytes", Files.size(mp4));
        return out;
    }

    private static Map<String, Long> eventSummary(Timeline tl) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (EventType type : List.of(EventType.QUESTION_DISPLAYED, EventType.QUIZ_MESSAGE_DISPLAYED,
                EventType.PIXEL_ART_COMPLETED, EventType.COUNTDOWN_STARTED, EventType.FINAL_REVEAL_TRANSITION_STARTED,
                EventType.FINAL_REVEAL_TRANSITION_COMPLETED, EventType.ORIGINAL_ARTWORK_DISPLAYED,
                EventType.ANSWER_DISPLAYED, EventType.CELEBRATION_STARTED, EventType.VIDEO_COMPLETED)) {
            tl.events.stream().filter(e -> e.type == type).mapToLong(e -> e.timestampMs).min()
                    .ifPresent(ms -> out.put(type.name(), ms));
        }
        return out;
    }

    /** Rows: easy / medium / hard; columns: the same progress points side by side. */
    private static void writeComparison(FrameRenderer frames, List<Project> projects, List<Timeline> timelines, Path out)
            throws Exception {
        List<String> labels = List.of("Initial", "25%", "50%", "75%", "100%", "Original", "Celebrate");
        int thumbW = 216;
        int thumbH = 384;
        int pad = 12;
        int labelW = 110;
        int headerH = 34;
        BufferedImage sheet = new BufferedImage(labelW + labels.size() * (thumbW + pad) + pad,
                headerH + projects.size() * (thumbH + pad) + pad, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        try {
            g.setColor(new Color(0x0F, 0x17, 0x2A));
            g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(new Font("SansSerif", Font.BOLD, 18));
            g.setColor(Color.WHITE);
            for (int c = 0; c < labels.size(); c++) {
                g.drawString(labels.get(c), labelW + pad + c * (thumbW + pad), 24);
            }
            for (int r = 0; r < projects.size(); r++) {
                Project project = projects.get(r);
                Challenge ch = project.challenges.getFirst();
                Timeline tl = timelines.get(r);
                Map<String, Long> at = new LinkedHashMap<>();
                for (ContactSheetService.Stage s : ContactSheetService.stages(tl)) at.put(s.label(), s.timeMs());
                int y = headerH + pad + r * (thumbH + pad);
                g.setColor(Color.WHITE);
                g.drawString(ch.difficulty.name(), pad, y + thumbH / 2);
                for (int c = 0; c < labels.size(); c++) {
                    long ms = at.getOrDefault(labels.get(c), 0L);
                    BufferedImage frame = frames.renderFrame(project, ch, tl, ms, null, frames.paintedAt(tl, ch.id, ms));
                    g.drawImage(frame, labelW + pad + c * (thumbW + pad), y, thumbW, thumbH, null);
                }
            }
        } finally {
            g.dispose();
        }
        Files.createDirectories(out.getParent());
        ImageIO.write(sheet, "PNG", out.toFile());
    }
}
