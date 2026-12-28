package com.pixelreveal.batch;

import com.pixelreveal.batch.BatchImportService.*;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.LocalizedChallengeContent;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.rendering.FrameRenderer;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Validates + imports the real {@code res/pixel-reveal-batch.json} with its real images (copied into a temp
 * resource root so the repo's res/ is never written to), builds timelines and a contact sheet per project.
 * Does not encode video — see {@link AnimalBatchDeliverableTest} for the full MP4 run.
 */
class AnimalBatchSmokeTest {
    static final Path REAL_RES = Path.of("..", "res").toAbsolutePath().normalize();

    @TempDir Path temp;
    BatchTestSupport t;
    BatchImportService service;

    @BeforeEach
    void setUp() throws IOException {
        Path res = temp.resolve("res");
        Files.createDirectories(res);
        try (Stream<Path> files = Files.list(REAL_RES)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                Files.copy(f, res.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        BatchTestSupport.copyNarrationLibrary(res);
        t = new BatchTestSupport(temp.resolve("data"), res);
        BatchRenderService renders = new BatchRenderService(mock(RenderingService.class), t.storage, t.props, t.mapper);
        service = new BatchImportService(t.resolver, t.paths, t.projects, t.images, t.storage, renders);
    }

    /** Local narration: right clips for the project/locale, inside their overlays, never overlapping. */
    private void assertNarration(Project project, Challenge ch, Timeline tl, String lang) {
        String key = project.externalId;
        assertEquals(NarrationLibrary.SOURCE_LOCAL, ch.audio.narrationSource);
        assertEquals(key, ch.audio.narrationProjectKey);
        Map<String, TimelineEvent> byId = tl.events.stream().collect(Collectors.toMap(e -> e.id, e -> e));
        List<TimelineEvent> plays = tl.events.stream().filter(e -> e.type == EventType.NARRATION_PLAYED).toList();
        Map<String, String> clipByTrigger = new LinkedHashMap<>();
        long voiceFree = 0;
        for (TimelineEvent play : plays) {
            String clip = (String) play.audio.get("narrationClip");
            assertTrue(clip.startsWith("common/") || clip.startsWith(key + "/"), key + " uses " + clip);
            assertTrue(Files.isRegularFile(t.resRoot.resolve("audio/narration").resolve(lang).resolve(clip)), clip);
            assertTrue(play.timestampMs >= voiceFree, "no overlapping narration at " + play.timestampMs + " " + clip);
            voiceFree = play.timestampMs + play.durationMs;
            TimelineEvent trigger = byId.get((String) play.audio.get("triggerEventId"));
            assertNotNull(trigger);
            assertEquals(lang, play.language);
            assertTrue(play.timestampMs >= trigger.timestampMs, clip);
            assertTrue(play.timestampMs + play.durationMs <= trigger.timestampMs + trigger.durationMs,
                    clip + " fits its " + trigger.type + " window");
            clipByTrigger.put(trigger.type + ":" + trigger.text, clip);
        }
        Map<?, ?> narration = (Map<?, ?>) tl.metadata.get("narration");
        assertEquals(List.of(), narration.get("missing"));
        LocalizedChallengeContent loc = ch.localized.get(lang);
        assertEquals("common/question.wav", clipByTrigger.get("QUESTION_DISPLAYED:" + loc.question));
        // Clue files are matched by phrase-map wording (batch order can differ from clue-01/02 numbering).
        String clue0 = ch.quiz.clues.get(0).text.get(lang);
        String clue1 = ch.quiz.clues.get(1).text.get(lang);
        String clip0 = clipByTrigger.get("QUIZ_MESSAGE_DISPLAYED:" + clue0);
        String clip1 = clipByTrigger.get("QUIZ_MESSAGE_DISPLAYED:" + clue1);
        assertNotNull(clip0, "missing narration for clue0=" + clue0 + " map=" + clipByTrigger);
        assertTrue(clip0.startsWith(key + "/clue-"), clip0);
        // pt-BR dinosaur/lion clue 2 is heard as "Olha ..." while the screen says "Olhe ...": held back until confirmed.
        boolean heldBack = lang.equals("pt-BR") && (key.equals("dinosaur") || key.equals("lion"));
        if (heldBack) {
            assertNull(clip1);
        } else {
            assertNotNull(clip1, "missing narration for clue1=" + clue1);
            assertTrue(clip1.startsWith(key + "/clue-"), clip1);
            assertNotEquals(clip0, clip1);
        }
        assertEquals(key + "/answer.wav", clipByTrigger.get("ANSWER_DISPLAYED:" + loc.answer));
        assertEquals("common/congratulations.wav", clipByTrigger.get("CELEBRATION_STARTED:null"));
        assertTrue(clipByTrigger.containsValue("common/outro.wav"));
        // Spoken countdown uses phrase-map text ("3, 2, 1!") even when the overlay copy is "Last chance!".
        assertEquals("common/countdown.wav", clipByTrigger.get("COUNTDOWN_STARTED:" + t.localization.msg(lang, "quiz.lastChance")));
        // Generic checkpoint prompts still reject keep-guessing / almost-there (different recorded words).
        for (String clip : List.of("common/keep-guessing.wav", "common/almost-there.wav")) {
            assertFalse(clipByTrigger.containsValue(clip), clip + " must not play over different text");
        }
        assertEquals(heldBack ? 6 : 7, plays.size(), key + " " + lang + " " + clipByTrigger);
        assertFalse(((List<?>) narration.get("rejected")).isEmpty(), "rejections are reported: " + narration);
    }

    private static String sha(Path p) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }

    @Test
    void validatesAndImportsRealAnimalManifest() throws Exception {
        List<Path> originals;
        try (Stream<Path> files = Files.list(REAL_RES)) {
            originals = files.filter(f -> f.toString().endsWith(".png")).toList();
        }
        assertEquals(4, originals.size());
        var before = originals.stream().map(p -> {
            try { return sha(p); } catch (Exception e) { throw new IllegalStateException(e); }
        }).toList();

        BatchPreview preview = service.validate(ManifestSource.path("pixel-reveal-batch.json"));
        assertTrue(preview.valid, preview.errors + " " + preview.projects.stream().map(p -> p.errors).toList());
        assertEquals(4, preview.projects.size());
        assertTrue(preview.projects.stream().allMatch(p -> p.imageReadable && p.outputs.size() == 2));
        assertFalse(preview.warnings.isEmpty(), "unsupported attributes are reported");

        ImportRequest request = new ImportRequest();
        request.manifestPath = "pixel-reveal-batch.json";
        BatchImportResult result = service.importBatch(request, ManifestSource.path(request.manifestPath));
        assertEquals(4, result.projects.size());
        assertTrue(result.projects.stream().allMatch(p -> "CREATED".equals(p.action)),
                result.projects.stream().map(p -> p.errors).toList().toString());
        assertEquals(8, result.batch.jobs.size(), "4 projects × 2 languages");

        TimelineGenerator timelines = new TimelineGenerator(t.localization, new EngagementRules(t.localization),
                new PaintingOrderService(), new NarrationLibrary(t.resRoot.resolve("audio").resolve("narration")));
        ContactSheetService sheets = new ContactSheetService(new FrameRenderer());

        for (ImportedProject ip : result.projects) {
            Project project = t.projects.get(ip.projectId);
            Challenge ch = project.challenges.getFirst();
            assertEquals(64, ch.grid.width, ip.projectId);
            assertEquals(112, ch.grid.height, ip.projectId);
            assertTrue(ch.palette.colors.size() >= 4 && ch.palette.colors.size() <= ch.maxColors,
                    ip.projectId + " colors=" + ch.palette.colors.size());
            assertEquals(6, ch.maxVisibleSwatches);

            // Aspect ratio: portrait grid must not squash the art into a square box.
            int minC = 999, maxC = -1, minR = 999, maxR = -1;
            long paintable = 0;
            for (PixelCell c : ch.grid.cells) {
                if (!c.paintable) continue;
                paintable++;
                minC = Math.min(minC, c.col);
                maxC = Math.max(maxC, c.col);
                minR = Math.min(minR, c.row);
                maxR = Math.max(maxR, c.row);
            }
            assertTrue(paintable > 1_000, ip.projectId + " paintable=" + paintable);
            double fillW = (maxC - minC + 1) / 58.0;
            double fillH = (maxR - minR + 1) / 106.0;
            assertTrue(fillW <= 1.02 && fillH <= 1.02, "art stays inside the margin: " + fillW + "x" + fillH);
            assertTrue(Math.max(fillW, fillH) >= 0.93, "contain-fit uses the full inner box: " + fillW + "x" + fillH);

            for (String lang : List.of("en-US", "pt-BR")) {
                Timeline tl = timelines.generate(project, lang);
                assertTrue(tl.durationMs >= 20_000 && tl.durationMs <= 70_000, ip.projectId + " " + tl.durationMs);
                assertTrue(tl.events.stream().anyMatch(e -> e.type == EventType.ANSWER_DISPLAYED));
                assertTrue(tl.events.stream().anyMatch(e -> e.type == EventType.CELEBRATION_STARTED));
                assertTrue(tl.events.stream().filter(e -> e.type == EventType.CELL_PAINTED).count() > paintable / 2);
                String answer = ch.localized.get(lang).answer;
                assertTrue(tl.events.stream().anyMatch(e -> e.type == EventType.ANSWER_DISPLAYED && answer.equals(e.text)),
                        lang + " answer " + answer);
                String firstClue = ch.quiz.clues.getFirst().text.get(lang);
                assertTrue(tl.events.stream().anyMatch(e -> e.type == EventType.QUIZ_MESSAGE_DISPLAYED
                        && firstClue.equals(e.text)), lang + " clue " + firstClue);
                assertNarration(project, ch, tl, lang);

                if (lang.equals("en-US")) {
                    Path sheet = temp.resolve(ip.projectId + "-sheet.png");
                    sheets.write(project, tl, null, sheet);
                    assertTrue(Files.size(sheet) > 20_000, "contact sheet " + Files.size(sheet));
                    var img = ImageIO.read(sheet.toFile());
                    assertNotNull(img);
                    assertTrue(img.getWidth() > img.getHeight() / 3, "sheet is a grid of thumbnails");
                }
            }
        }

        // Originals in res/ are byte-identical (nothing was written next to them in the real repo either).
        var after = originals.stream().map(p -> {
            try { return sha(p); } catch (Exception e) { throw new IllegalStateException(e); }
        }).toList();
        assertEquals(before, after);
        for (ImportedProject ip : result.projects) {
            assertTrue(Path.of(ip.outputDirectory).startsWith(t.resRoot), "outputs go to the temp copy: " + ip.outputDirectory);
            assertTrue(Files.exists(Path.of(ip.processedArtwork)), ip.processedArtwork);
        }
    }
}
