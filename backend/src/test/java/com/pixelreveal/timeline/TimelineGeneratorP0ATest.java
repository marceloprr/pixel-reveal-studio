package com.pixelreveal.timeline;

import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.localization.LocalizationService;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** P0-A pacing: early concurrent painting, no early engagement, continuous active paint. */
class TimelineGeneratorP0ATest {
    private final LocalizationService localization = new LocalizationService();
    private final TimelineGenerator generator = new TimelineGenerator(
            localization, new EngagementRules(localization), new PaintingOrderService());

    @Test
    void firstPaintIsWithinPreferredOpeningWindow() {
        Timeline tl = generator.generate(sampleFinaleProject(25, "en-US", true), "en-US");
        TimelineEvent firstPaint = first(tl, EventType.CELL_PAINTED);
        assertTrue(firstPaint.timestampMs >= 300 && firstPaint.timestampMs <= 1_000,
                "first paint preferred 300–1000ms, was " + firstPaint.timestampMs);
        assertTrue(firstPaint.timestampMs <= TimelineGenerator.OPENING_PAINT_LEAD_MS + 50);
    }

    @Test
    void openingQuestionUsesSnappyEaseInSyncedWithVoiceLead() {
        Timeline tl = generator.generate(sampleFinaleProject(25, "en-US", true), "en-US");
        TimelineEvent question = first(tl, EventType.QUESTION_DISPLAYED);
        assertEquals(0, question.timestampMs);
        assertTrue(Boolean.TRUE.equals(question.visual.get("suppressBubble")));
        assertFalse(Boolean.TRUE.equals(question.visual.get("overBoard")));
        assertFalse(Boolean.TRUE.equals(question.visual.get("hero")));
        Object ease = question.visual.get("easeInMs");
        assertNotNull(ease);
        assertTrue(((Number) ease).intValue() <= 220, "opening ease-in should land with the narration");
    }

