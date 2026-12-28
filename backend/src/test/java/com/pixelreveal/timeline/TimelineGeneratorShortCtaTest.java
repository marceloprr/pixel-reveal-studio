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
import com.pixelreveal.project.model.ProjectModels.LocalizedContent;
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

class TimelineGeneratorShortCtaTest {
    private final TimelineGenerator generator = new TimelineGenerator(
            new LocalizationService(), new EngagementRules(new LocalizationService()), new PaintingOrderService());

    @Test
    void subscribeFollowsFirstClueLikeFollowsSecondAndVideoEndsAfterConfetti() {
        Timeline tl = generator.generate(sample(), "pt-BR");
        List<TimelineEvent> clues = tl.events.stream()
                .filter(e -> e.type == EventType.QUIZ_MESSAGE_DISPLAYED && e.visual.get("cluePercent") != null)
                .toList();
        assertEquals(3, clues.size());

        TimelineEvent subscribe = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("subscribeAnimation")))
                .findFirst().orElseThrow();
        TimelineEvent like = tl.events.stream()
                .filter(e -> Boolean.TRUE.equals(e.visual.get("midPaintLike")))
                .findFirst().orElseThrow();
        TimelineEvent celebration = first(tl, EventType.CELEBRATION_STARTED);

        assertTrue(subscribe.timestampMs >= clues.get(0).timestampMs + clues.get(0).durationMs,
                "subscribe should start after the first clue");
        assertTrue(subscribe.timestampMs < clues.get(1).timestampMs,
                "subscribe should finish before the second clue");
        assertTrue(like.timestampMs >= clues.get(1).timestampMs + clues.get(1).durationMs,
                "like should start after the second clue");
        assertTrue(like.timestampMs < clues.get(2).timestampMs,
                "like should finish before the third clue");
        assertEquals(1, tl.events.stream().filter(e -> Boolean.TRUE.equals(e.visual.get("midPaintLike"))).count());
        assertTrue(tl.events.stream().noneMatch(e -> e.type == EventType.ENGAGEMENT_DISPLAYED
                && e.timestampMs >= celebration.timestampMs));
        assertEquals(celebration.timestampMs + celebration.durationMs, tl.durationMs);
        assertTrue(tl.events.stream().anyMatch(e -> e.type == EventType.CELL_PAINTED
                && e.timestampMs > subscribe.timestampMs && e.timestampMs < subscribe.timestampMs + subscribe.durationMs),
                "painting should continue during the subscribe beat");

        TimelineEvent countdown = first(tl, EventType.COUNTDOWN_STARTED);
        long[] beatStarts = {
                clues.get(0).timestampMs,
                subscribe.timestampMs,
                clues.get(1).timestampMs,
                like.timestampMs,
                clues.get(2).timestampMs
        };
        assertTrue(beatStarts[0] < 5_000, "first clue should arrive soon after the opening question");
        long minGap = Long.MAX_VALUE;
        long maxGap = 0;
        for (int i = 1; i < beatStarts.length; i++) {
            long gap = beatStarts[i] - beatStarts[i - 1];
            minGap = Math.min(minGap, gap);
            maxGap = Math.max(maxGap, gap);
        }
        assertTrue(maxGap - minGap <= 1_200,
                "clue and action starts should be evenly spaced, gaps " + minGap + ".." + maxGap);
        assertTrue(clues.get(2).timestampMs + Math.min(clues.get(2).durationMs, 3_000) <= countdown.timestampMs + 80,
                "third clue should be readable before the countdown");
        assertTrue(countdown.timestampMs - clues.get(2).timestampMs >= 2_400,
                "countdown should not land on top of the third clue");
    }

    private static TimelineEvent first(Timeline timeline, EventType type) {
        return timeline.events.stream().filter(e -> e.type == type).findFirst().orElseThrow();
    }

    private static Project sample() {
        Project p = new Project();
        p.id = "short-cta";
        p.sceneTheme = "summer";
        p.video = new VideoSettings();
        p.video.durationSeconds = 35;
        p.video.fps = 30;
        p.video.width = 1080;
        p.video.height = 1920;
        p.engagement = new EngagementSettings();
        p.engagement.enabled = true;
        p.engagement.thumbsUp = true;
        p.engagement.subscribeAnimation = true;
        p.engagement.subscribeAfterClue = 1;
        p.engagement.likeAfterClue = 2;
        p.engagement.endAfterCelebration = true;
        p.engagement.messages.put("pt-BR", "Não esqueça de se inscrever!");

        Challenge ch = new Challenge();
        ch.id = "c1";
        ch.difficulty = Difficulty.HARD;
        ch.gridWidth = 8;
        ch.gridHeight = 8;
        ch.quiz = new QuizSettings();
        ch.quiz.enabled = true;
        ch.quiz.countdownSeconds = 2;
        ch.quiz.paintDuringMessage = true;
        ch.quiz.clueMilestonesPercent = new ArrayList<>(List.of(25, 50, 75));
        ch.quiz.clues = new ArrayList<>();
        ch.quiz.clues.add(clue("c1", 25, "Este lugar é cheio de diversão no verão."));
        ch.quiz.clues.add(clue("c2", 50, "Aqui você encontra piscinas e boias coloridas."));
        ch.quiz.clues.add(clue("c3", 75, "Tobogãs gigantes tornam essa aventura emocionante."));
        ch.animation = new AnimationSettings();
        ch.animation.adaptSpeedToDuration = true;
        ch.animation.randomSeed = 7L;
        ch.audio = new AudioSettings();
        ch.audio.muted = true;
        ch.finalReveal = new FinalRevealSettings();
        ch.finalReveal.displayDurationSeconds = 4;
        ch.finalReveal.transitionDurationSeconds = 1;

        PaletteColor color = new PaletteColor();
        color.id = "k1";
        color.hex = "#22AADD";
        color.number = 1;
        color.cellCount = 48;
        ColorPalette palette = new ColorPalette();
        palette.colors = List.of(color);
        ch.palette = palette;
        PixelGrid grid = new PixelGrid();
        grid.width = 8;
        grid.height = 8;
        for (int i = 0; i < 48; i++) {
            PixelCell cell = new PixelCell();
            cell.row = i / 8;
            cell.col = i % 8;
            cell.paintable = true;
            cell.colorId = "k1";
            cell.colorNumber = 1;
            cell.finalColor = "#22AADD";
            grid.cells.add(cell);
        }
        ch.grid = grid;

        LocalizedChallengeContent loc = new LocalizedChallengeContent();
        loc.question = "Você consegue adivinhar este mistério de verão?";
        loc.answer = "Parque Aquático";
        loc.congratulations = "Incrível! Você conseguiu!";
        ch.localized = new LinkedHashMap<>(Map.of("pt-BR", loc));
        LocalizedContent projectLoc = new LocalizedContent();
        projectLoc.engagementMessage = "Não esqueça de se inscrever!";
        p.localized.put("pt-BR", projectLoc);
        p.challenges.add(ch);
        return p;
    }

    private static QuizClue clue(String id, int percent, String text) {
        QuizClue clue = new QuizClue();
        clue.id = id;
        clue.atPercent = percent;
        clue.text = new LinkedHashMap<>(Map.of("pt-BR", text));
        return clue;
    }
}
