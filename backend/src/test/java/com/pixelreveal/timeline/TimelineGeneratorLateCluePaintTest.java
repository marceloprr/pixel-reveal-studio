package com.pixelreveal.timeline;

import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.project.model.ProjectModels.AnimationSettings;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.ColorPalette;
import com.pixelreveal.project.model.ProjectModels.Difficulty;
import com.pixelreveal.project.model.ProjectModels.EngagementSettings;
import com.pixelreveal.project.model.ProjectModels.FinalRevealSettings;
import com.pixelreveal.project.model.ProjectModels.LocalizedChallengeContent;
import com.pixelreveal.project.model.ProjectModels.PaletteColor;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.PixelGrid;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.project.model.ProjectModels.QuizClue;
import com.pixelreveal.project.model.ProjectModels.QuizSettings;
import com.pixelreveal.project.model.ProjectModels.VideoSettings;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TimelineGeneratorLateCluePaintTest {
    private final LocalizationService localization = new LocalizationService();

    @Test
    void lateThirdClueDoesNotFreezePaintingBeforeCountdown(@TempDir Path temp) throws Exception {
        Path narrRoot = temp.resolve("narration");
        writeClip(narrRoot, "en-US/late-clue/clue-01.wav", 900, "I love swimming in the ocean.");
        writeClip(narrRoot, "en-US/late-clue/clue-02.wav", 1100, "I am playful and very intelligent.");
        writeClip(narrRoot, "en-US/late-clue/clue-03.wav", 4200, "I jump above the waves and breathe air.");
        writeClip(narrRoot, "en-US/common/countdown.wav", 900, "3, 2, 1!");
        writeClip(narrRoot, "en-US/late-clue/reveal.wav", 800, "It's a dolphin!");
        Files.writeString(narrRoot.resolve("en-US/phrase-map.json"), """
                {
                  "locale": "en-US",
                  "phrases": [
                    { "file": "late-clue/clue-01.wav", "text": "I love swimming in the ocean." },
                    { "file": "late-clue/clue-02.wav", "text": "I am playful and very intelligent." },
                    { "file": "late-clue/clue-03.wav", "text": "I jump above the waves and breathe air." },
                    { "file": "common/countdown.wav", "text": "3, 2, 1!" },
                    { "file": "late-clue/reveal.wav", "text": "It's a dolphin!" }
                  ]
                }
                """);

        NarrationLibrary library = new NarrationLibrary(narrRoot);
        TimelineGenerator generator = new TimelineGenerator(
                localization, new EngagementRules(localization), new PaintingOrderService(), library);

        Timeline overlap = generator.generate(sampleProject(narrRoot, false), "en-US");
        assertPaintStaysContinuous(overlap);
        long lastPaintOverlap = lastPaint(overlap);
        TimelineEvent countdownOverlap = first(overlap, EventType.COUNTDOWN_STARTED);
        TimelineEvent revealOverlap = first(overlap, EventType.FINAL_REVEAL_TRANSITION_STARTED);
        long countdownEnd = countdownOverlap.timestampMs + countdownOverlap.durationMs;
        assertTrue(countdownOverlap.timestampMs < lastPaintOverlap,
                "countdown started at " + countdownOverlap.timestampMs + " after painting finished at " + lastPaintOverlap);
        assertTrue(countdownEnd >= lastPaintOverlap,
                "countdown ended at " + countdownEnd + " before last paint " + lastPaintOverlap);
        assertTrue(countdownEnd - lastPaintOverlap <= 550,
                "painting and countdown must finish together, gap=" + (countdownEnd - lastPaintOverlap));
        long paintsDuringOverlap = overlap.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .filter(e -> e.timestampMs >= countdownOverlap.timestampMs && e.timestampMs <= countdownEnd)
                .count();
        assertTrue(paintsDuringOverlap > 0, "painting must continue during the countdown");
        assertTrue(lastPaintOverlap <= revealOverlap.timestampMs,
                "reveal started at " + revealOverlap.timestampMs + " before last paint " + lastPaintOverlap);

        Timeline afterPaint = generator.generate(sampleProject(narrRoot, true), "en-US");
        assertPaintStaysContinuous(afterPaint);
        long lastPaintAfter = lastPaint(afterPaint);
        TimelineEvent countdown = first(afterPaint, EventType.COUNTDOWN_STARTED);
        TimelineEvent revealAfter = first(afterPaint, EventType.FINAL_REVEAL_TRANSITION_STARTED);
        assertTrue(countdown.timestampMs >= lastPaintAfter,
                "countdown started at " + countdown.timestampMs + " before last paint " + lastPaintAfter);
        assertTrue(lastPaintAfter <= revealAfter.timestampMs);
        long paintsDuringCountdown = afterPaint.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .filter(e -> e.timestampMs >= countdown.timestampMs
                        && e.timestampMs < countdown.timestampMs + countdown.durationMs)
                .count();
        assertEquals(0, paintsDuringCountdown, "painting must be finished before the countdown");
    }

    private static void assertPaintStaysContinuous(Timeline timeline) {
        List<Long> paints = timeline.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .map(e -> e.timestampMs)
                .sorted()
                .toList();
        assertTrue(paints.size() >= 2);
        long maxGap = 0;
        for (int i = 1; i < paints.size(); i++) {
            maxGap = Math.max(maxGap, paints.get(i) - paints.get(i - 1));
        }
        assertTrue(maxGap <= 500, "max paint idle gap was " + maxGap);
    }

    private static long lastPaint(Timeline timeline) {
        return timeline.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .mapToLong(e -> e.timestampMs)
                .max()
                .orElse(0);
    }

    private static TimelineEvent first(Timeline timeline, EventType type) {
        return timeline.events.stream().filter(e -> e.type == type).findFirst().orElseThrow();
    }

    private static Project sampleProject(Path narrRoot, boolean countdownAfterPaint) {
        Project p = new Project();
        p.id = "late-clue";
        p.name = "Late Clue";
        p.video = new VideoSettings();
        p.video.durationSeconds = 30;
        p.video.fps = 30;
        p.video.width = 1080;
        p.video.height = 1920;
        p.engagement = new EngagementSettings();
        p.engagement.enabled = false;
        p.engagement.subscribeAnimation = false;

        Challenge ch = new Challenge();
        ch.id = "c1";
        ch.name = "Dolphin";
        ch.difficulty = Difficulty.EASY;
        ch.gridWidth = 16;
        ch.gridHeight = 16;
        ch.maxColors = 4;
        ch.quiz = new QuizSettings();
        ch.quiz.enabled = true;
        ch.quiz.countdownSeconds = 2;
        ch.quiz.paintDuringMessage = true;
        ch.quiz.clueMilestonesPercent = new ArrayList<>(List.of(25, 50, 75));
        ch.quiz.clues = new ArrayList<>();
        ch.quiz.clues.add(clue("clue-1", 25, "I love swimming in the ocean."));
        ch.quiz.clues.add(clue("clue-2", 50, "I am playful and very intelligent."));
        ch.quiz.clues.add(clue("clue-3", 75, "I jump above the waves and breathe air."));
        ch.animation = new AnimationSettings();
        ch.animation.adaptSpeedToDuration = true;
        ch.animation.randomSeed = 42L;
        ch.audio = new AudioSettings();
        ch.audio.muted = false;
        ch.audio.narrationEnabled = true;
        ch.audio.narrationSource = "local";
        ch.audio.narrationLibraryDir = narrRoot.toString();
        ch.audio.narrationProjectKey = "late-clue";
        ch.finalReveal = new FinalRevealSettings();
        ch.finalReveal.displayDurationSeconds = 4;
        ch.finalReveal.transitionDurationSeconds = 1;
        ch.finalReveal.countdownAfterPaint = countdownAfterPaint;

        PaletteColor c1 = new PaletteColor();
        c1.id = "k1";
        c1.hex = "#22AA66";
        c1.number = 1;
        c1.cellCount = 192;
        ColorPalette palette = new ColorPalette();
        palette.colors = List.of(c1);
        ch.palette = palette;

        PixelGrid grid = new PixelGrid();
        grid.width = 16;
        grid.height = 16;
        for (int i = 0; i < 192; i++) {
            PixelCell cell = new PixelCell();
            cell.row = i / 16;
            cell.col = i % 16;
            cell.paintable = true;
            cell.colorId = "k1";
            cell.colorNumber = 1;
            cell.finalColor = "#22AA66";
            grid.cells.add(cell);
        }
        ch.grid = grid;

        LocalizedChallengeContent loc = new LocalizedChallengeContent();
        loc.question = "Can you guess this summer challenge?";
        loc.answer = "Dolphin";
        loc.narrationReveal = "It's a dolphin!";
        loc.congratulations = "Great job!";
        loc.countdownMessage = "3, 2, 1!";
        ch.localized = new LinkedHashMap<>();
        ch.localized.put("en-US", loc);
        p.challenges.add(ch);
        return p;
    }

    private static QuizClue clue(String id, int percent, String text) {
        QuizClue clue = new QuizClue();
        clue.id = id;
        clue.atPercent = percent;
        clue.text = new LinkedHashMap<>(Map.of("en-US", text));
        return clue;
    }

    private static void writeClip(Path narrRoot, String relative, int durationMs, String text) throws Exception {
        Path wav = narrRoot.resolve(relative);
        Files.createDirectories(wav.getParent());
        int sr = 48_000;
        int samples = sr * durationMs / 1000;
        int dataBytes = samples * 2;
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(44 + dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes());
        buf.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(sr).putInt(sr * 2).putShort((short) 2).putShort((short) 16);
        buf.put("data".getBytes()).putInt(dataBytes);
        for (int i = 0; i < samples; i++) {
            short v = (short) Math.round(0.25 * 32767 * Math.sin(2 * Math.PI * 440.0 * i / sr));
            buf.putShort(v);
        }
        Files.write(wav, buf.array());
        if (text == null) throw new IllegalArgumentException("phrase text required");
    }
}