    @Test
    void questionAndDifficultyOverlapPainting() {
        Timeline tl = generator.generate(sampleFinaleProject(25, "en-US", true), "en-US");
        TimelineEvent firstPaint = first(tl, EventType.CELL_PAINTED);
        TimelineEvent question = first(tl, EventType.QUESTION_DISPLAYED);
        assertTrue(Boolean.TRUE.equals(question.visual.get("paintDuringMessage")));
        assertTrue(Boolean.TRUE.equals(question.visual.get("suppressBubble")));
        assertFalse(Boolean.TRUE.equals(question.visual.get("blankBoard")));
        assertTrue(question.timestampMs <= firstPaint.timestampMs);
        assertTrue(question.timestampMs + question.durationMs > firstPaint.timestampMs,
                "question must still be active after painting starts");

        TimelineEvent diff = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("highlightDifficultyBadge")))
                .findFirst()
                .orElseThrow();
        assertTrue(diff.timestampMs >= firstPaint.timestampMs);
        assertTrue(diff.timestampMs <= 1_200, "difficulty around 1s, was " + diff.timestampMs);
        assertTrue(cellsPaintedDuring(tl, diff.timestampMs, diff.timestampMs + Math.max(1, diff.durationMs)) > 0
                        || firstPaint.timestampMs < diff.timestampMs,
                "painting continues around difficulty");
    }

    @Test
    void percentCluesUseDedicatedAreaAndDoNotOverlapEachOther() {
        Project p = sampleFinaleProject(25, "en-US", true);
        Challenge ch = p.challenges.getFirst();
        ch.quiz.clueMilestonesPercent = List.of(15, 35);
        QuizClue c1 = new QuizClue();
        c1.text = Map.of("en-US", "First clue text");
        QuizClue c2 = new QuizClue();
        c2.text = Map.of("en-US", "Second clue text");
        ch.quiz.clues = List.of(c1, c2);
        addCells(ch, 80);

        Timeline tl = generator.generate(p, "en-US");
        List<TimelineEvent> clues = tl.events.stream()
                .filter(e -> e.type == EventType.QUIZ_MESSAGE_DISPLAYED && e.visual.get("cluePercent") != null)
                .toList();
        assertEquals(2, clues.size());
        for (TimelineEvent clue : clues) {
            assertTrue(Boolean.TRUE.equals(clue.visual.get("clueArea")));
            assertFalse(Boolean.TRUE.equals(clue.visual.get("overBoard")));
            assertTrue(clue.durationMs >= 2_800);
        }
        long end0 = clues.get(0).timestampMs + clues.get(0).durationMs;
        assertTrue(end0 <= clues.get(1).timestampMs,
                "clue cards must not overlap: end0=" + end0 + " start1=" + clues.get(1).timestampMs);
    }

    @Test
    void percentCluesDoNotPausePaintingClock() {
        Project p = sampleFinaleProject(25, "en-US", true);
        Challenge ch = p.challenges.getFirst();
        ch.quiz.clueMilestonesPercent = List.of(20, 50);
        QuizClue c1 = new QuizClue();
        c1.text = Map.of("en-US", "Clue one");
        QuizClue c2 = new QuizClue();
        c2.text = Map.of("en-US", "Clue two");
        ch.quiz.clues = List.of(c1, c2);
        // More cells so clues fire mid-paint.
        addCells(ch, 40);

        Timeline tl = generator.generate(p, "en-US");
        List<TimelineEvent> clues = tl.events.stream()
                .filter(e -> e.type == EventType.QUIZ_MESSAGE_DISPLAYED && e.visual.get("cluePercent") != null)
                .toList();
        assertFalse(clues.isEmpty());
        for (TimelineEvent clue : clues) {
            long nextPaintGap = tl.events.stream()
                    .filter(e -> e.type == EventType.CELL_PAINTED && e.timestampMs >= clue.timestampMs)
                    .mapToLong(e -> e.timestampMs - clue.timestampMs)
                    .min()
                    .orElse(Long.MAX_VALUE);
            assertTrue(nextPaintGap < 500,
                    "paint must continue near clue at " + clue.timestampMs + ", next gap=" + nextPaintGap);
        }
    }

    @Test
    void closingEngagementAfterAnswerAndNeverWhenDisabled() {
        Timeline on = generator.generate(sampleFinaleProject(25, "en-US", true), "en-US");
        TimelineEvent answer = first(on, EventType.ANSWER_DISPLAYED);
        // Mid-paint LIKE CTA is allowed before the answer; closing subscribe/outro stays after.
        TimelineEvent closing = on.events.stream()
                .filter(e -> e.type == EventType.ENGAGEMENT_DISPLAYED
                        && !Boolean.TRUE.equals(e.visual.get("midPaintLike")))
                .findFirst()
                .orElseThrow();
        assertTrue(closing.timestampMs >= answer.timestampMs);
        assertTrue(on.events.stream().noneMatch(e ->
                e.type == EventType.QUESTION_DISPLAYED && Boolean.TRUE.equals(e.visual.get("likeAnimation"))));

        Project off = sampleFinaleProject(25, "en-US", false);
        Timeline disabled = generator.generate(off, "en-US");
        assertTrue(disabled.events.stream().noneMatch(e -> e.type == EventType.ENGAGEMENT_DISPLAYED));
        assertTrue(disabled.events.stream().noneMatch(e ->
                Boolean.TRUE.equals(e.visual.get("midPaintLike"))));
    }

    @Test
    void midPaintLikeShowsButtonAndCountdownUsesGrowingDigits() {
        Timeline tl = generator.generate(sampleFinaleProject(25, "en-US", true), "en-US");
        TimelineEvent diff = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("highlightDifficultyBadge")))
                .findFirst().orElseThrow();
        TimelineEvent like = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("midPaintLike")))
                .findFirst().orElseThrow();
        assertTrue(like.timestampMs >= diff.timestampMs);
        assertEquals(EventType.ENGAGEMENT_DISPLAYED, like.type);
        assertEquals("Like this video if you got it right!", like.text);
        assertTrue(Boolean.TRUE.equals(like.visual.get("likeAnimation")));
        assertTrue(Boolean.TRUE.equals(like.visual.get("thumbsUp")));
        assertTrue(tl.events.stream().noneMatch(e -> Boolean.TRUE.equals(e.visual.get("badgeFlyFromBoard"))));

        TimelineEvent countdown = first(tl, EventType.COUNTDOWN_STARTED);
        assertTrue(Boolean.TRUE.equals(countdown.visual.get("digitCountdown")));
        assertFalse(Boolean.TRUE.equals(countdown.visual.get("screenFade")));

        long nextPaintGap = tl.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED && e.timestampMs >= like.timestampMs)
                .mapToLong(e -> e.timestampMs - like.timestampMs)
                .min()
                .orElse(Long.MAX_VALUE);
        assertTrue(nextPaintGap < 500, "paint must continue near mid-paint like, next gap=" + nextPaintGap);
    }

    @Test
    void allPixelsPaintBeforeRevealAndDurationFits() {
        Project p = sampleFinaleProject(25, "en-US", true);
        Timeline tl = generator.generate(p, "en-US");
        long paints = tl.events.stream().filter(e -> e.type == EventType.CELL_PAINTED).count();
        long paintable = p.challenges.getFirst().grid.cells.stream().filter(c -> c.paintable).count();
        assertEquals(paintable, paints);

        long lastPaint = tl.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .mapToLong(e -> e.timestampMs)
                .max().orElse(0);
        long reveal = first(tl, EventType.FINAL_REVEAL_TRANSITION_STARTED).timestampMs;
        assertTrue(lastPaint <= reveal);

        TimelineEvent countdown = first(tl, EventType.COUNTDOWN_STARTED);
        assertTrue(countdown.timestampMs < lastPaint,
                "default finale countdown still overlaps the last painted cells");
        long countdownEnd = countdown.timestampMs + countdown.durationMs;
        assertTrue(countdownEnd >= lastPaint,
                "countdown ended at " + countdownEnd + " before last paint " + lastPaint);
        assertTrue(countdownEnd - lastPaint <= 550,
                "painting and countdown must finish together, gap=" + (countdownEnd - lastPaint));
        assertTrue(cellsPaintedDuring(tl, countdown.timestampMs, countdownEnd) > 0,
                "painting must continue during the countdown");

        assertTrue(tl.durationMs >= 25_000);
        assertTrue(tl.events.stream().allMatch(e -> e.timestampMs <= tl.durationMs + 1));
    }

    @Test
    void countdownAfterPaintWaitsUntilEveryCellIsPainted() {
        Project p = sampleFinaleProject(30, "en-US", true);
        p.challenges.getFirst().finalReveal.countdownAfterPaint = true;
        Timeline tl = generator.generate(p, "en-US");

        long lastPaint = tl.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .mapToLong(e -> e.timestampMs)
                .max().orElse(0);
        TimelineEvent countdown = first(tl, EventType.COUNTDOWN_STARTED);
        long reveal = first(tl, EventType.FINAL_REVEAL_TRANSITION_STARTED).timestampMs;

        assertTrue(countdown.timestampMs >= lastPaint,
                "countdown started at " + countdown.timestampMs + " before last paint " + lastPaint);
        assertTrue(countdown.timestampMs + countdown.durationMs <= reveal);
        long paintsDuringCountdown = cellsPaintedDuring(tl, countdown.timestampMs, countdown.timestampMs + countdown.durationMs);
        assertEquals(0, paintsDuringCountdown, "painting must be finished before the countdown");
    }

    @Test
    void activePaintingIdleGapsStayUnder500ms() {
        Timeline tl = generator.generate(sampleFinaleProject(30, "en-US", true), "en-US");
        List<Long> paints = tl.events.stream()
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

    @Test
    void deterministicAcrossRuns() {
        Project p = sampleFinaleProject(25, "en-US", true);
        Timeline a = generator.generate(p, "en-US");
        Timeline b = generator.generate(p, "en-US");
        assertEquals(a.events.size(), b.events.size());
        for (int i = 0; i < a.events.size(); i++) {
            assertEquals(a.events.get(i).type, b.events.get(i).type);
            assertEquals(a.events.get(i).timestampMs, b.events.get(i).timestampMs);
        }
    }

    @Test
    void portugueseTimelineKeepsSamePaintStartWindow() {
        Project p = sampleFinaleProject(25, "pt-BR", true);
        LocalizedChallengeContent loc = p.challenges.getFirst().localized.get("pt-BR");
        loc.question = "Você consegue adivinhar o animal?";
        loc.answer = "Dinossauro";
        loc.congratulations = "Parabéns!";
        Timeline tl = generator.generate(p, "pt-BR");
        TimelineEvent firstPaint = first(tl, EventType.CELL_PAINTED);
        assertTrue(firstPaint.timestampMs <= 1_000, "pt-BR first paint " + firstPaint.timestampMs);
        assertEquals("Você consegue adivinhar o animal?", first(tl, EventType.QUESTION_DISPLAYED).text);
    }

    @Test
    void customDurationsRemainSupported() {
        for (int seconds : List.of(20, 25, 30, 35, 45)) {
            Timeline tl = generator.generate(sampleFinaleProject(seconds, "en-US", true), "en-US");
            assertTrue(first(tl, EventType.CELL_PAINTED).timestampMs <= 1_000);
            assertTrue(tl.durationMs >= seconds * 1000L - 50);
        }
    }

    private static long cellsPaintedDuring(Timeline tl, long from, long to) {
        return tl.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .filter(e -> e.timestampMs >= from && e.timestampMs <= to)
                .count();
    }

    private static TimelineEvent first(Timeline tl, EventType type) {
        return tl.events.stream().filter(e -> e.type == type).findFirst().orElseThrow();
    }

    private static Project sampleFinaleProject(int durationSeconds, String language, boolean engagementEnabled) {
        Project p = new Project();
        p.id = "dino-easy";
        p.name = "Dinosaur Challenge — Easy";
        p.video = new VideoSettings();
        p.video.durationSeconds = durationSeconds;
        p.video.fps = 30;
        p.video.width = 1080;
        p.video.height = 1920;
        p.engagement = new EngagementSettings();
        p.engagement.enabled = engagementEnabled;
        p.engagement.subscribeAnimation = engagementEnabled;

        Challenge ch = new Challenge();
        ch.id = "c1";
        ch.name = "Dino";
        ch.difficulty = Difficulty.EASY;
        ch.showDifficultyBadge = true;
        ch.gridWidth = 8;
        ch.gridHeight = 8;
        ch.maxColors = 4;
        ch.quiz = new QuizSettings();
        ch.quiz.enabled = true;
        ch.quiz.countdownSeconds = 2;
        ch.quiz.paintDuringMessage = true;
        ch.quiz.clueMilestonesPercent = new ArrayList<>();
        ch.quiz.milestonePercents = new ArrayList<>(); // empty → still defaults to 25/50/75 overlays (non-blocking)
        ch.quiz.clues = new ArrayList<>();
        ch.animation = new AnimationSettings();
        ch.animation.adaptSpeedToDuration = true;
        ch.animation.cellsPerSecond = 40;
        ch.animation.delayBetweenColorGroupsMs = 400;
        ch.animation.randomSeed = 42L;
        ch.audio = new AudioSettings();
        ch.audio.muted = true;
        ch.finalReveal = new FinalRevealSettings();
        ch.finalReveal.displayDurationSeconds = 3;
        ch.finalReveal.transitionDurationSeconds = 1;

        PaletteColor c1 = new PaletteColor();
        c1.id = "k1";
        c1.hex = "#FF0000";
        c1.number = 1;
        c1.cellCount = 16;
        ColorPalette palette = new ColorPalette();
        palette.colors = List.of(c1);
        ch.palette = palette;

        PixelGrid grid = new PixelGrid();
        grid.width = 8;
        grid.height = 8;
        ch.grid = grid;
        addCells(ch, 16);

        LocalizedChallengeContent loc = new LocalizedChallengeContent();
        loc.question = language.startsWith("pt") ? "Você consegue adivinhar o animal?" : "Can you guess the animal?";
        loc.answer = language.startsWith("pt") ? "Dinossauro" : "Dinosaur";
        loc.congratulations = language.startsWith("pt") ? "Parabéns!" : "Great job!";
        ch.localized = new LinkedHashMap<>();
        ch.localized.put(language, loc);
        p.challenges.add(ch);
        return p;
    }

    private static void addCells(Challenge ch, int count) {
        ch.grid.cells.clear();
        for (int i = 0; i < count; i++) {
            PixelCell cell = new PixelCell();
            cell.row = i / 8;
            cell.col = i % 8;
            cell.paintable = true;
            cell.colorId = "k1";
            cell.colorNumber = 1;
            cell.finalColor = "#FF0000";
            ch.grid.cells.add(cell);
        }
        ch.palette.colors.getFirst().cellCount = count;
    }
}
