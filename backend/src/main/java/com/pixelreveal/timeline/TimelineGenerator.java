package com.pixelreveal.timeline;

import com.pixelreveal.common.Ids;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.project.model.ProjectModels;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

@Service
public class TimelineGenerator {
    private final LocalizationService localization;
    private final EngagementRules engagementRules;
    private final PaintingOrderService paintingOrder;

    public TimelineGenerator(LocalizationService localization, EngagementRules engagementRules, PaintingOrderService paintingOrder) {
        this.localization = localization;
        this.engagementRules = engagementRules;
        this.paintingOrder = paintingOrder;
    }

    public Timeline generate(Project project, String language) {
        Timeline timeline = new Timeline();
        timeline.id = Ids.newId();
        timeline.projectId = project.id;
        timeline.language = language;
        timeline.fps = project.video.fps;
        timeline.width = project.video.width;
        timeline.height = project.video.height;
        timeline.randomSeed = project.challenges.isEmpty() ? 42L : project.challenges.getFirst().animation.randomSeed;

        long t = 0;
        add(timeline, EventType.VIDEO_STARTED, null, t, 0, language, null);

        LocalizedContent loc = project.localized.getOrDefault(language, new LocalizedContent());
        add(timeline, EventType.INTRO_STARTED, null, t, 2000, language, loc.intro != null ? loc.intro : localization.msg(language, "intro.default"));
        t += 2000;
        add(timeline, EventType.INTRO_COMPLETED, null, t, 0, language, null);

        int challengeCount = project.challenges.size();
        int targetMs = project.video.durationSeconds * 1000;
        int introOutroBudget = 5000 + (challengeCount > 1 ? challengeCount * 800 : 0);
        int paintingBudget = Math.max(8000, targetMs - introOutroBudget);

        for (int i = 0; i < challengeCount; i++) {
            Challenge challenge = project.challenges.get(i);
            int challengeBudget = paintingBudget / Math.max(1, challengeCount);
            t = appendChallenge(timeline, project, challenge, language, t, challengeBudget);
            if (i < challengeCount - 1) {
                add(timeline, EventType.TRANSITION_STARTED, challenge.id, t, 600, language, null);
                t += 600;
                add(timeline, EventType.TRANSITION_COMPLETED, challenge.id, t, 0, language, null);
            }
        }

        String outro = loc.outro != null ? loc.outro : localization.msg(language, "outro.default");
        add(timeline, EventType.OUTRO_STARTED, null, t, 2000, language, outro);
        String engagement = engagementRules.resolveEngagementMessage(project, language);
        if (engagement != null) {
            TimelineEvent eng = add(timeline, EventType.ENGAGEMENT_DISPLAYED, null, t + 200, 1800, language, engagement);
            eng.layer = 5;
        }
        t += 2000;
        add(timeline, EventType.VIDEO_COMPLETED, null, t, 0, language, null);
        timeline.durationMs = (int) t;
        timeline.events.sort(Comparator.comparingLong((TimelineEvent e) -> e.timestampMs).thenComparingInt(e -> e.layer));
        return timeline;
    }

