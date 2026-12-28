package com.pixelreveal.timeline;

import com.pixelreveal.audio.WavPcm;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationCatalog;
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

import static org.junit.jupiter.api.Assertions.*;

class TimelineGeneratorRevealSequenceTest {
    private final LocalizationService localization = new LocalizationService();

    private static void writeWav(Path p, int durationMs) throws Exception {
        Files.createDirectories(p.getParent());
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
        Files.write(p, buf.array());
    }

    @Test
    void configurableRevealSequenceSynchronizesCountdownAndSpeaksFullRevealSentence(@TempDir Path temp) throws Exception {
        Path narrRoot = temp.resolve("narration");
        writeWav(narrRoot.resolve("en-US/common/final-guess.wav"), 900);
        writeWav(narrRoot.resolve("en-US/common/like-if-right.wav"), 1100);
        writeWav(narrRoot.resolve("en-US/common/lets-reveal.wav"), 750);
        writeWav(narrRoot.resolve("en-US/common/countdown-3.wav"), 550);
        writeWav(narrRoot.resolve("en-US/common/countdown-2.wav"), 520);
        writeWav(narrRoot.resolve("en-US/common/countdown-1.wav"), 500);
        writeWav(narrRoot.resolve("en-US/common/amazing.wav"), 700);
        writeWav(narrRoot.resolve("en-US/turtle/reveal.wav"), 1050);

        Files.writeString(narrRoot.resolve("en-US/phrase-map.json"), """
                {
                  "locale": "en-US",
                  "phrases": [
                    { "file": "common/final-guess.wav", "text": "What's your final guess?" },
                    { "file": "common/like-if-right.wav", "text": "Like this video if you got it right!" },
                    { "file": "common/lets-reveal.wav", "text": "Let's reveal it!" },
                    { "file": "common/countdown-3.wav", "text": "Three!" },
                    { "file": "common/countdown-2.wav", "text": "Two!" },
                    { "file": "common/countdown-1.wav", "text": "One!" },
                    { "file": "common/amazing.wav", "text": "Amazing!" },
                    { "file": "turtle/reveal.wav", "text": "It's a turtle!" }
                  ]
                }
                """);

        NarrationLibrary library = new NarrationLibrary(narrRoot);
        TimelineGenerator generator = new TimelineGenerator(
                localization, new EngagementRules(localization), new PaintingOrderService(), library);

        Project p = sampleTurtleProject("en-US", narrRoot, true);
        Timeline tl = generator.generate(p, "en-US");

        // Verify order: final guess -> optional like prompt (with animated thumbs-up) -> let's reveal -> countdown (3,2,1) -> reveal artwork -> full reveal sentence -> celebration
        TimelineEvent finalGuess = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("finalGuessPrompt")))
                .findFirst().orElseThrow();
        TimelineEvent likePrompt = tl.events.stream()
                .filter(e -> e.type == EventType.ENGAGEMENT_DISPLAYED && Boolean.TRUE.equals(e.visual.get("likeAnimation")))
                .findFirst().orElseThrow();
        TimelineEvent letsReveal = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("letsRevealPrompt")))
                .findFirst().orElseThrow();
        TimelineEvent countdown = tl.events.stream()
                .filter(e -> e.type == EventType.COUNTDOWN_STARTED)
                .findFirst().orElseThrow();
        TimelineEvent transition = tl.events.stream()
                .filter(e -> e.type == EventType.FINAL_REVEAL_TRANSITION_STARTED)
                .findFirst().orElseThrow();
        TimelineEvent answer = tl.events.stream()
                .filter(e -> e.type == EventType.ANSWER_DISPLAYED)
                .findFirst().orElseThrow();
        TimelineEvent celebration = tl.events.stream()
                .filter(e -> e.type == EventType.CELEBRATION_STARTED)
                .findFirst().orElseThrow();

        assertTrue(finalGuess.timestampMs < likePrompt.timestampMs);
        assertTrue(likePrompt.timestampMs < letsReveal.timestampMs);
        assertTrue(letsReveal.timestampMs < countdown.timestampMs);
        assertTrue(countdown.timestampMs + countdown.durationMs <= transition.timestampMs);
        assertTrue(transition.timestampMs <= answer.timestampMs);
        assertTrue(answer.timestampMs < celebration.timestampMs);

        // Synchronized individual countdown clips 3, 2, 1
        assertNotNull(countdown.visual.get("digitStartMs"));
        assertNotNull(countdown.visual.get("digitDurationMs"));
        List<TimelineEvent> digitBeats = tl.events.stream()
                .filter(e -> e.visual.get("countdownDigit") != null)
                .toList();
        assertEquals(3, digitBeats.size());
        assertEquals("common/countdown-3.wav", digitBeats.get(0).audio.get("narrationClip"));
        assertEquals("common/countdown-2.wav", digitBeats.get(1).audio.get("narrationClip"));
        assertEquals("common/countdown-1.wav", digitBeats.get(2).audio.get("narrationClip"));

        // Full reveal sentence clip attached ONLY at ANSWER_DISPLAYED, never before reveal
        assertEquals("turtle/reveal.wav", answer.audio.get("narrationClip"));
        assertEquals(NarrationCatalog.REVEAL, answer.audio.get("narrationCue"));
        assertTrue(tl.events.stream()
                .filter(e -> e.timestampMs < transition.timestampMs && e.type != EventType.CHALLENGE_STARTED)
                .noneMatch(e -> (e.text != null && e.text.toLowerCase().contains("turtle"))
                        || "turtle/reveal.wav".equals(e.audio.get("narrationClip"))),
                "Answer must never be spoken or displayed before the final reveal");

        // Like prompt is disabled by default when likePromptEnabled=false
        Project kidsDefault = sampleTurtleProject("en-US", narrRoot, false);
        Timeline kidsTl = generator.generate(kidsDefault, "en-US");
        assertTrue(kidsTl.events.stream()
                .noneMatch(e -> Boolean.TRUE.equals(e.visual.get("likeAnimation"))),
                "Like prompt must be disabled when likePromptEnabled is false");
    }

    private static Project sampleTurtleProject(String locale, Path narrRoot, boolean likePromptEnabled) {
        Project p = new Project();
        p.id = "turtle-test";
        p.name = "Turtle Challenge";
        p.video = new VideoSettings();
        p.video.durationSeconds = 25;
        p.video.fps = 30;
        p.video.width = 1080;
        p.video.height = 1920;
        p.engagement = new EngagementSettings();
        p.engagement.enabled = false;
        p.engagement.thumbsUp = false;
        p.engagement.subscribeAnimation = false;

        Challenge ch = new Challenge();
        ch.id = "c1";
        ch.name = "Turtle";
        ch.difficulty = Difficulty.EASY;
        ch.gridWidth = 8;
        ch.gridHeight = 8;
        ch.maxColors = 4;
        ch.quiz = new QuizSettings();
        ch.quiz.enabled = true;
        ch.quiz.countdownSeconds = 2;
        ch.quiz.paintDuringMessage = true;
        ch.quiz.clueMilestonesPercent = new ArrayList<>();
        ch.quiz.milestonePercents = new ArrayList<>();
        ch.quiz.clues = new ArrayList<>();
        ch.animation = new AnimationSettings();
        ch.animation.adaptSpeedToDuration = true;
        ch.animation.randomSeed = 42L;
        ch.audio = new AudioSettings();
        ch.audio.muted = false;
        ch.audio.narrationEnabled = true;
        ch.audio.narrationSource = "local";
        ch.audio.narrationLibraryDir = narrRoot.toString();
        ch.audio.narrationProjectKey = "turtle";
        ch.finalReveal = new FinalRevealSettings();
        ch.finalReveal.displayDurationSeconds = 4;
        ch.finalReveal.transitionDurationSeconds = 1;
        ch.finalReveal.askFinalGuess = true;
        ch.finalReveal.likePromptEnabled = likePromptEnabled;
        ch.finalReveal.letsRevealEnabled = true;
        ch.finalReveal.separateCountdownClips = true;
        ch.finalReveal.naturalPauseMs = 250;

        PaletteColor c1 = new PaletteColor();
        c1.id = "k1";
        c1.hex = "#22AA66";
        c1.number = 1;
        c1.cellCount = 16;
        ColorPalette palette = new ColorPalette();
        palette.colors = List.of(c1);
        ch.palette = palette;

        PixelGrid grid = new PixelGrid();
        grid.width = 8;
        grid.height = 8;
        for (int i = 0; i < 16; i++) {
            PixelCell cell = new PixelCell();
            cell.row = i / 8;
            cell.col = i % 8;
            cell.paintable = true;
            cell.colorId = "k1";
            cell.colorNumber = 1;
            cell.finalColor = "#22AA66";
            grid.cells.add(cell);
        }
        ch.grid = grid;

        LocalizedChallengeContent loc = new LocalizedChallengeContent();
        loc.question = "Can you guess the mystery animal?";
        loc.answer = "Turtle";
        loc.narrationReveal = "[excited] It's a turtle!";
        loc.congratulations = "Great job!";
        ch.localized = new LinkedHashMap<>();
        ch.localized.put(locale, loc);
        p.challenges.add(ch);
        return p;
    }
}
