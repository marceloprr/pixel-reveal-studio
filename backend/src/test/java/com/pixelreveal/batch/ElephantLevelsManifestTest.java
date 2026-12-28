package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedBatchProject;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedManifest;
import com.pixelreveal.batch.BatchImportService.*;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.narration.NarrationAssetService;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** The real {@code res/elephant-english-levels*.json} manifests against a temp copy of their assets. */
class ElephantLevelsManifestTest {
    static final Path REAL_RES = Path.of("..", "res").toAbsolutePath().normalize();
    static final String MANIFEST = "elephant-english-levels.json";
    static final String DATED_MANIFEST = "elephant-english-levels_20261211.json";
    static final String IMAGE = "Elefante Feliz no Prado Ensolarado-3.png";

    @TempDir Path temp;
    BatchTestSupport t;

    @BeforeEach
    void setUp() throws IOException {
        Path res = temp.resolve("res");
        Files.createDirectories(res);
        for (String f : List.of(MANIFEST, DATED_MANIFEST, IMAGE)) {
            Files.copy(REAL_RES.resolve(f), res.resolve(f));
        }
        BatchTestSupport.copyNarrationLibrary(res);
        Files.copy(REAL_RES.resolve("audio/narration/pixel-reveal-en-US.mp3"),
                res.resolve("audio/narration/pixel-reveal-en-US.mp3"));
        Files.createDirectories(res.resolve("audio/music"));
        for (String music : List.of("audio/music/pixel-reveal-theme.wav", "audio/music/pixel-reveal-theme-2.wav")) {
            Files.copy(REAL_RES.resolve(music), res.resolve(music), StandardCopyOption.REPLACE_EXISTING);
        }
        Path sfxSrc = REAL_RES.resolve("audio/sfx");
        if (Files.isDirectory(sfxSrc)) {
            try (var files = Files.walk(sfxSrc)) {
                for (Path f : files.filter(Files::isRegularFile).toList()) {
                    Path out = res.resolve("audio/sfx").resolve(sfxSrc.relativize(f).toString());
                    Files.createDirectories(out.getParent());
                    Files.copy(f, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        t = new BatchTestSupport(temp.resolve("data"), res);
    }

    private ObjectNode tree() throws IOException {
        return (ObjectNode) t.mapper.readTree(t.resRoot.resolve(MANIFEST).toFile());
    }

    private ResolvedManifest resolve(ObjectNode tree) throws IOException {
        return t.resolver.resolveFile(t.writeManifest("custom.json", tree));
    }

    @Test
    void mapsDifficultyLevelsRevealModesMilestonesAndFinalReveal() {
        ResolvedManifest m = t.resolver.resolveFile(t.resRoot.resolve(MANIFEST));
        assertTrue(m.valid(), () -> String.join("; ", m.errors));
        record Want(String id, Difficulty d, RevealMode mode, RevealBias bias, int seconds, List<Integer> marks) {}
        for (Want w : List.of(
                new Want("elephant-easy", Difficulty.EASY, RevealMode.COLOR_BY_NUMBER, RevealBias.FEATURES_EARLY, 25, List.of(15, 40)),
                new Want("elephant-medium", Difficulty.MEDIUM, RevealMode.HIDDEN_GRID, RevealBias.BALANCED, 30, List.of(20, 45)),
                new Want("elephant-hard", Difficulty.HARD, RevealMode.MYSTERY_REVEAL, RevealBias.FEATURES_LATE, 35, List.of(40, 70)))) {
            ResolvedBatchProject p = m.project(w.id);
            assertTrue(p.valid(), () -> w.id + ": " + p.errors);
            // Subscribe CTA text may not match common/outro.wav; that is reported, not a blocking error.
            assertTrue(p.warnings.stream().noneMatch(s -> s.startsWith("Narration") && !s.contains("outro.wav")),
                    w.id + " " + p.warnings);
            Challenge ch = p.project.challenges.getFirst();
            assertEquals(w.d, ch.difficulty);
            assertEquals(w.mode, ch.revealMode);
            assertEquals(w.bias, ch.revealBias);
            assertEquals(w.seconds, p.project.video.durationSeconds);
            assertEquals(w.marks, ch.quiz.clueMilestonesPercent);
            assertEquals(w.marks.get(0), ch.quiz.clues.get(0).atPercent);
            assertEquals(w.marks.get(1), ch.quiz.clues.get(1).atPercent);
            assertTrue(ch.showDifficultyBadge);
            assertEquals(1, ch.contentMarginCells);
            assertTrue(ch.audio.colorCompletionSound);
            assertEquals(FinalRevealTransition.MAGICAL_REVEAL, ch.finalReveal.transition);
            assertTrue(ch.finalReveal.useOriginal());
            assertEquals(4.0, ch.finalReveal.displayDurationSeconds, 1e-9);
            assertEquals("elephant", ch.audio.narrationProjectKey);
            assertTrue(ch.audio.narrationMasterFile.endsWith("pixel-reveal-en-US.mp3"), ch.audio.narrationMasterFile);
            assertTrue(ch.audio.backgroundMusicFile.endsWith("pixel-reveal-theme.wav"));
            assertEquals(0.2, ch.audio.backgroundMusicVolume, 1e-9);
            assertEquals(0.65, ch.audio.volume, 1e-9);
            if (w.mode == RevealMode.COLOR_BY_NUMBER) assertEquals(0.0, ch.silhouetteHint, 1e-9);
            else assertNull(ch.silhouetteHint);
        }
    }

    @Test
    void datedManifestUsesTheme2SoundtrackAndElephantNarration() {
        ResolvedManifest m = t.resolver.resolveFile(t.resRoot.resolve(DATED_MANIFEST));
        assertTrue(m.valid(), () -> String.join("; ", m.errors));
        ResolvedBatchProject p = m.project("elephant-easy");
        assertTrue(p.valid(), () -> String.join("; ", p.errors));
        Challenge ch = p.project.challenges.getFirst();
        assertEquals("elephant", ch.audio.narrationProjectKey);
        assertTrue(ch.audio.narrationMasterFile.endsWith("pixel-reveal-en-US.mp3"), ch.audio.narrationMasterFile);
        assertTrue(ch.audio.backgroundMusicFile.endsWith("pixel-reveal-theme-2.wav"), ch.audio.backgroundMusicFile);
        assertEquals("bubble-pop", ch.audio.paintingSfxPack);
        assertTrue(ch.audio.sfxQuizClueFile.endsWith("quiz-clue.mp3"), ch.audio.sfxQuizClueFile);
        assertTrue(ch.audio.sfxColorCompletionFile.endsWith("color-completion.mp3"), ch.audio.sfxColorCompletionFile);
        assertTrue(ch.audio.sfxColorSelectionFile.endsWith("color-selection.mp3"), ch.audio.sfxColorSelectionFile);
        assertTrue(ch.audio.sfxCountdownFile.endsWith("countdown.mp3"), ch.audio.sfxCountdownFile);
        assertTrue(ch.audio.sfxCelebrationFile.endsWith("celebration.mp3"), ch.audio.sfxCelebrationFile);
        assertTrue(ch.audio.sfxFinalRevealFile.endsWith("final-reveal.mp3"), ch.audio.sfxFinalRevealFile);
        assertTrue(ch.audio.sfxConfettiFile.endsWith("confetti.mp3"), ch.audio.sfxConfettiFile);
        assertTrue(ch.audio.sfxTransitionFile.endsWith("transition.mp3"), ch.audio.sfxTransitionFile);
    }

    @Test
    void presetFillsDurationModeAndMilestonesWhenOnlyFinalRevealOptsIn() throws IOException {
        ObjectNode tree = tree();
        ObjectNode hard = (ObjectNode) tree.get("projects").get(2);
        hard.remove("video");
        hard.remove("animation");
        hard.remove("quiz");
        ResolvedBatchProject p = resolve(tree).project("elephant-hard");
        assertTrue(p.valid(), p.errors.toString());
        Challenge ch = p.project.challenges.getFirst();
        assertEquals(35, p.project.video.durationSeconds);
        assertEquals(RevealMode.MYSTERY_REVEAL, ch.revealMode);
        assertEquals(List.of(35, 60), ch.quiz.clueMilestonesPercent);
    }

    @Test
    void rejectsInvalidMilestonesAndRevealValues() throws IOException {
        for (List<Integer> bad : List.of(List.of(40, 15), List.of(15, 15), List.of(0, 40), List.of(15, 100), List.of(10, 20, 30))) {
            ObjectNode tree = tree();
            ArrayNode marks = ((ObjectNode) tree.get("projects").get(0).get("quiz")).putArray("clueMilestonesPercent");
            bad.forEach(marks::add);
            ResolvedBatchProject p = resolve(tree).project("elephant-easy");
            assertTrue(p.errors.stream().anyMatch(e -> e.contains("clueMilestonesPercent")), bad + " " + p.errors);
        }
        ObjectNode tree = tree();
        ((ObjectNode) tree.get("projects").get(0).get("animation")).put("revealMode", "x-ray");
        ((ObjectNode) tree.get("defaults").get("finalReveal")).put("transition", "explode");
        ResolvedBatchProject p = resolve(tree).project("elephant-easy");
        assertTrue(p.errors.stream().anyMatch(e -> e.contains("animation.revealMode")), p.errors.toString());
        assertTrue(p.errors.stream().anyMatch(e -> e.contains("finalReveal.transition")), p.errors.toString());
    }

    @Test
    void legacyManifestStaysOnTheClassicPath() throws IOException {
        Path manifest = t.installRealManifest("legacy");
        ResolvedBatchProject p = t.resolver.resolveFile(manifest).project("dinosaur");
        Challenge ch = p.project.challenges.getFirst();
        assertNull(ch.revealMode);
        assertNull(ch.finalReveal);
        assertTrue(ch.quiz.clueMilestonesPercent.isEmpty());
        assertFalse(ch.showDifficultyBadge);
    }

    @Test
    void importedLevelsBuildTheFinaleTimelineWithVerifiedNarration() throws Exception {
        BatchRenderService renders = new BatchRenderService(mock(RenderingService.class), t.storage, t.props, t.mapper);
        BatchImportService service = new BatchImportService(t.resolver, t.paths, t.projects, t.images, t.storage, renders,
                new NarrationAssetService(t.props), null);
        ImportRequest req = new ImportRequest();
        req.manifestPath = MANIFEST;
        BatchImportResult result = service.importBatch(req, ManifestSource.path(MANIFEST));
        assertTrue(result.projects.stream().allMatch(p -> "CREATED".equals(p.action)),
                result.projects.stream().map(p -> p.errors).toList().toString());

        TimelineGenerator timelines = new TimelineGenerator(t.localization, new EngagementRules(t.localization),
                new PaintingOrderService(), new NarrationLibrary(t.resRoot.resolve("audio").resolve("narration")));
        for (ImportedProject ip : result.projects) {
            Project project = t.projects.get(ip.projectId);
            Challenge ch = project.challenges.getFirst();
            assertNotNull(ch.artPlacement, "original artwork placement is stored");
            Timeline tl = timelines.generate(project, "en-US");
            long target = project.video.durationSeconds * 1000L;
            assertTrue(tl.durationMs >= target, ip.projectId + " " + tl.durationMs + " < " + target);

            long completed = at(tl, EventType.PIXEL_ART_COMPLETED);
            long transition = at(tl, EventType.FINAL_REVEAL_TRANSITION_STARTED);
            long original = at(tl, EventType.ORIGINAL_ARTWORK_DISPLAYED);
            long answer = at(tl, EventType.ANSWER_DISPLAYED);
            long celebration = at(tl, EventType.CELEBRATION_STARTED);
            long lastPaint = tl.events.stream().filter(e -> e.type == EventType.CELL_PAINTED)
                    .mapToLong(e -> e.timestampMs).max().orElseThrow();
            long countdownStart = at(tl, EventType.COUNTDOWN_STARTED);
            long countdownDone = at(tl, EventType.COUNTDOWN_COMPLETED);
            assertTrue(countdownStart < lastPaint, ip.projectId + " countdown starts during paint");
            assertTrue(countdownDone >= lastPaint && countdownDone <= completed,
                    ip.projectId + " countdown ends with the last paint pixels");
            assertTrue(lastPaint <= completed && completed < transition && transition < original
                    && original <= answer && answer < celebration, ip.projectId + " finale order");

            List<TimelineEvent> clues = tl.events.stream()
                    .filter(e -> e.type == EventType.QUIZ_MESSAGE_DISPLAYED && e.visual.get("clueNumber") != null).toList();
            assertEquals(2, clues.size(), ip.projectId);
            assertTrue(clues.get(0).timestampMs < clues.get(1).timestampMs);
            assertTrue(clues.get(1).timestampMs < completed, "clues appear while painting");
            assertTrue(clues.stream().allMatch(c -> Boolean.TRUE.equals(c.visual.get("clueArea"))),
                    ip.projectId + " clues use the dedicated clue strip");
            assertTrue(clues.stream().noneMatch(c -> Boolean.TRUE.equals(c.visual.get("overBoard"))),
                    ip.projectId + " clues must not cover the artwork");

            Map<?, ?> narration = (Map<?, ?>) tl.metadata.get("narration");
            assertEquals(List.of(), narration.get("rejected"), ip.projectId + " " + narration);
            List<String> clips = tl.events.stream().filter(e -> e.type == EventType.NARRATION_PLAYED)
                    .map(e -> (String) e.audio.get("narrationClip")).toList();
            assertTrue(clips.containsAll(List.of("common/question.wav", "elephant/clue-01.wav", "elephant/clue-02.wav",
                    "elephant/answer.wav", "common/congratulations.wav")), ip.projectId + " " + clips);
        }
    }

    private static long at(Timeline tl, EventType type) {
        return tl.events.stream().filter(e -> e.type == type).mapToLong(e -> e.timestampMs).min()
                .orElseThrow(() -> new AssertionError("missing " + type));
    }
}