    private long appendChallenge(Timeline timeline, Project project, Challenge challenge, String language, long t, int budgetMs) {
        LocalizedChallengeContent lc = challenge.localized.getOrDefault(language, defaultChallengeContent(challenge, language));
        add(timeline, EventType.CHALLENGE_STARTED, challenge.id, t, 0, language, challenge.name);
        TimelineEvent question = add(timeline, EventType.QUESTION_DISPLAYED, challenge.id, t, 2500, language, lc.question);
        question.layer = 4;
        t += 2500;

        List<PixelCell> ordered = paintingOrder.orderCells(challenge);
        List<PaletteColor> colorOrder = paintingOrder.orderedColors(challenge);

        // Adapt speed
        long paintStart = t;
        int paintable = (int) ordered.stream().filter(c -> c.paintable).count();
        double cps = challenge.animation.cellsPerSecond;
        if (challenge.animation.adaptSpeedToDuration && paintable > 0) {
            int clueBudget = challenge.quiz.enabled ? challenge.quiz.clues.size() * challenge.quiz.pauseDurationMs : 0;
            int revealBudget = 3500;
            int available = Math.max(3000, budgetMs - clueBudget - revealBudget - 2500);
            cps = Math.max(2.0, paintable / (available / 1000.0));
        }
        long cellGap = Math.max(20, (long) (1000.0 / cps));
        if (challenge.animation.delayBetweenCellsMs > 0) {
            cellGap = Math.max(cellGap, challenge.animation.delayBetweenCellsMs);
        }

        Map<String, Integer> paintedPerColor = new HashMap<>();
        Map<String, Integer> totalPerColor = challenge.palette.colors.stream()
                .collect(Collectors.toMap(c -> c.id, c -> c.cellCount));
        int painted = 0;
        String currentColor = null;
        int colorsCompleted = 0;
        List<QuizClue> remainingClues = new ArrayList<>(challenge.quiz.clues);

        for (PixelCell cell : ordered) {
            if (!cell.paintable) continue;
            if (currentColor == null || !currentColor.equals(cell.colorId)) {
                if (currentColor != null) {
                    add(timeline, EventType.COLOR_GROUP_COMPLETED, challenge.id, t, 0, language, null).colorId = currentColor;
                    colorsCompleted++;
                    t += challenge.animation.delayBetweenColorGroupsMs;
                    // Clues after N colors
                    t = maybeShowClues(timeline, challenge, language, t, colorsCompleted, painted, paintable, remainingClues, lc);
                }
                currentColor = cell.colorId;
                TimelineEvent start = add(timeline, EventType.COLOR_GROUP_STARTED, challenge.id, t, 0, language, null);
                start.colorId = currentColor;
                start.colorNumber = cell.colorNumber;
                start.hexColor = cell.finalColor;
            }

            TimelineEvent paint = add(timeline, EventType.CELL_PAINTED, challenge.id, t, challenge.animation.cellDurationMs, language, null);
            paint.row = cell.row;
            paint.col = cell.col;
            paint.colorId = cell.colorId;
            paint.colorNumber = cell.colorNumber;
            paint.hexColor = cell.finalColor;
            paint.soundId = challenge.audio.muted ? null : challenge.audio.soundType.name();
            paint.animation.put("style", challenge.animation.style.name());
            paint.audio.put("volume", challenge.audio.volume);
            paint.audio.put("pitch", challenge.audio.pitch);
            paint.audio.put("pitchVariation", challenge.audio.pitchVariation);
            paint.audio.put("volumeVariation", challenge.audio.volumeVariation);
            paint.audio.put("seed", challenge.animation.randomSeed + painted);

            TimelineEvent sound = add(timeline, EventType.SOUND_PLAYED, challenge.id, t, 120, language, null);
            sound.soundId = paint.soundId;
            sound.audio.putAll(paint.audio);
            sound.layer = 2;

            paintedPerColor.merge(cell.colorId, 1, Integer::sum);
            painted++;
            t += cellGap;

            // percent-based clues
            int percent = paintable == 0 ? 100 : (painted * 100 / paintable);
            t = maybeShowPercentClues(timeline, challenge, language, t, percent, remainingClues, lc);
        }
        if (currentColor != null) {
            add(timeline, EventType.COLOR_GROUP_COMPLETED, challenge.id, t, 0, language, null).colorId = currentColor;
            colorsCompleted++;
        }

        // Countdown + reveal
        if (challenge.quiz.enabled) {
            TimelineEvent cd = add(timeline, EventType.COUNTDOWN_STARTED, challenge.id, t, challenge.quiz.countdownSeconds * 1000L, language,
                    lc.countdownMessage != null ? lc.countdownMessage : localization.msg(language, "quiz.lastChance"));
            cd.layer = 4;
            t += Math.max(500, challenge.quiz.countdownSeconds * 1000L);
            add(timeline, EventType.COUNTDOWN_COMPLETED, challenge.id, t, 0, language, null);
        }

        add(timeline, EventType.IMAGE_REVEALED, challenge.id, t, 500, language, null);
        TimelineEvent answer = add(timeline, EventType.ANSWER_DISPLAYED, challenge.id, t, 2500, language, lc.answer);
        answer.layer = 4;
        TimelineEvent celeb = add(timeline, EventType.CELEBRATION_STARTED, challenge.id, t, 2500, language,
                lc.congratulations != null ? lc.congratulations : localization.msg(language, "celebrate.greatJob"));
        celeb.visual.put("effect", challenge.quiz.celebration.name());
        celeb.soundId = SoundType.CELEBRATION.name();
        celeb.layer = 3;
        t += 2800;
        add(timeline, EventType.CHALLENGE_COMPLETED, challenge.id, t, 0, language, null);
        timeline.metadata.put("paintStartMs." + challenge.id, paintStart);
        timeline.metadata.put("cellsPainted." + challenge.id, painted);
        return t;
    }

    private long maybeShowClues(Timeline timeline, Challenge challenge, String language, long t,
                                int colorsCompleted, int painted, int total,
                                List<QuizClue> remaining, LocalizedChallengeContent lc) {
        if (!challenge.quiz.enabled) return t;
        List<QuizClue> hit = remaining.stream()
                .filter(c -> c.afterColorsCompleted > 0 && c.afterColorsCompleted == colorsCompleted)
                .toList();
        for (QuizClue clue : hit) {
            remaining.remove(clue);
            String text = clue.text.getOrDefault(language, fallbackClue(lc, clue, language));
            TimelineEvent msg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, t, challenge.quiz.pauseDurationMs, language, text);
            msg.layer = 4;
            if (!challenge.quiz.paintDuringMessage) {
                t += challenge.quiz.pauseDurationMs;
                add(timeline, EventType.QUIZ_MESSAGE_HIDDEN, challenge.id, t, 0, language, null);
            }
        }
        return t;
    }

    private long maybeShowPercentClues(Timeline timeline, Challenge challenge, String language, long t,
                                       int percent, List<QuizClue> remaining, LocalizedChallengeContent lc) {
        if (!challenge.quiz.enabled) return t;
        List<QuizClue> hit = new ArrayList<>();
        for (QuizClue clue : remaining) {
            if (clue.atPercent != null && percent >= clue.atPercent) {
                hit.add(clue);
            }
        }
        for (QuizClue clue : hit) {
            remaining.remove(clue);
            String text = clue.text.getOrDefault(language, fallbackClue(lc, clue, language));
            TimelineEvent msg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, t, challenge.quiz.pauseDurationMs, language, text);
            msg.layer = 4;
            if (!challenge.quiz.paintDuringMessage) {
                t += challenge.quiz.pauseDurationMs;
                add(timeline, EventType.QUIZ_MESSAGE_HIDDEN, challenge.id, t, 0, language, null);
            }
        }
        return t;
    }

    private String fallbackClue(LocalizedChallengeContent lc, QuizClue clue, String language) {
        if (lc.clueTexts != null && !lc.clueTexts.isEmpty()) {
            return lc.clueTexts.get(Math.min(lc.clueTexts.size() - 1, Math.max(0, clue.afterColorsCompleted - 1)));
        }
        return localization.msg(language, "quiz.clue");
    }

    private LocalizedChallengeContent defaultChallengeContent(Challenge challenge, String language) {
        LocalizedChallengeContent lc = new LocalizedChallengeContent();
        lc.question = localization.msg(language, "quiz.guessAnimal");
        lc.answer = localization.msg(language, "sample.dinosaur.answer");
        lc.characterName = localization.msg(language, "sample.dinosaur.name");
        lc.congratulations = localization.msg(language, "celebrate.greatJob");
        lc.countdownMessage = localization.msg(language, "quiz.lastChance");
        lc.clueTexts = List.of(
                localization.msg(language, "quiz.anyGuesses"),
                localization.msg(language, "quiz.anotherClue")
        );
        return lc;
    }

    private TimelineEvent add(Timeline timeline, EventType type, String challengeId, long ts, long duration, String language, String text) {
        TimelineEvent e = new TimelineEvent();
        e.id = Ids.newId();
        e.type = type;
        e.challengeId = challengeId;
        e.timestampMs = ts;
        e.durationMs = duration;
        e.language = language;
        e.text = text;
        e.layer = 1;
        timeline.events.add(e);
        return e;
    }
}
