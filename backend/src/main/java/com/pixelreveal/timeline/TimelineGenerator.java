package com.pixelreveal.timeline;

import com.pixelreveal.common.Ids;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationCatalog;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationPhraseMap;
import com.pixelreveal.narration.NarrationTextUtil;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
@Service
public class TimelineGenerator {
    /** Silence kept after a narration clip before its overlay hides. */
    static final long NARRATION_TAIL_MS = 250;
    /** Minimum gap between two narration clips. */
    static final long NARRATION_GAP_MS = 150;
    /**
     * P0-A: brief settle so frame 0 shows the full game layout before the first cell paints.
     * Kept inside the preferred 300–700 ms opening window.
     */
    static final int OPENING_PAINT_LEAD_MS = 450;
    /** P0-A: difficulty badge announcement offset from challenge start (painting already running). */
    static final int DIFFICULTY_ANNOUNCE_AT_MS = 1_000;
    /** P0-A: max intentional pause between color groups during active painting. */
    static final int MAX_COLOR_GROUP_IDLE_MS = 200;

    private final LocalizationService localization;
    private final EngagementRules engagementRules;
    private final PaintingOrderService paintingOrder;
    private final NarrationLibrary narration;

    public TimelineGenerator(LocalizationService localization, EngagementRules engagementRules, PaintingOrderService paintingOrder) {
        this(localization, engagementRules, paintingOrder, null);
    }

    @Autowired
    public TimelineGenerator(LocalizationService localization, EngagementRules engagementRules,
                             PaintingOrderService paintingOrder, NarrationLibrary narration) {
        this.localization = localization;
        this.engagementRules = engagementRules;
        this.paintingOrder = paintingOrder;
        this.narration = narration;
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
        timeline.metadata.put("sceneTheme", project.sceneTheme == null ? "default" : project.sceneTheme);

        int targetMs = Math.max(5_000, project.video.durationSeconds * 1000);
        boolean shortForm = targetMs <= 28_000;
        List<Challenge> paintable = project.challenges.stream()
                .filter(this::hasPaintableArt)
                .toList();
        int paintCount = Math.max(1, paintable.size());

        boolean finale = paintable.stream().anyMatch(c -> c.finalReveal != null);
        // P0-A: shorts/finales skip the classic intro hold so painting can start inside the first second.
        int introMs = shortForm || finale ? 0 : 1_600;
        Double configuredOutroSec = (!paintable.isEmpty() && paintable.getFirst().finalReveal != null)
                ? paintable.getFirst().finalReveal.outroDurationSeconds : null;
        int outroMs = configuredOutroSec != null
                ? (int) Math.round(Math.max(0.2, configuredOutroSec) * 1000)
                : (shortForm || finale ? 400 : 1_600);
        int transitionMs = paintable.size() > 1 ? 500 * (paintable.size() - 1) : 0;

        long t = 0;
        add(timeline, EventType.VIDEO_STARTED, null, t, 0, language, null);

        LocalizedContent loc = project.localized.getOrDefault(language, new LocalizedContent());
        if (introMs > 0) {
            add(timeline, EventType.INTRO_STARTED, null, t, introMs, language,
                    loc.intro != null ? loc.intro : localization.msg(language, "intro.default", project.sceneTheme));
            t += introMs;
            add(timeline, EventType.INTRO_COMPLETED, null, t, 0, language, null);
        }

        String engagement = engagementRules.resolveEngagementMessage(project, language);
        boolean subscribeCta = finale && project.engagement != null && project.engagement.subscribeAnimation
                && engagement != null;
        boolean endAfterCelebration = project.engagement != null && project.engagement.endAfterCelebration;
        boolean midSubscribe = project.engagement != null && project.engagement.subscribeAfterClue > 0;
        boolean closingSubscribe = subscribeCta && !endAfterCelebration && !midSubscribe;
        if (subscribeCta && isStaleEngagementMessage(loc.engagementMessage)) {
            engagement = localization.msg(language, "engage.subscribeCta", project.sceneTheme);
        }
        Voice outroVoice = new Voice(timeline, paintable.isEmpty() ? null : paintable.getFirst().audio, language);
        String engageCue = subscribeCta ? NarrationCatalog.SUBSCRIBE : NarrationCatalog.OUTRO;
        // Keep the closing subscribe CTA on screen long enough to read + tap.
        int engageMs = engagement == null ? 0 : (int) Math.max(shortForm || finale ? 3_200 : 2_400,
                outroVoice.windowMs(engageCue, EventType.ENGAGEMENT_DISPLAYED, engagement));
        // Final-reveal projects reserve the CTA length so the finale is never squeezed.
        int reservedShell = introMs + (closingSubscribe ? 0 : outroMs) + transitionMs
                + (finale ? (closingSubscribe || (!endAfterCelebration && !midSubscribe) ? engageMs : 400)
                : (shortForm ? 900 : 2_400));
        int paintPool = Math.max(3_000, targetMs - reservedShell);

        for (int i = 0; i < paintable.size(); i++) {
            Challenge challenge = paintable.get(i);
            int challengeBudget = paintPool / paintCount;
            t = appendChallenge(timeline, project, challenge, language, t, challengeBudget, shortForm);
            if (i < paintable.size() - 1) {
                add(timeline, EventType.TRANSITION_STARTED, challenge.id, t, 500, language, null);
                t += 500;
                add(timeline, EventType.TRANSITION_COMPLETED, challenge.id, t, 0, language, null);
            }
        }

        TimelineEvent eng = null;
        if (closingSubscribe) {
            // After celebration only. Fill leftover time up to the target — never extend past it for CTA.
            long ctaAt = t;
            if (engagement != null && ctaAt < targetMs) {
                int ctaMs = (int) Math.max(1, targetMs - ctaAt);
                eng = add(timeline, EventType.ENGAGEMENT_DISPLAYED, null, ctaAt, ctaMs, language, engagement);
                eng.layer = 5;
                eng.visual.put("subscribeAnimation", true);
                eng.visual.put("easeInMs", 220);
                eng.visual.put("easeOutMs", 200);
                outroVoice.attach(eng, engageCue);
                t = ctaAt + ctaMs;
            }
        } else if (!endAfterCelebration && !midSubscribe) {
            String outro = loc.outro != null ? loc.outro : localization.msg(language, "outro.default", project.sceneTheme);
            add(timeline, EventType.OUTRO_STARTED, null, t, outroMs, language, outro);
            t += outroMs;
            if (engagement != null) {
                // Classic layout: keep the closing engagement beat (and its outro narration) after celebration.
                int ctaMs = engageMs;
                if (t < targetMs) {
                    ctaMs = (int) Math.max(engageMs, targetMs - t);
                }
                eng = add(timeline, EventType.ENGAGEMENT_DISPLAYED, null, t, ctaMs, language, engagement);
                eng.layer = 5;
                outroVoice.attach(eng, NarrationCatalog.OUTRO);
                t += ctaMs;
            }
        }
        TimelineEvent completed = add(timeline, EventType.VIDEO_COMPLETED, null, t, 0, language, null);

        // Keep quiz pause pacing readable. Extending past the target is better than
        // crushing timestamps (which stacks narrations on top of each other).
        if (endAfterCelebration || t > targetMs + 50) {
            timeline.durationMs = (int) t;
            completed.timestampMs = timeline.durationMs;
        } else {
            timeline.durationMs = (int) Math.max(targetMs, t);
            completed.timestampMs = timeline.durationMs;
        }
        scheduleNarration(timeline, completed);
        alignOverlappingPaintWithCountdown(timeline);
        trimEvenCluesToCountdown(timeline);
        if (endAfterCelebration) {
            endAtCelebration(timeline, completed);
        }
        timeline.metadata.remove("midrollCues");
        if (timeline.durationMs != targetMs) {
            Map<String, Object> adj = new LinkedHashMap<>();
            adj.put("targetMs", targetMs);
            adj.put("actualMs", timeline.durationMs);
            adj.put("reason", endAfterCelebration
                    ? "video ends when the confetti celebration finishes"
                    : "quiz pauses, narration and the final reveal are never truncated");
            timeline.metadata.put("durationAdjusted", adj);
        }
        timeline.events.sort(Comparator.comparingLong((TimelineEvent e) -> e.timestampMs).thenComparingInt(e -> e.layer));
        return timeline;
    }

    private static long narrationLeadMs(EventType type) {
        return switch (type) {
            // Opening guess / clues: speak with the overlay, not after it has already appeared.
            case QUESTION_DISPLAYED, QUIZ_MESSAGE_DISPLAYED -> 0;
            case ANSWER_DISPLAYED -> 300; // let the reveal flash land first
            case COUNTDOWN_STARTED -> 100;
            default -> 150;
        };
    }

    /**
     * Turns cued events into {@link EventType#NARRATION_PLAYED} events. Clips never overlap: a clip that would
     * start before the previous one finished (+gap) waits; clips are never shortened or sped up.
     */
    private void scheduleNarration(Timeline timeline, TimelineEvent completed) {
        List<TimelineEvent> cued = timeline.events.stream()
                .filter(e -> e.audio.get("narrationClip") != null)
                .sorted(Comparator.comparingLong((TimelineEvent e) -> e.timestampMs).thenComparingInt(e -> e.layer))
                .toList();
        @SuppressWarnings("unchecked")
        Set<String> missing = (Set<String>) timeline.metadata.remove("narrationMissing");
        @SuppressWarnings("unchecked")
        Set<String> rejected = (Set<String>) timeline.metadata.remove("narrationRejected");
        if (cued.isEmpty() && missing == null && rejected == null) return;
        // Countdown SFX is not in the voice queue — push countdown later rather than silencing clues.
        long countdownAt = timeline.events.stream()
                .filter(e -> e.type == EventType.COUNTDOWN_STARTED)
                .mapToLong(e -> e.timestampMs)
                .min()
                .orElse(Long.MAX_VALUE);
        long voiceFree = 0;
        long end = 0;
        int delayed = 0;
        for (TimelineEvent e : cued) {
            long desired = e.timestampMs + narrationLeadMs(e.type);
            long start = Math.max(desired, voiceFree);
            long duration = ((Number) e.audio.get("narrationDurationMs")).longValue();
            boolean percentClue = e.type == EventType.QUIZ_MESSAGE_DISPLAYED
                    && e.visual != null && e.visual.get("cluePercent") != null;
            if (percentClue && countdownAt < Long.MAX_VALUE) {
                long needEnd = start + duration + NARRATION_GAP_MS;
                if (needEnd > countdownAt) {
                    long shift = needEnd - countdownAt;
                    shiftEventsFrom(timeline, countdownAt, shift);
                    countdownAt += shift;
                }
            }
            if (start > desired) {
                delayed++;
                // Keep on-screen copy tied to the spoken moment (clues / CTAs must not appear early).
                // Percent clues stay at their paint-progress time so a delayed line cannot drag the card
                // into the countdown window.
                if (syncVisualToNarration(e) && !percentClue) {
                    e.timestampMs = start - narrationLeadMs(e.type);
                }
            }
            TimelineEvent play = add(timeline, EventType.NARRATION_PLAYED, e.challengeId, start, duration, e.language, null);
            play.layer = 6;
            play.audio.put("narrationCue", e.audio.get("narrationCue"));
            play.audio.put("narrationClip", e.audio.get("narrationClip"));
            play.audio.put("narrationGain", e.audio.get("narrationGain"));
            play.audio.put("triggerEventId", e.id);
            play.audio.put("triggerType", e.type.name());
            e.audio.put("narrationStartMs", start);
            voiceFree = start + duration + NARRATION_GAP_MS;
            end = Math.max(end, start + duration);
        }
        if (end + NARRATION_TAIL_MS > timeline.durationMs) {
            timeline.durationMs = (int) (end + NARRATION_TAIL_MS);
            completed.timestampMs = timeline.durationMs;
        }
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("source", NarrationLibrary.SOURCE_LOCAL);
        info.put("clips", cued.size());
        info.put("delayed", delayed);
        info.put("missing", missing == null ? List.of() : new ArrayList<>(missing));
        info.put("rejected", rejected == null ? List.of() : new ArrayList<>(rejected));
        info.put("cues", cued.stream().map(e -> e.type.name() + ":" + e.audio.get("narrationClip")).toList());
        timeline.metadata.put("narration", info);
    }

    /** Overlays that must not appear before their spoken line (when narration is delayed). */
    private static boolean syncVisualToNarration(TimelineEvent e) {
        if (e.type == EventType.QUESTION_DISPLAYED || e.type == EventType.QUIZ_MESSAGE_DISPLAYED) return true;
        if (e.type == EventType.COUNTDOWN_STARTED) return true;
        return e.visual != null && Boolean.TRUE.equals(e.visual.get("midPaintLike"));
    }

    /**
     * Slide countdown/finale events at/after {@code fromMs} forward so a late clue can finish
     * before countdown. The paint tail stays continuous and is stretched onto the delayed
     * countdown window so the last cell still lands with the countdown, instead of freezing
     * the board or finishing the picture before 3-2-1 ends.
     */
    private static void shiftEventsFrom(Timeline timeline, long fromMs, long shiftMs) {
        if (shiftMs <= 0) return;
        long paintTailEnd = -1;
        for (TimelineEvent e : timeline.events) {
            if (isPaintClockEvent(e) && e.timestampMs >= fromMs) {
                paintTailEnd = Math.max(paintTailEnd, e.timestampMs);
            }
        }
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs >= fromMs && !isPaintClockEvent(e)) {
                e.timestampMs += shiftMs;
            }
        }
        if (paintTailEnd >= fromMs) {
            long span = Math.max(1, paintTailEnd - fromMs);
            long stretched = span + shiftMs;
            for (TimelineEvent e : timeline.events) {
                if (isPaintClockEvent(e) && e.timestampMs >= fromMs) {
                    long rel = e.timestampMs - fromMs;
                    e.timestampMs = fromMs + Math.round(rel * (stretched / (double) span));
                }
            }
        }
        timeline.durationMs = (int) (timeline.durationMs + shiftMs);
    }

    private String engagementMessage(Project project, String language) {
        return engagementRules.resolveEngagementMessage(project, language);
    }

    private static MidrollCues midroll(Timeline timeline) {
        Object value = timeline.metadata.get("midrollCues");
        return value instanceof MidrollCues cues ? cues : null;
    }

    /** Places subscribe/like beats after selected clues without stopping the paint clock. */
    private final class MidrollCues {
        final Project project;
        final String language;
        final String subscribeText;
        long busyUntil;
        boolean even;
        long[] clueAt = new long[0];
        long[] subscribeAt = new long[0];
        long[] likeAt = new long[0];
        List<QuizClue> plannedClues = List.of();
        int nextClue;

        MidrollCues(Project project, String language, String subscribeText) {
            this.project = project;
            this.language = language;
            this.subscribeText = subscribeText;
        }

        /**
         * Spread clues and the subscribe/like beats across the paint window so the opening
         * is not empty and the last clue is not crushed against the countdown.
         */
        void planEvenly(Challenge challenge, LocalizedChallengeContent lc, List<QuizClue> clues,
                        long firstBeatAt, long countdownAt, Voice voice) {
            int n = clues.size();
            plannedClues = clues;
            clueAt = new long[n];
            subscribeAt = new long[n];
            likeAt = new long[n];
            java.util.Arrays.fill(subscribeAt, -1);
            java.util.Arrays.fill(likeAt, -1);
            if (n == 0) return;

            List<Long> durations = new ArrayList<>();
            List<int[]> owners = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                QuizClue clue = clues.get(i);
                String text = clueText(lc, clue, language, project.sceneTheme);
                String spoken = (lc != null && lc.narrationClues != null && i < lc.narrationClues.size()
                        && lc.narrationClues.get(i) != null && !lc.narrationClues.get(i).isBlank())
                        ? lc.narrationClues.get(i) : text;
                String cue = clueCue(challenge, clue, language, text);
                NarrationLibrary.ClipInfo clip = voice.clip(cue, spoken);
                if (clip == null && !spoken.equals(text)) clip = voice.clip(cue, text);
                long window = clip != null
                        ? narrationLeadMs(EventType.QUIZ_MESSAGE_DISPLAYED) + clip.durationMs() + NARRATION_TAIL_MS
                        : voice.windowMs(cue, EventType.QUIZ_MESSAGE_DISPLAYED, text);
                durations.add((long) evenClueHoldMs(text, window));
                owners.add(new int[]{i, 0});
                if (project.engagement.subscribeAfterClue == i + 1 && subscribeText != null) {
                    durations.add((long) Math.max(3_200, voice.windowMs(
                            NarrationCatalog.SUBSCRIBE, EventType.ENGAGEMENT_DISPLAYED, subscribeText)));
                    owners.add(new int[]{i, 1});
                }
                if (project.engagement.likeAfterClue == i + 1 && project.engagement.thumbsUp) {
                    String likeText = NarrationCatalog.commonPhrase(language, NarrationCatalog.LIKE_IF_RIGHT);
                    if (likeText == null || likeText.isBlank()) {
                        likeText = localization.msg(language, "engage.likeIfGuess", project.sceneTheme);
                    }
                    durations.add((long) Math.max(2_200, voice.windowMs(
                            NarrationCatalog.LIKE_IF_RIGHT, EventType.ENGAGEMENT_DISPLAYED, likeText)));
                    owners.add(new int[]{i, 2});
                }
            }

            long[] starts = evenBeatStarts(firstBeatAt, countdownAt, durations);
            for (int b = 0; b < starts.length; b++) {
                int clueIndex = owners.get(b)[0];
                int kind = owners.get(b)[1];
                if (kind == 0) clueAt[clueIndex] = starts[b];
                else if (kind == 1) subscribeAt[clueIndex] = starts[b];
                else likeAt[clueIndex] = starts[b];
            }
            even = true;
        }

        long scheduledClueAt(int clueIndex, long paintNow) {
            if (!even || clueIndex < 0 || clueIndex >= clueAt.length) return paintNow;
            return Math.max(paintNow, clueAt[clueIndex]);
        }

        void releaseDue(Timeline timeline, Challenge challenge, String language, long t,
                        List<QuizClue> remaining, LocalizedChallengeContent lc, int messagePause,
                        Voice voice, boolean flush) {
            if (!even) return;
            while (nextClue < clueAt.length && nextClue < plannedClues.size()
                    && (flush || t >= clueAt[nextClue])) {
                QuizClue clue = plannedClues.get(nextClue);
                remaining.remove(clue);
                showClue(timeline, challenge, language, Math.max(t, clueAt[nextClue]), clue, lc, messagePause, voice);
                nextClue++;
            }
        }

        void afterClue(Timeline timeline, Challenge challenge, String language, int clueNumber, long at, Voice voice) {
            int idx = clueNumber - 1;
            if (project.engagement.subscribeAfterClue == clueNumber && subscribeText != null) {
                long start = even && idx >= 0 && idx < subscribeAt.length && subscribeAt[idx] >= 0
                        ? Math.max(at, subscribeAt[idx]) : at;
                busyUntil = addSubscribe(timeline, challenge, language, start, voice);
            }
            if (project.engagement.likeAfterClue == clueNumber && project.engagement.thumbsUp) {
                long start = Math.max(at, busyUntil);
                if (even && idx >= 0 && idx < likeAt.length && likeAt[idx] >= 0) {
                    start = Math.max(start, likeAt[idx]);
                }
                busyUntil = addLike(timeline, challenge, language, start, voice);
            }
        }

        private long addSubscribe(Timeline timeline, Challenge challenge, String language, long at, Voice voice) {
            int ms = (int) Math.max(3_200, voice.windowMs(NarrationCatalog.SUBSCRIBE, EventType.ENGAGEMENT_DISPLAYED, subscribeText));
            TimelineEvent eng = add(timeline, EventType.ENGAGEMENT_DISPLAYED, challenge.id, at, ms, language, subscribeText);
            eng.layer = 5;
            eng.visual.put("subscribeAnimation", true);
            eng.visual.put("midPaintSubscribe", true);
            eng.visual.put("overBoard", false);
            eng.visual.put("easeInMs", 220);
            eng.visual.put("easeOutMs", 200);
            voice.attach(eng, NarrationCatalog.SUBSCRIBE, subscribeText);
            return at + ms;
        }

        private long addLike(Timeline timeline, Challenge challenge, String language, long at, Voice voice) {
            String likeText = NarrationCatalog.commonPhrase(language, NarrationCatalog.LIKE_IF_RIGHT);
            if (likeText == null || likeText.isBlank()) {
                likeText = localization.msg(language, "engage.likeIfGuess", project.sceneTheme);
            }
            int ms = (int) Math.max(2_200, voice.windowMs(NarrationCatalog.LIKE_IF_RIGHT, EventType.ENGAGEMENT_DISPLAYED, likeText));
            TimelineEvent like = add(timeline, EventType.ENGAGEMENT_DISPLAYED, challenge.id, at, ms, language, likeText);
            like.layer = 5;
            like.visual.put("midPaintLike", true);
            like.visual.put("likeAnimation", true);
            like.visual.put("thumbsUp", true);
            like.visual.put("overBoard", false);
            like.visual.put("easeInMs", 180);
            like.visual.put("easeOutMs", 160);
            voice.attach(like, NarrationCatalog.LIKE_IF_RIGHT, likeText);
            return at + ms;
        }
    }

    /** Drop the post-confetti hold so a short test cut ends when celebration finishes. */
    private static void endAtCelebration(Timeline timeline, TimelineEvent completed) {
        TimelineEvent celebration = null;
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.CELEBRATION_STARTED) celebration = e;
        }
        if (celebration == null) return;
        int end = (int) (celebration.timestampMs + Math.max(0, celebration.durationMs));
        timeline.durationMs = end;
        if (completed != null) completed.timestampMs = end;
        for (TimelineEvent e : timeline.events) {
            if (e.timestampMs >= end) continue;
            if (e.durationMs > 0 && e.timestampMs + e.durationMs > end) {
                e.durationMs = (int) Math.max(0, end - e.timestampMs);
            }
        }
        timeline.events.removeIf(e -> e != completed && e.timestampMs >= end);
    }

    private static boolean isPaintClockEvent(TimelineEvent e) {
        return e.type == EventType.CELL_PAINTED
                || e.type == EventType.COLOR_GROUP_STARTED
                || e.type == EventType.COLOR_GROUP_COMPLETED;
    }

    /**
     * A late clue can push the countdown later after painting has already finished.
     * Stretch the paint tail so the last cell still lands with the end of 3-2-1.
     */
    private static void alignOverlappingPaintWithCountdown(Timeline timeline) {
        List<TimelineEvent> countdowns = timeline.events.stream()
                .filter(e -> e.type == EventType.COUNTDOWN_STARTED)
                .toList();
        for (TimelineEvent countdown : countdowns) {
            if (countdown.visual != null && Boolean.TRUE.equals(countdown.visual.get("countdownAfterPaint"))) {
                continue;
            }
            long countdownEnd = countdown.timestampMs + Math.max(0, countdown.durationMs);
            long lastPaint = timeline.events.stream()
                    .filter(e -> e.type == EventType.CELL_PAINTED)
                    .filter(e -> countdown.challengeId == null || countdown.challengeId.equals(e.challengeId))
                    .mapToLong(e -> e.timestampMs)
                    .max()
                    .orElse(-1);
            if (lastPaint < 0) continue;
            List<Long> paintTimes = timeline.events.stream()
                    .filter(e -> e.type == EventType.CELL_PAINTED)
                    .filter(e -> countdown.challengeId == null || countdown.challengeId.equals(e.challengeId))
                    .map(e -> e.timestampMs)
                    .sorted()
                    .toList();
            long maxGap = 1;
            for (int i = 1; i < paintTimes.size(); i++) {
                maxGap = Math.max(maxGap, paintTimes.get(i) - paintTimes.get(i - 1));
            }
            // Last cell starts one gap before painting ends; only stretch a real early finish.
            if (countdownEnd - lastPaint <= maxGap + 80) continue;

            long firstPaint = paintTimes.getFirst();
            long windowStart = Math.max(firstPaint, countdownEnd - Math.max(countdown.durationMs, maxGap));
            windowStart = Math.min(windowStart, lastPaint - 1);
            // Widen the tail if stretching it would leave more than 500 ms between cells.
            while (windowStart > firstPaint) {
                long span = Math.max(1, lastPaint - windowStart);
                long stretched = Math.max(span, countdownEnd - windowStart);
                if (maxGap * stretched <= 500L * span) break;
                windowStart = Math.max(firstPaint, windowStart - Math.max(maxGap, 200));
            }
            long span = Math.max(1, lastPaint - windowStart);
            long stretched = Math.max(span, countdownEnd - windowStart);
            for (TimelineEvent e : timeline.events) {
                if (!isPaintClockEvent(e)) continue;
                if (countdown.challengeId != null && e.challengeId != null && !countdown.challengeId.equals(e.challengeId)) {
                    continue;
                }
                if (e.timestampMs < windowStart || e.timestampMs > lastPaint) continue;
                long rel = e.timestampMs - windowStart;
                e.timestampMs = windowStart + Math.round(rel * (stretched / (double) span));
            }
        }
    }

    /** Local-library narration for one challenge's audio settings; inert when narration is off. */
    private final class Voice {
        private final Timeline timeline;
        private final AudioSettings audio;
        private final String language;

        Voice(Timeline timeline, AudioSettings audio, String language) {
            this.timeline = timeline;
            this.audio = audio;
            this.language = language;
        }

        /** Clip for {@code cue}, verified against displayed text (or audio-tag-stripped spoken text). */
        NarrationLibrary.ClipInfo clip(String cue, String displayed) {
            if (cue == null || narration == null || !NarrationLibrary.usesLocal(audio)) return null;
            var clip = narration.resolve(audio, language, cue);
            if (clip.isEmpty()) {
                String path = NarrationCatalog.clipPath(cue, audio.narrationProjectKey);
                note("narrationMissing", language + "/" + (path == null ? cue : path));
                return null;
            }
            var problem = narration.mismatch(narration.root(audio), language, clip.get().clip(), displayed);
            if (problem.isPresent()) {
                note("narrationRejected", problem.get());
                return null;
            }
            return clip.get();
        }

        /** Resolve reveal clip: prefer full-sentence {@code reveal.wav}, fall back to {@code answer.wav}. */
        NarrationLibrary.ClipInfo revealClip(LocalizedChallengeContent lc) {
            if (narration == null || !NarrationLibrary.usesLocal(audio) || lc == null) return null;
            if (lc.narrationReveal != null && !lc.narrationReveal.isBlank()) {
                var reveal = narration.resolve(audio, language, NarrationCatalog.REVEAL);
                if (reveal.isPresent()) {
                    var problem = narration.mismatch(narration.root(audio), language, reveal.get().clip(), lc.narrationReveal);
                    if (problem.isEmpty()) return reveal.get();
                    note("narrationRejected", problem.get());
                }
            }
            return clip(NarrationCatalog.ANSWER, lc.answer);
        }

        /** Deterministically pick an approved congratulatory variation clip when available. */
        NarrationLibrary.ClipInfo congratsClip(String congratsText, long seed) {
            if (narration == null || !NarrationLibrary.usesLocal(audio)) return null;
            boolean preferPool = audio != null && "elevenlabs".equalsIgnoreCase(audio.narrationSource);
            if (!preferPool) {
                var exact = narration.resolve(audio, language, NarrationCatalog.CONGRATULATIONS);
                if (exact.isPresent()
                        && narration.mismatch(narration.root(audio), language, exact.get().clip(), congratsText).isEmpty()) {
                    return exact.get();
                }
            }
            var pooled = narration.resolveFromPool(audio, language, NarrationCatalog.CONGRATULATION_VARIATION_CUES, seed);
            if (pooled.isPresent()) {
                var map = narration.phraseMap(narration.root(audio), language);
                if (map.isPresent() && map.get().textOf(pooled.get().clip()).isPresent()) {
                    return pooled.get();
                }
            }
            return clip(NarrationCatalog.CONGRATULATIONS, congratsText);
        }

        /** Resolve individual countdown digit clips [3, 2, 1] when all three exist and are verified. */
        List<NarrationLibrary.ClipInfo> countdownDigitClips() {
            if (narration == null || !NarrationLibrary.usesLocal(audio)) return List.of();
            List<NarrationLibrary.ClipInfo> out = new ArrayList<>(3);
            for (int d = 3; d >= 1; d--) {
                String cue = NarrationCatalog.countdownDigitCue(d);
                String phrase = NarrationCatalog.commonPhrase(language, cue);
                var c = narration.resolve(audio, language, cue);
                if (c.isEmpty()) return List.of();
                if (narration.mismatch(narration.root(audio), language, c.get().clip(), phrase).isPresent()) {
                    return List.of();
                }
                out.add(c.get());
            }
            return out;
        }

        /** Resolve common cue silently (does not record as missing when optional). */
        NarrationLibrary.ClipInfo optionalCommonClip(String cue, String text) {
            if (cue == null || narration == null || !NarrationLibrary.usesLocal(audio)) return null;
            var c = narration.resolve(audio, language, cue);
            if (c.isEmpty()) return null;
            if (narration.mismatch(narration.root(audio), language, c.get().clip(), text).isPresent()) return null;
            return c.get();
        }

        void attachClip(TimelineEvent event, String cue, NarrationLibrary.ClipInfo clip) {
            if (clip == null) return;
            event.audio.put("narrationCue", cue);
            event.audio.put("narrationClip", clip.clip());
            event.audio.put("narrationDurationMs", clip.durationMs());
            event.audio.put("narrationGain", clip.gain());
        }

        private void note(String key, String value) {
            @SuppressWarnings("unchecked")
            Set<String> set = (Set<String>) timeline.metadata.computeIfAbsent(key, k -> new LinkedHashSet<String>());
            set.add(value);
        }

        /** Resolve a clip against displayed text, then against the common catalog phrase. */
        NarrationLibrary.ClipInfo resolveClip(String cue, String displayed) {
            var clip = clip(cue, displayed);
            if (clip != null) return clip;
            if (cue == null) return null;
            String catalog = NarrationCatalog.commonPhrase(language, cue);
            if (catalog != null && !catalog.equals(displayed)) {
                return clip(cue, catalog);
            }
            return null;
        }

        /** Time an overlay must stay up so its clip plays fully (0 when there is no clip). */
        long windowMs(String cue, EventType type, String displayed) {
            var clip = resolveClip(cue, displayed);
            return clip == null ? 0 : narrationLeadMs(type) + clip.durationMs() + NARRATION_TAIL_MS;
        }

        void attach(TimelineEvent event, String cue) {
            attach(event, cue, event.text);
        }

        void attach(TimelineEvent event, String cue, String displayed) {
            var clip = resolveClip(cue, displayed);
            if (clip == null) return;
            event.audio.put("narrationCue", cue);
            event.audio.put("narrationClip", clip.clip());
            event.audio.put("narrationDurationMs", clip.durationMs());
            event.audio.put("narrationGain", clip.gain());
        }
    }

    private boolean hasPaintableArt(Challenge challenge) {
        return challenge != null
                && challenge.palette != null
                && challenge.palette.colors != null
                && !challenge.palette.colors.isEmpty()
                && challenge.grid != null
                && challenge.grid.cells != null
                && !challenge.grid.cells.isEmpty();
    }

    private long appendChallenge(Timeline timeline, Project project, Challenge challenge, String language, long t, int budgetMs) {
        return appendChallenge(timeline, project, challenge, language, t, budgetMs, budgetMs <= 22_000);
    }

    private long appendChallenge(Timeline timeline, Project project, Challenge challenge, String language, long t,
                                 int budgetMs, boolean shortForm) {
        String sceneTheme = project.sceneTheme;
        LocalizedChallengeContent lc = challenge.localized.getOrDefault(language,
                defaultChallengeContent(challenge, language, sceneTheme));
        Voice voice = new Voice(timeline, challenge.audio, language);
        FinalRevealSettings fr = challenge.finalReveal;
        boolean finale = fr != null;
        // P0-A: opening question overlays while painting; mid-paint like CTA follows the difficulty badge.
        // Keep the question on screen long enough to overlap the paint lead-in even without narration.
        int questionFloor = shortForm || finale
                ? Math.max(2_200, OPENING_PAINT_LEAD_MS + 1_600)
                : 2_400;
        int questionMs = (int) Math.max(questionFloor,
                voice.windowMs(NarrationCatalog.QUESTION, EventType.QUESTION_DISPLAYED, lc.question));
        String countdownText = lc.countdownMessage != null ? lc.countdownMessage
                : localization.msg(language, finale ? "quiz.countdown" : "quiz.lastChance", sceneTheme);
        int countdownMs = challenge.quiz.enabled
                ? (shortForm && !finale ? Math.max(1_000, Math.min(1_600, challenge.quiz.countdownSeconds * 1000))
                : Math.max(finale ? 1_000 : 1_500, challenge.quiz.countdownSeconds * 1000))
                : 0;
        if (challenge.quiz.enabled) {
            countdownMs = (int) Math.max(countdownMs,
                    voice.windowMs(NarrationCatalog.COUNTDOWN, EventType.COUNTDOWN_STARTED, countdownText));
        }
        int revealMs = shortForm ? 2_000 : 3_200;
        List<Integer> clueMarks = clueMilestones(challenge);
        List<QuizClue> clues = clueMarks.isEmpty() ? challenge.quiz.clues : percentClues(challenge, clueMarks);
        // Percent clues replace the 25/50/75 guess checkpoints (no duplicate prompts).
        List<Integer> milestones = clueMarks.isEmpty() ? milestonePercents(challenge) : List.of();
        // Shorts: two punchy clues (25/75) leave room for painting + finale inside ~25s.
        if (shortForm && milestones.size() > 2) {
            milestones = List.of(25, 75);
        }
        int guessPauseMs = guessPauseMs(challenge, shortForm);
        boolean nonBlockingCheckpoints = challenge.quiz.paintDuringMessage || finale;
        // Guess checkpoints that overlay painting do not consume wall-clock from the paint budget.
        int cluePause = challenge.quiz.enabled && !nonBlockingCheckpoints
                ? milestones.size() * (shortForm ? guessPauseMs + 400 : guessPauseMs)
                : 0;
        boolean waves = paintingOrder.usesWaves(challenge);
        List<PaletteColor> colorOrder = paintingOrder.orderedColors(challenge);
        int colorGapBudget = waves ? 0
                : Math.max(0, colorOrder.size() - 1) * Math.min(
                        Math.min(challenge.animation.delayBetweenColorGroupsMs, shortForm ? 80 : 180),
                        MAX_COLOR_GROUP_IDLE_MS);

        boolean paintDuringClue = challenge.quiz.paintDuringMessage || !clueMarks.isEmpty();
        int messagePause = paintDuringClue ? 0
                : Math.max(shortForm ? 700 : 900, Math.min(challenge.quiz.pauseDurationMs, shortForm ? 1_200 : 2_000));
        // Clue messages hold until their narration has finished; that time comes out of the paint budget.
        long clueNarrationExtra = 0;
        if (challenge.quiz.enabled && !paintDuringClue) {
            for (QuizClue clue : clues) {
                String text = clueText(lc, clue, language, sceneTheme);
                clueNarrationExtra += Math.max(0, voice.windowMs(clueCue(challenge, clue, language, text),
                        EventType.QUIZ_MESSAGE_DISPLAYED, text) - messagePause);
            }
        }

        String diffCue = null;
        String diffText = null;
        int diffMs = 0;
        if (challenge.showDifficultyBadge && challenge.difficulty != null) {
            diffCue = NarrationCatalog.difficultyCue(challenge.difficulty.name());
            diffText = localization.msg(language, "difficulty." + challenge.difficulty.name().toLowerCase());
            diffMs = (int) Math.max(700, voice.windowMs(diffCue, EventType.SOUND_PLAYED, diffText));
        }

        Finale plan = finale ? planFinale(challenge, lc, language, voice, sceneTheme) : null;
        // Opening lead-in is not a paint blocker in the budget sense — cells start after OPENING_PAINT_LEAD_MS.
        int openingLead = Math.min(OPENING_PAINT_LEAD_MS, Math.max(0, budgetMs / 20));
        // Countdown overlaps the last painted cells unless the finale asks to finish painting first.
        // Opening question/difficulty overlay painting (P0-A), so they are not reserved ahead of the paint budget.
        boolean countdownAfterPaint = finale && fr != null && fr.countdownAfterPaint;
        int countdownReserve = countdownAfterPaint ? countdownMs + 80 : 0;
        int fixed = finale
                ? openingLead + countdownReserve + plan.totalAfterCountdown() + Finale.UI_HIDE_MS + colorGapBudget + cluePause
                : openingLead + revealMs + cluePause + colorGapBudget + (int) clueNarrationExtra;
        int paintBudget = Math.max(Math.max(1_500, countdownMs), budgetMs - fixed);

        long challengeStart = t;
        add(timeline, EventType.CHALLENGE_STARTED, challenge.id, challengeStart, 0, language, challenge.name);
        // Opening question is narration-only — header already says "Guess the animal!"; painting starts after settle.
        TimelineEvent question = add(timeline, EventType.QUESTION_DISPLAYED, challenge.id, challengeStart, questionMs, language, lc.question);
        question.layer = 4;
        voice.attach(question, NarrationCatalog.QUESTION);
        question.visual.put("easeInMs", shortForm || finale ? 120 : 220);
        question.visual.put("easeOutMs", shortForm || finale ? 140 : 280);
        question.visual.put("suppressBubble", true);
        question.visual.put("overBoard", false);
        question.visual.put("hero", false);
        question.visual.put("paintDuringMessage", true);

        long paintStart = challengeStart + openingLead;
        // Difficulty while painting continues (~1s); badge stays fixed in the header (no fly-up).
        // Optional — mid-paint like CTA must still fire when the difficulty sentence/badge is off.
        long likeAnchorAt = Math.max(paintStart + 80, challengeStart + DIFFICULTY_ANNOUNCE_AT_MS);
        if (diffMs > 0 && diffCue != null) {
            TimelineEvent diff = add(timeline, EventType.SOUND_PLAYED, challenge.id, likeAnchorAt, diffMs, language, diffText);
            diff.layer = 6;
            diff.visual.put("highlightDifficultyBadge", true);
            voice.attach(diff, diffCue, diffText);
            likeAnchorAt = likeAnchorAt + Math.max(320, Math.min(diffMs, 700));
        }

        // Mid-paint: "Like this video if you got it right!" + LIKE button (paint continues).
        boolean deferLike = project.engagement != null && project.engagement.likeAfterClue > 0;
        if (project.engagement != null && project.engagement.enabled && project.engagement.thumbsUp && !deferLike) {
            String likeText = NarrationCatalog.commonPhrase(language, NarrationCatalog.LIKE_IF_RIGHT);
            if (likeText == null || likeText.isBlank()) {
                likeText = localization.msg(language, "engage.likeIfGuess", sceneTheme);
            }
            int likeMs = (int) Math.max(shortForm || finale ? 2_200 : 2_600,
                    voice.windowMs(NarrationCatalog.LIKE_IF_RIGHT, EventType.ENGAGEMENT_DISPLAYED, likeText));
            TimelineEvent like = add(timeline, EventType.ENGAGEMENT_DISPLAYED, challenge.id, likeAnchorAt, likeMs, language, likeText);
            like.layer = 5;
            like.visual.put("midPaintLike", true);
            like.visual.put("likeAnimation", true);
            like.visual.put("thumbsUp", true);
            like.visual.put("overBoard", false);
            like.visual.put("easeInMs", shortForm || finale ? 180 : 220);
            like.visual.put("easeOutMs", shortForm || finale ? 160 : 200);
            voice.attach(like, NarrationCatalog.LIKE_IF_RIGHT, likeText);
        }

        List<PixelCell> ordered = paintingOrder.orderCells(challenge);
        int paintable = (int) ordered.stream().filter(c -> c.paintable).count();
        t = paintStart;

        long cellGap;
        // Fractional per-cell spacing: with thousands of cells a whole-millisecond gap would waste up to a third
        // of the budget (and make different durations paint at the same speed).
        double exactGap;
        if (challenge.animation.adaptSpeedToDuration && paintable > 0) {
            exactGap = Math.max(1.0, paintBudget / (double) paintable);
            // P0-A: never leave the board idle >500ms during active painting (finish early; CTA fills leftover).
            exactGap = Math.min(exactGap, 500.0);
            cellGap = Math.max(1, Math.round(exactGap));
        } else {
            double cps = Math.max(1.0, challenge.animation.cellsPerSecond);
            cellGap = Math.max(1, (long) (1000.0 / cps));
            if (challenge.animation.delayBetweenCellsMs > 0) {
                cellGap = Math.max(cellGap, challenge.animation.delayBetweenCellsMs);
            }
            exactGap = Math.min(cellGap, 500.0);
            cellGap = Math.max(1, Math.round(exactGap));
        }
        double gapCarry = 0;

        // P0-A: keep color-group pauses short so active painting stays continuous (<500 ms idle).
        int colorGroupDelay = waves ? 0
                : (challenge.animation.adaptSpeedToDuration
                ? Math.min(challenge.animation.delayBetweenColorGroupsMs, shortForm ? 60 : 120)
                : Math.min(challenge.animation.delayBetweenColorGroupsMs, MAX_COLOR_GROUP_IDLE_MS));
        colorGroupDelay = Math.min(colorGroupDelay, MAX_COLOR_GROUP_IDLE_MS);

        int painted = 0;
        String currentColor = null;
        int colorsCompleted = 0;
        int nextMilestoneIdx = 0;
        // Exact cell targets so 25/50/75 never get skipped when percent jumps (e.g. 74 → 92).
        List<int[]> milestoneMarks = milestoneMarks(milestones, paintable);
        List<QuizClue> remainingClues = new ArrayList<>(clues);
        MidrollCues midroll = null;
        if (project.engagement != null
                && (project.engagement.subscribeAfterClue > 0 || project.engagement.likeAfterClue > 0)) {
            midroll = new MidrollCues(project, language, engagementMessage(project, language));
        }
        timeline.metadata.put("midrollCues", midroll);
        if (midroll != null && !clues.isEmpty()) {
            long questionSpokenEnd = challengeStart + Math.max(questionMs, 0);
            var questionClip = voice.clip(NarrationCatalog.QUESTION, lc.question);
            if (questionClip != null) {
                questionSpokenEnd = challengeStart + questionClip.durationMs() + NARRATION_GAP_MS;
            }
            long firstBeatAt = Math.max(paintStart + 280, questionSpokenEnd + 180);
            long estimatedPaintMs = Math.round(exactGap * Math.max(1, paintable))
                    + (long) Math.max(0, colorOrder.size() - 1) * colorGroupDelay;
            long estimatedPaintEnd = paintStart + Math.max(countdownMs, estimatedPaintMs);
            long estimatedCountdownAt = Math.max(firstBeatAt + 1_000, estimatedPaintEnd - Math.max(countdownMs, 1));
            midroll.planEvenly(challenge, lc, clues, firstBeatAt, estimatedCountdownAt, voice);
        }
        // Wave order revisits colors, so a color is complete when its last cell lands.
        Map<String, Integer> cellsLeft = new LinkedHashMap<>();
        if (waves) {
            for (PixelCell c : ordered) if (c.paintable) cellsLeft.merge(c.colorId, 1, Integer::sum);
        }

        for (PixelCell cell : ordered) {
            if (!cell.paintable) continue;
            if (currentColor == null || !currentColor.equals(cell.colorId)) {
                if (currentColor != null && !waves) {
                    TimelineEvent done = add(timeline, EventType.COLOR_GROUP_COMPLETED, challenge.id, t, 0, language, null);
                    done.colorId = currentColor;
                    colorsCompleted++;
                    t += colorGroupDelay;
                    t = maybeShowClues(timeline, challenge, language, t, colorsCompleted, remainingClues, lc, messagePause, voice);
                }
                currentColor = cell.colorId;
                TimelineEvent start = add(timeline, EventType.COLOR_GROUP_STARTED, challenge.id, t, 0, language, null);
                start.colorId = currentColor;
                start.colorNumber = cell.colorNumber;
                start.hexColor = cell.finalColor;
            }

            int cellAnimMs = shortForm
                    ? Math.min(challenge.animation.cellDurationMs, (int) Math.max(100, Math.min(160, cellGap)))
                    : Math.min(challenge.animation.cellDurationMs, (int) Math.max(40, cellGap));
            TimelineEvent paint = add(timeline, EventType.CELL_PAINTED, challenge.id, t, cellAnimMs, language, null);
            paint.row = cell.row;
            paint.col = cell.col;
            paint.colorId = cell.colorId;
            paint.colorNumber = cell.colorNumber;
            paint.hexColor = cell.finalColor;
            paint.soundId = challenge.audio.muted ? null : challenge.audio.soundType.name();
            paint.animation.put("style", challenge.animation.style.name());
            paint.audio.put("volume", finale ? challenge.audio.volume : Math.min(0.45, challenge.audio.volume));
            double paintProgress = paintable <= 1 ? 0.0 : painted / (double) (paintable - 1);
            double pitchSpan = Math.max(0, challenge.audio.pitchVariation);
            paint.audio.put("pitch", challenge.audio.pitch + paintProgress * pitchSpan);
            paint.audio.put("pitchVariation", challenge.audio.paintingPitchRandomVariation);
            // Prefer the painting-specific random volume; do not fall back to the generic
            // volumeVariation default (0.10) when the painting value is intentionally 0.
            paint.audio.put("volumeVariation", challenge.audio.paintingVolumeRandomVariation);
            paint.audio.put("seed", challenge.animation.randomSeed + painted);

            painted++;
            gapCarry += exactGap;
            long step = (long) gapCarry;
            gapCarry -= step;
            t += step;

            if (waves && cellsLeft.merge(cell.colorId, -1, Integer::sum) == 0) {
                TimelineEvent done = add(timeline, EventType.COLOR_GROUP_COMPLETED, challenge.id, t, 0, language, null);
                done.colorId = cell.colorId;
                done.colorNumber = cell.colorNumber;
                done.hexColor = cell.finalColor;
                // No per-color completion SFX — it collided with paint hits.
                colorsCompleted++;
                t = maybeShowClues(timeline, challenge, language, t, colorsCompleted, remainingClues, lc, messagePause, voice);
            }

            while (nextMilestoneIdx < milestoneMarks.size() && painted >= milestoneMarks.get(nextMilestoneIdx)[1]) {
                int milestone = milestoneMarks.get(nextMilestoneIdx)[0];
                nextMilestoneIdx++;
                t = insertGuessCheckpoint(timeline, challenge, language, t, milestone, guessPauseMs, lc, shortForm, voice,
                        nonBlockingCheckpoints);
            }
            int percent = paintable == 0 ? 100 : (painted * 100 / paintable);
            if (midroll != null && midroll.even) {
                midroll.releaseDue(timeline, challenge, language, t, remainingClues, lc, messagePause, voice, false);
            } else {
                t = maybeShowPercentClues(timeline, challenge, language, t, percent, remainingClues, lc, messagePause, voice);
            }
        }
        if (midroll != null && midroll.even) {
            midroll.releaseDue(timeline, challenge, language, t, remainingClues, lc, messagePause, voice, true);
        }
        if (currentColor != null && !waves) {
            TimelineEvent done = add(timeline, EventType.COLOR_GROUP_COMPLETED, challenge.id, t, 0, language, null);
            done.colorId = currentColor;
            colorsCompleted++;
        }

        // Countdown & configurable pre-reveal sequence (Requirement 6: a -> e).
        long paintEnd = t;
        int pauseMs = fr != null ? Math.max(120, fr.naturalPauseMs) : 220;
        List<NarrationLibrary.ClipInfo> digitClips = fr != null && fr.separateCountdownClips
                ? voice.countdownDigitClips() : List.of();
        boolean useSeparateDigits = digitClips.size() == 3;
        long[] digitStarts = new long[3];
        long[] digitDurs = new long[3];
        if (useSeparateDigits) {
            long cursor = 0;
            for (int i = 0; i < 3; i++) {
                long d = Math.max(700L, digitClips.get(i).durationMs() + pauseMs);
                digitStarts[i] = cursor;
                digitDurs[i] = d;
                cursor += d;
            }
            countdownMs = (int) Math.max(countdownMs, cursor);
        }

        // Optional pre-countdown sequence (a: final guess, b/c: optional like prompt + animated thumbs-up, d: let's reveal).
        boolean hasPreRevealSequence = finale && (fr.askFinalGuess || fr.likePromptEnabled || fr.letsRevealEnabled);
        boolean paintThenCountdown = hasPreRevealSequence || (finale && fr.countdownAfterPaint);
        long preRevealStart = paintEnd;
        if (paintThenCountdown) {
            trimClueOverlaps(timeline, challenge.id, paintEnd);
            long seqT = paintEnd + 80;
            if (fr.askFinalGuess) {
                String fgText = NarrationCatalog.commonPhrase(language, NarrationCatalog.FINAL_GUESS);
                var fgClip = voice.optionalCommonClip(NarrationCatalog.FINAL_GUESS, fgText);
                long fgDur = Math.max(1_600, fgClip == null ? 0 : fgClip.durationMs() + NARRATION_TAIL_MS);
                TimelineEvent fg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, seqT, fgDur, language, fgText);
                fg.layer = 4;
                fg.visual.put("clueArea", true);
                fg.visual.put("overBoard", false);
                fg.visual.put("finalGuessPrompt", true);
                fg.visual.put("easeInMs", 220);
                fg.visual.put("easeOutMs", 180);
                voice.attachClip(fg, NarrationCatalog.FINAL_GUESS, fgClip);
                seqT += fgDur + pauseMs;
            }
            if (fr.likePromptEnabled) {
                String lpText = NarrationCatalog.commonPhrase(language, NarrationCatalog.LIKE_IF_RIGHT);
                var lpClip = voice.optionalCommonClip(NarrationCatalog.LIKE_IF_RIGHT, lpText);
                long lpDur = Math.max(2_000, lpClip == null ? 0 : lpClip.durationMs() + NARRATION_TAIL_MS);
                TimelineEvent lp = add(timeline, EventType.ENGAGEMENT_DISPLAYED, challenge.id, seqT, lpDur, language, lpText);
                lp.layer = 5;
                lp.visual.put("likeAnimation", true);
                lp.visual.put("thumbsUp", true);
                lp.visual.put("easeInMs", 220);
                lp.visual.put("easeOutMs", 180);
                voice.attachClip(lp, NarrationCatalog.LIKE_IF_RIGHT, lpClip);
                seqT += lpDur + pauseMs;
            }
            if (fr.letsRevealEnabled) {
                String lrText = NarrationCatalog.commonPhrase(language, NarrationCatalog.LETS_REVEAL);
                var lrClip = voice.optionalCommonClip(NarrationCatalog.LETS_REVEAL, lrText);
                long lrDur = Math.max(1_200, lrClip == null ? 0 : lrClip.durationMs() + NARRATION_TAIL_MS);
                TimelineEvent lr = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, seqT, lrDur, language, lrText);
                lr.layer = 4;
                lr.visual.put("clueArea", true);
                lr.visual.put("overBoard", false);
                lr.visual.put("letsRevealPrompt", true);
                lr.visual.put("easeInMs", 180);
                lr.visual.put("easeOutMs", 160);
                voice.attachClip(lr, NarrationCatalog.LETS_REVEAL, lrClip);
                seqT += lrDur + pauseMs;
            }
            t = seqT;
            if (challenge.quiz.enabled && countdownMs > 0) {
                long cdStart = t;
                TimelineEvent countdown = add(timeline, EventType.COUNTDOWN_STARTED, challenge.id, cdStart, countdownMs, language, countdownText);
                countdown.layer = 4;
                countdown.visual.put("easeInMs", 180);
                countdown.visual.put("easeOutMs", 160);
                countdown.visual.put("overBoard", true);
                countdown.visual.put("digitCountdown", true);
                countdown.visual.put("finale", true);
                if (fr.countdownAfterPaint) countdown.visual.put("countdownAfterPaint", true);
                attachCountdownAudio(timeline, challenge, language, countdown, cdStart, countdownMs,
                        useSeparateDigits, digitClips, digitStarts, digitDurs, voice);
                t = cdStart + countdownMs;
                add(timeline, EventType.COUNTDOWN_COMPLETED, challenge.id, t, 0, language, null);
            }
        } else {
            // Classic / P0-A behavior: countdown overlaps end of painting and finishes with last cell.
            MidrollCues overlapMidroll = midroll(timeline);
            // Even midroll may place the last clue close to the estimated countdown.
            // Trim after narration has had a chance to slide 3-2-1 later.
            if (overlapMidroll == null || !overlapMidroll.even) {
                trimClueOverlaps(timeline, challenge.id, paintEnd - Math.max(countdownMs, 1));
            }
            if (challenge.quiz.enabled && countdownMs > 0) {
                long paintDuration = Math.max(1, paintEnd - paintStart);
                int cd = useSeparateDigits ? countdownMs : (int) Math.min(countdownMs, paintDuration);
                long cdStart = Math.max(paintStart, paintEnd - cd);
                long cdEnd = cdStart + cd;
                TimelineEvent countdown = add(timeline, EventType.COUNTDOWN_STARTED, challenge.id, cdStart, cd, language, countdownText);
                countdown.layer = 4;
                countdown.visual.put("easeInMs", shortForm || finale ? 180 : 320);
                countdown.visual.put("easeOutMs", shortForm || finale ? 160 : 280);
                countdown.visual.put("overBoard", true);
                countdown.visual.put("digitCountdown", true);
                if (finale) countdown.visual.put("finale", true);
                if (fr != null && fr.countdownAfterPaint) countdown.visual.put("countdownAfterPaint", true);
                attachCountdownAudio(timeline, challenge, language, countdown, cdStart, cd,
                        useSeparateDigits, digitClips, digitStarts, digitDurs, voice);
                t = Math.max(paintEnd, cdEnd);
                add(timeline, EventType.COUNTDOWN_COMPLETED, challenge.id, t, 0, language, null);
            }
        }

        if (finale) {
            t = appendFinale(timeline, challenge, lc, language, t, plan, voice);
            timeline.metadata.put("paintStartMs." + challenge.id, paintStart);
            timeline.metadata.put("cellsPainted." + challenge.id, painted);
            timeline.metadata.put("cellGapMs." + challenge.id, Math.round(exactGap * 100) / 100.0);
            return t;
        }

        // Soft beat after the last pixel (countdown already finished with it).
        t += shortForm ? 80 : 280;

        // Finale: dedicated reveal scene → answer banner → celebration (overlap, no stacked TTS).
        int revealFlashMs = shortForm ? 1_500 : 900;
        int answerMs = (int) Math.max(shortForm ? 2_000 : Math.max(3_600, revealMs + 800),
                voice.windowMs(NarrationCatalog.ANSWER, EventType.ANSWER_DISPLAYED, lc.answer));
        int celebrationMs = shortForm ? 1_500 : 3_000;
        TimelineEvent revealed = add(timeline, EventType.IMAGE_REVEALED, challenge.id, t, revealFlashMs, language, null);
        revealed.soundId = challenge.audio.muted ? null : SoundType.COLOR_COMPLETE.name();
        revealed.visual.put("revealScene", true);

        TimelineEvent answer = add(timeline, EventType.ANSWER_DISPLAYED, challenge.id, t, answerMs, language, lc.answer);
        answer.layer = 4;
        answer.visual.put("easeInMs", shortForm ? 280 : 500);
        answer.visual.put("easeOutMs", shortForm ? 240 : 480);
        answer.visual.put("revealScene", true);
        voice.attach(answer, NarrationCatalog.ANSWER);

        long celebAt = t + (shortForm ? 450 : 1_100);
        String congratsText = congratulationsText(lc, language, sceneTheme);
        var answerClip = voice.clip(NarrationCatalog.ANSWER, lc.answer);
        var congratsClip = voice.clip(NarrationCatalog.CONGRATULATIONS, congratsText);
        if (congratsClip != null) {
            // Congratulations follows the spoken answer; keep the celebration up until it has been said.
            long voiceFree = answerClip == null ? 0
                    : t + narrationLeadMs(EventType.ANSWER_DISPLAYED) + answerClip.durationMs() + NARRATION_GAP_MS;
            long congratsStart = Math.max(celebAt + narrationLeadMs(EventType.CELEBRATION_STARTED), voiceFree);
            celebrationMs = (int) Math.max(celebrationMs, congratsStart + congratsClip.durationMs() + NARRATION_TAIL_MS - celebAt);
        }
        TimelineEvent celeb = add(timeline, EventType.CELEBRATION_STARTED, challenge.id, celebAt, celebrationMs, language,
                null); // visual + SFX; local narration may add the congratulations clip
        voice.attach(celeb, NarrationCatalog.CONGRATULATIONS, congratsText);
        celeb.visual.put("effect", challenge.quiz.celebration.name());
        celeb.visual.put("bannerText", congratsText);
        celeb.visual.put("revealScene", true);
        celeb.soundId = SoundType.CELEBRATION.name();
        celeb.layer = 3;

        t = Math.max(t + answerMs, celebAt + celebrationMs) + (shortForm ? 80 : 420);
        add(timeline, EventType.CHALLENGE_COMPLETED, challenge.id, t, 0, language, null);
        timeline.metadata.put("paintStartMs." + challenge.id, paintStart);
        timeline.metadata.put("cellsPainted." + challenge.id, painted);
        timeline.metadata.put("cellGapMs." + challenge.id, cellGap);
        return t;
    }

    private List<Integer> milestonePercents(Challenge challenge) {
        if (!challenge.quiz.enabled) return List.of();
        List<Integer> configured = challenge.quiz.milestonePercents;
        if (configured == null || configured.isEmpty()) {
            return List.of(25, 50, 75);
        }
        // Keep kids pacing at quarters only — ignore 90+ (felt like a late ~92% stop).
        return configured.stream()
                .filter(p -> p != null && p > 0 && p <= 75)
                .distinct()
                .sorted()
                .toList();
    }

    /** Each entry is {percent, cellIndex} so pauses land on true 25/50/75 progress. */
    private List<int[]> milestoneMarks(List<Integer> percents, int paintable) {
        if (percents.isEmpty() || paintable <= 0) return List.of();
        List<int[]> marks = new ArrayList<>();
        int lastCell = -1;
        for (int percent : percents) {
            int cell = (int) Math.round(paintable * (percent / 100.0));
            cell = Math.max(1, Math.min(paintable - 1, cell)); // never on the very last cell
            if (cell == lastCell) {
                cell = Math.min(paintable - 1, lastCell + 1);
            }
            if (cell != lastCell) {
                marks.add(new int[]{percent, cell});
                lastCell = cell;
            }
        }
        return marks;
    }

    private int guessPauseMs(Challenge challenge, boolean shortForm) {
        int configured = challenge.quiz.pauseDurationMs <= 0 ? (shortForm ? 1_100 : 3_000) : challenge.quiz.pauseDurationMs;
        if (shortForm) {
            return Math.max(750, Math.min(1_100, configured));
        }
        return Math.max(2_600, Math.min(4_000, configured));
    }

    private long insertGuessCheckpoint(Timeline timeline, Challenge challenge, String language, long t,
                                       int percent, int pauseMs, LocalizedChallengeContent lc) {
        return insertGuessCheckpoint(timeline, challenge, language, t, percent, pauseMs, lc, false,
                new Voice(timeline, null, language), false);
    }

    private long insertGuessCheckpoint(Timeline timeline, Challenge challenge, String language, long t,
                                       int percent, int pauseMs, LocalizedChallengeContent lc, boolean shortForm,
                                       Voice voice, boolean paintDuring) {
        if (!challenge.quiz.enabled) return t;
        int easeIn = shortForm ? 160 : 480;
        int easeOut = shortForm ? 140 : 420;
        int hold = shortForm ? Math.max(600, Math.min(pauseMs, 900)) : Math.max(2_200, pauseMs);
        String cue = checkpointCue(percent, lc);
        String text = checkpointText(language, percent, lc, themeOf(timeline));
        int total = (int) Math.max(easeIn + hold + easeOut,
                voice.windowMs(cue, EventType.QUIZ_MESSAGE_DISPLAYED, text) + easeOut);

        if (paintDuring) {
            // P0-A: checkpoint overlays the board; painting clock does not stop.
            TimelineEvent msg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, t, total, language, text);
            voice.attach(msg, cue);
            msg.layer = 4;
            msg.soundId = challenge.audio.muted ? null : SoundType.CRYSTAL_CHIME.name();
            msg.audio.put("volume", 0.5);
            msg.visual.put("checkpointPercent", percent);
            msg.visual.put("overBoard", true);
            msg.visual.put("paintDuringMessage", true);
            msg.visual.put("easeInMs", easeIn);
            msg.visual.put("easeOutMs", easeOut);
            return t;
        }

        // Tiny settle so the last painted cell can "land" before the question pops.
        t += shortForm ? 60 : 260;

        TimelineEvent msg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, t, total, language, text);
        voice.attach(msg, cue);
        msg.layer = 4;
        msg.soundId = challenge.audio.muted ? null : SoundType.CRYSTAL_CHIME.name();
        msg.audio.put("volume", 0.5);
        msg.visual.put("checkpointPercent", percent);
        msg.visual.put("pausePainting", true);
        msg.visual.put("dimBoard", true);
        msg.visual.put("easeInMs", easeIn);
        msg.visual.put("easeOutMs", easeOut);
        t += total;
        add(timeline, EventType.QUIZ_MESSAGE_HIDDEN, challenge.id, t, 0, language, null);
        t += shortForm ? 60 : 280; // soft resume before the next cells
        return t;
    }

    private String checkpointText(String language, int percent, LocalizedChallengeContent lc, String sceneTheme) {
        if (lc.clueTexts != null && !lc.clueTexts.isEmpty()) {
            int idx = percent <= 25 ? 0 : percent <= 50 ? Math.min(1, lc.clueTexts.size() - 1) : Math.min(2, lc.clueTexts.size() - 1);
            String custom = lc.clueTexts.get(idx);
            if (custom != null && !custom.isBlank()) return custom;
        }
        String key = percent <= 25 ? "quiz.checkpoint25" : percent <= 50 ? "quiz.checkpoint50" : "quiz.checkpoint75";
        return localization.msg(language, key, sceneTheme);
    }

    /** Common phrase for a built-in checkpoint line; null when a custom clue text is shown instead. */
    private String checkpointCue(int percent, LocalizedChallengeContent lc) {
        if (lc.clueTexts != null && !lc.clueTexts.isEmpty()) {
            int idx = percent <= 25 ? 0 : percent <= 50 ? Math.min(1, lc.clueTexts.size() - 1) : Math.min(2, lc.clueTexts.size() - 1);
            String custom = lc.clueTexts.get(idx);
            if (custom != null && !custom.isBlank()) return null;
        }
        return percent <= 25 ? NarrationCatalog.KEEP_GUESSING
                : percent <= 50 ? NarrationCatalog.SUSPENSE : NarrationCatalog.ALMOST_THERE;
    }

    /**
     * Project clip ({@code clue-NN}) for a clue. Prefers the recording whose verified phrase matches the
     * on-screen text so clue order can change without renaming audio files; falls back to list index.
     */
    private String clueCue(Challenge challenge, QuizClue clue, String language, String displayedText) {
        if (narration != null && challenge.audio != null && NarrationLibrary.usesLocal(challenge.audio)
                && displayedText != null && !displayedText.isBlank()) {
            var map = narration.phraseMap(narration.root(challenge.audio), language);
            if (map.isPresent()) {
                String key = challenge.audio.narrationProjectKey;
                int max = Math.max(challenge.quiz.clues.size() + 2, 4);
                for (int i = 1; i <= max; i++) {
                    String cue = NarrationCatalog.clueCue(i);
                    String path = NarrationCatalog.clipPath(cue, key);
                    if (path == null) continue;
                    var spoken = map.get().textOf(path);
                    if (spoken.isPresent() && NarrationPhraseMap.sameWords(displayedText, spoken.get())) {
                        return cue;
                    }
                }
            }
        }
        int idx = clueIndex(challenge, clue);
        return idx < 0 ? null : NarrationCatalog.clueCue(idx + 1);
    }

    /** Position of {@code clue} (or of the configured clue it was derived from) in the challenge's clue list. */
    private static int clueIndex(Challenge challenge, QuizClue clue) {
        int idx = challenge.quiz.clues.indexOf(clue);
        if (idx >= 0) return idx;
        for (int i = 0; i < challenge.quiz.clues.size(); i++) {
            if (challenge.quiz.clues.get(i).text == clue.text) return i;
        }
        return clue.afterColorsCompleted > 0 ? clue.afterColorsCompleted - 1 : -1;
    }

    /**
     * Clue {@code i} at {@code clueMilestonesPercent[i]}; extra clues without a milestone are not shown.
     * Copies share the configured text map so they keep their clue number.
     */
    private static List<QuizClue> percentClues(Challenge challenge, List<Integer> marks) {
        List<QuizClue> out = new ArrayList<>();
        int n = Math.min(marks.size(), challenge.quiz.clues.size());
        for (int i = 0; i < n; i++) {
            QuizClue src = challenge.quiz.clues.get(i);
            QuizClue c = new QuizClue();
            c.text = src.text;
            c.atPercent = marks.get(i);
            c.afterColorsCompleted = 0;
            out.add(c);
        }
        return out;
    }

    private static List<Integer> clueMilestones(Challenge challenge) {
        if (!challenge.quiz.enabled || challenge.quiz.clueMilestonesPercent == null) return List.of();
        return challenge.quiz.clueMilestonesPercent.stream()
                .filter(p -> p != null && p >= 1 && p <= 99)
                .distinct().sorted().toList();
    }

    private String congratulationsText(LocalizedChallengeContent lc, String language, String sceneTheme) {
        return lc.congratulations != null ? lc.congratulations
                : localization.msg(language, "celebrate.greatJob", sceneTheme);
    }

    private static String themeOf(Timeline timeline) {
        if (timeline == null || timeline.metadata == null) return "default";
        Object v = timeline.metadata.get("sceneTheme");
        return v == null ? "default" : v.toString();
    }

    /** Durations of the original-artwork finale, computed up front so the paint budget can reserve them. */
    private record Finale(int transitionMs, int displayMs, long answerOffsetMs, int answerMs, long celebOffsetMs,
                          int celebrationMs, String congratsText) {
        /** Palette/progress slide-away; kept short so the reveal follows the countdown quickly. */
        static final int UI_HIDE_MS = 280;
        /** Transform starts this soon after the last pixel (overlaps the UI hide). */
        static final int REVEAL_LEAD_MS = 80;
        static final int ANSWER_DELAY_MS = 180;
        static final int TAIL_MS = 250;

        /** From the end of the countdown to CHALLENGE_COMPLETED. */
        int totalAfterCountdown() {
            long hold = Math.max(displayMs, Math.max(answerOffsetMs + answerMs, celebOffsetMs + celebrationMs));
            return (int) (transitionMs + hold + TAIL_MS);
        }
    }

    private void attachCountdownAudio(Timeline timeline, Challenge challenge, String language,
                                      TimelineEvent countdown, long cdStart, int cdDuration,
                                      boolean useSeparateDigits, List<NarrationLibrary.ClipInfo> digitClips,
                                      long[] digitStarts, long[] digitDurs, Voice voice) {
        if (useSeparateDigits) {
            countdown.visual.put("digitStartMs", List.of(digitStarts[0], digitStarts[1], digitStarts[2]));
            countdown.visual.put("digitDurationMs", List.of(digitDurs[0], digitDurs[1], digitDurs[2]));
            for (int i = 0; i < 3; i++) {
                int digit = 3 - i;
                String cue = NarrationCatalog.countdownDigitCue(digit);
                long at = cdStart + digitStarts[i];
                TimelineEvent beat = add(timeline, EventType.SOUND_PLAYED, challenge.id, at, digitDurs[i], language, null);
                beat.layer = 7;
                beat.visual.put("countdownDigit", digit);
                // Spoken digit clips replace tick SFX — stacking both sounds garbled at the paint finale.
                voice.attachClip(beat, cue, digitClips.get(i));
            }
        } else {
            // Prefer phrase-map text ("3, 2, 1!") over UI copy like "Last chance!" so the clip attaches.
            String spokenCountdown = NarrationCatalog.commonPhrase(language, NarrationCatalog.COUNTDOWN);
            voice.attach(countdown, NarrationCatalog.COUNTDOWN,
                    spokenCountdown != null ? spokenCountdown : countdown.text);
            // If spoken countdown narration is attached, skip tick SFX — both together sound garbled
            // over the last painting cells.
            boolean hasCountdownNarration = countdown.audio != null
                    && countdown.audio.get("narrationClip") != null;
            if (!challenge.audio.muted && !hasCountdownNarration) {
                int ticks = 3;
                long step = Math.max(350, cdDuration / ticks);
                for (int i = 0; i < ticks; i++) {
                    long tickAt = cdStart + i * step;
                    if (tickAt >= cdStart + cdDuration) break;
                    TimelineEvent tick = add(timeline, EventType.SOUND_PLAYED, challenge.id, tickAt, 180, language, null);
                    tick.layer = 7;
                    tick.soundId = SoundType.CLOCK_TICK.name();
                    tick.audio.put("countdownTick", true);
                    tick.audio.put("volume", challenge.audio.countdownVolume > 0 ? challenge.audio.countdownVolume : 0.55);
                    tick.audio.put("pitch", 0.92 + i * 0.08);
                }
            }
        }
    }

    private Finale planFinale(Challenge challenge, LocalizedChallengeContent lc, String language, Voice voice,
                              String sceneTheme) {
        FinalRevealSettings fr = challenge.finalReveal;
        int transitionMs = fr.transition == FinalRevealTransition.INSTANT ? 0
                : (int) Math.round(Math.max(0.2, Math.min(4.0, fr.transitionDurationSeconds)) * 1000);
        int displayMs = (int) Math.round(Math.max(1.0, fr.displayDurationSeconds) * 1000);
        String congratsText = congratulationsText(lc, language, sceneTheme);
        long congratsSeed = challenge.animation.randomSeed ^ (challenge.id == null ? 0L : challenge.id.hashCode());
        var answerClip = voice.revealClip(lc);
        var congratsClip = voice.congratsClip(congratsText, congratsSeed);
        long answerOffset = Finale.ANSWER_DELAY_MS;
        long answerVoiceEnd = answerClip == null ? answerOffset + 900
                : answerOffset + narrationLeadMs(EventType.ANSWER_DISPLAYED) + answerClip.durationMs();
        long pauseGap = Math.max(NARRATION_GAP_MS, fr.naturalPauseMs);
        // The fanfare and congratulations start once the answer has been said.
        long celebOffset = answerVoiceEnd + pauseGap;
        int minCelebMs = fr.celebrationDurationSeconds != null
                ? (int) Math.round(fr.celebrationDurationSeconds * 1000) : 2_000;
        int celebrationMs = (int) Math.max(minCelebMs, congratsClip == null ? 0
                : narrationLeadMs(EventType.CELEBRATION_STARTED) + congratsClip.durationMs() + NARRATION_TAIL_MS);
        int answerMs = (int) Math.max(2_200, celebOffset + celebrationMs - answerOffset);
        return new Finale(transitionMs, displayMs, answerOffset, answerMs, celebOffset, celebrationMs, congratsText);
    }

    /**
     * Guess → Paint → Discover → Transform → Celebrate: completion chime, UI slides away, the pixel art
     * turns into the original illustration, then answer, fanfare, confetti and congratulations.
     * Countdown is scheduled earlier so it ends with the last painted cell.
     */
    private long appendFinale(Timeline timeline, Challenge challenge, LocalizedChallengeContent lc, String language,
                              long t, Finale plan, Voice voice) {
        FinalRevealSettings fr = challenge.finalReveal;
        boolean muted = challenge.audio.muted;
        t += 40; // let the final cell land

        TimelineEvent done = add(timeline, EventType.PIXEL_ART_COMPLETED, challenge.id, t, Finale.UI_HIDE_MS, language, null);
        done.soundId = muted ? null : SoundType.COLOR_COMPLETE.name();
        done.audio.put("volume", 0.55);
        done.visual.put("hidePalette", fr.hidePalette);
        done.visual.put("hideProgressBar", fr.hideProgressBar);
        done.visual.put("uiHideMs", Finale.UI_HIDE_MS);

        // Start the transform almost immediately so the countdown does not feel stuck on the finished pixel art.
        long revealAt = t + Finale.REVEAL_LEAD_MS;
        int hold = plan.totalAfterCountdown() - plan.transitionMs() - Finale.TAIL_MS;
        TimelineEvent start = add(timeline, EventType.FINAL_REVEAL_TRANSITION_STARTED, challenge.id, revealAt, plan.transitionMs(), language, null);
        start.soundId = muted || !fr.sparkles && fr.transition != FinalRevealTransition.MAGICAL_REVEAL ? null : SoundType.MAGIC_SPARKLE.name();
        start.audio.put("volume", 0.5);
        // Magical bloom eases in slowly — hold the whoosh until the transform is actually visible.
        int revealSfxDelayMs = plan.transitionMs() <= 0 ? 0
                : Math.min(300, Math.max(120, (int) Math.round(plan.transitionMs() * 0.28)));
        start.audio.put("delayMs", revealSfxDelayMs);
        start.visual.put("transition", fr.transition.name());
        start.visual.put("imageSource", fr.useOriginal() ? "original" : "pixelated");
        start.visual.put("enlargeArtwork", fr.enlargeArtwork);
        start.visual.put("sparkles", fr.sparkles);

        TimelineEvent revealed = add(timeline, EventType.IMAGE_REVEALED, challenge.id, revealAt, plan.transitionMs() + hold, language, null);
        revealed.visual.put("revealScene", true);
        revealed.visual.put("finalReveal", true);

        t = Math.max(t + Finale.UI_HIDE_MS, revealAt + plan.transitionMs());
        add(timeline, EventType.FINAL_REVEAL_TRANSITION_COMPLETED, challenge.id, t, 0, language, null);
        if (fr.useOriginal()) {
            TimelineEvent shown = add(timeline, EventType.ORIGINAL_ARTWORK_DISPLAYED, challenge.id, t, hold, language, null);
            shown.visual.put("imageSource", "original");
        }

        TimelineEvent answer = add(timeline, EventType.ANSWER_DISPLAYED, challenge.id, t + plan.answerOffsetMs(),
                plan.answerMs(), language, lc.answer);
        answer.layer = 4;
        answer.visual.put("easeInMs", 380);
        answer.visual.put("easeOutMs", 300);
        answer.visual.put("revealScene", true);
        var revealClip = voice.revealClip(lc);
        if (revealClip != null) {
            String revealCue = revealClip.clip().endsWith("/reveal.wav") ? NarrationCatalog.REVEAL : NarrationCatalog.ANSWER;
            voice.attachClip(answer, revealCue, revealClip);
        }

        long congratsSeed = challenge.animation.randomSeed ^ (challenge.id == null ? 0L : challenge.id.hashCode());
        var congratsClip = voice.congratsClip(plan.congratsText(), congratsSeed);
        TimelineEvent celeb = add(timeline, EventType.CELEBRATION_STARTED, challenge.id, t + plan.celebOffsetMs(),
                plan.celebrationMs(), language, null);
        if (congratsClip != null) {
            voice.attachClip(celeb, NarrationCatalog.CONGRATULATIONS, congratsClip);
        }
        celeb.visual.put("effect", fr.confetti ? challenge.quiz.celebration.name() : "NONE");
        celeb.visual.put("bannerText", plan.congratsText());
        celeb.visual.put("revealScene", true);
        celeb.soundId = muted || !fr.celebrationSound ? null : SoundType.VICTORY_FANFARE.name();
        celeb.audio.put("volume", challenge.audio.celebrationVolume);
        celeb.layer = 3;

        t += hold + Finale.TAIL_MS;
        add(timeline, EventType.CHALLENGE_COMPLETED, challenge.id, t, 0, language, null);
        return t;
    }

    private long maybeShowClues(Timeline timeline, Challenge challenge, String language, long t,
                                int colorsCompleted, List<QuizClue> remaining, LocalizedChallengeContent lc,
                                int messagePause, Voice voice) {
        if (!challenge.quiz.enabled) return t;
        List<QuizClue> hit = remaining.stream()
                .filter(c -> c.afterColorsCompleted > 0 && c.afterColorsCompleted == colorsCompleted)
                .toList();
        for (QuizClue clue : hit) {
            remaining.remove(clue);
            t = showClue(timeline, challenge, language, t, clue, lc, messagePause, voice);
        }
        return t;
    }

    private long maybeShowPercentClues(Timeline timeline, Challenge challenge, String language, long t,
                                       int percent, List<QuizClue> remaining, LocalizedChallengeContent lc,
                                       int messagePause, Voice voice) {
        if (!challenge.quiz.enabled) return t;
        List<QuizClue> hit = new ArrayList<>();
        for (QuizClue clue : remaining) {
            if (clue.atPercent != null && percent >= clue.atPercent) {
                hit.add(clue);
            }
        }
        for (QuizClue clue : hit) {
            remaining.remove(clue);
            t = showClue(timeline, challenge, language, t, clue, lc, messagePause, voice);
        }
        return t;
    }

    private long showClue(Timeline timeline, Challenge challenge, String language, long t, QuizClue clue,
                          LocalizedChallengeContent lc, int messagePause, Voice voice) {
        String text = clueText(lc, clue, language, themeOf(timeline));
        int idx = clueIndex(challenge, clue);
        String spoken = (lc != null && lc.narrationClues != null && idx >= 0 && idx < lc.narrationClues.size()
                && lc.narrationClues.get(idx) != null && !lc.narrationClues.get(idx).isBlank())
                ? lc.narrationClues.get(idx) : text;
        String cue = clueCue(challenge, clue, language, text);
        NarrationLibrary.ClipInfo clip = voice.clip(cue, spoken);
        if (clip == null && !spoken.equals(text)) {
            clip = voice.clip(cue, text);
        }
        long window = clip != null
                ? narrationLeadMs(EventType.QUIZ_MESSAGE_DISPLAYED) + clip.durationMs() + NARRATION_TAIL_MS
                : voice.windowMs(cue, EventType.QUIZ_MESSAGE_DISPLAYED, text);
        if (clue.atPercent != null && !challenge.quiz.clueMilestonesPercent.isEmpty()) {
            // Dedicated clue strip above the artwork; painting never pauses.
            MidrollCues midroll = midroll(timeline);
            long clueAt = midroll == null ? t : midroll.scheduledClueAt(idx, Math.max(t, midroll.busyUntil));
            endPreviousPercentClues(timeline, challenge.id, clueAt);
            int hold = midroll != null && midroll.even ? evenClueHoldMs(text, window) : clueHoldMs(text, window);
            TimelineEvent msg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, clueAt, hold, language, text);
            msg.layer = 4;
            msg.visual.put("clueNumber", idx + 1);
            msg.visual.put("cluePercent", clue.atPercent);
            msg.visual.put("clueArea", true);
            msg.visual.put("overBoard", false);
            msg.visual.put("easeInMs", 260);
            msg.visual.put("easeOutMs", 200);
            msg.soundId = challenge.audio.muted ? null : SoundType.CRYSTAL_CHIME.name();
            msg.audio.put("volume", challenge.audio.quizSoundVolume);
            voice.attachClip(msg, cue, clip);
            if (midroll != null) {
                midroll.afterClue(timeline, challenge, language, idx + 1, clueAt + hold, voice);
            }
            return t;
        }
        long pause = Math.max(messagePause, window);
        TimelineEvent msg = add(timeline, EventType.QUIZ_MESSAGE_DISPLAYED, challenge.id, t, Math.max(pause, 700), language, text);
        msg.layer = 4;
        voice.attachClip(msg, cue, clip);
        if (!challenge.quiz.paintDuringMessage) {
            t += pause;
            add(timeline, EventType.QUIZ_MESSAGE_HIDDEN, challenge.id, t, 0, language, null);
        }
        return t;
    }

    /**
     * Even start times. A short beat such as the like prompt must not pull the next clue
     * forward; leftover room is used so start gaps stay close, and a late last clue can
     * slide the countdown instead of being crushed against it.
     */
    private static long[] evenBeatStarts(long firstBeatAt, long countdownAt, List<Long> durations) {
        int n = durations.size();
        long[] starts = new long[n];
        if (n == 0) return starts;
        starts[0] = firstBeatAt;
        if (n == 1) return starts;
        for (int i = 1; i < n; i++) {
            starts[i] = starts[i - 1] + Math.max(1_200, durations.get(i - 1)) + 160;
        }
        long packedSpan = starts[n - 1] - starts[0];
        long targetGap = Math.max(1_200, Math.round(packedSpan / (double) (n - 1)));
        for (int i = 1; i < n; i++) {
            long earliest = starts[i - 1] + Math.max(1_200, durations.get(i - 1)) + 160;
            long ideal = starts[i - 1] + targetGap;
            starts[i] = Math.max(earliest, ideal);
        }
        // countdownAt stays a planning hint only: narration may delay 3-2-1 if the last clue needs it.
        if (countdownAt > 0 && starts[n - 1] + durations.get(n - 1) + 280 < countdownAt) {
            long slack = countdownAt - 280 - (starts[n - 1] + durations.get(n - 1));
            long extra = slack / n;
            if (extra > 0) {
                for (int i = 1; i < n; i++) starts[i] += extra * i;
            }
        }
        return starts;
    }

    /** Even-mode clues stay up for the spoken line, without the longer text-length pad. */
    private static int evenClueHoldMs(String text, long narrationWindowMs) {
        if (narrationWindowMs <= 0) return clueHoldMs(text, narrationWindowMs);
        return (int) Math.max(3_200, narrationWindowMs + 450);
    }

    /** Visibility adapts to narration and text length (≈3–4s typical). */
    private static int clueHoldMs(String text, long narrationWindowMs) {
        int byLength = 2_800 + Math.min(1_400, Math.max(0, (text == null ? 0 : text.length()) * 35));
        return (int) Math.max(3_000, Math.max(narrationWindowMs + 400, byLength));
    }

    /** After a late clue slides the countdown, keep the clue card up until 3-2-1 begins. */
    private static void trimEvenCluesToCountdown(Timeline timeline) {
        for (TimelineEvent countdown : timeline.events) {
            if (countdown.type != EventType.COUNTDOWN_STARTED) continue;
            trimClueOverlaps(timeline, countdown.challengeId, countdown.timestampMs);
        }
    }

    /** Never stack two percent-clue cards; shorten the previous card so its fade finishes first. */
    private static void endPreviousPercentClues(Timeline timeline, String challengeId, long nextClueAt) {
        long fadeGap = 220;
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.QUIZ_MESSAGE_DISPLAYED) continue;
            if (challengeId != null && e.challengeId != null && !challengeId.equals(e.challengeId)) continue;
            if (e.visual == null || e.visual.get("cluePercent") == null) continue;
            long end = e.timestampMs + Math.max(0, e.durationMs);
            if (end > nextClueAt - fadeGap && e.timestampMs < nextClueAt) {
                e.durationMs = Math.max(500, nextClueAt - fadeGap - e.timestampMs);
            }
        }
    }

    /** Ensure percent clues are gone before countdown / finale. */
    private static void trimClueOverlaps(Timeline timeline, String challengeId, long mustEndBy) {
        if (mustEndBy <= 0) return;
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.QUIZ_MESSAGE_DISPLAYED) continue;
            if (challengeId != null && e.challengeId != null && !challengeId.equals(e.challengeId)) continue;
            if (e.visual == null || e.visual.get("cluePercent") == null) continue;
            long end = e.timestampMs + Math.max(0, e.durationMs);
            if (end > mustEndBy && e.timestampMs < mustEndBy) {
                e.durationMs = Math.max(400, mustEndBy - e.timestampMs);
            }
        }
    }

    private String clueText(LocalizedChallengeContent lc, QuizClue clue, String language, String sceneTheme) {
        String own = clue.text == null ? null : clue.text.get(language);
        return own != null ? own : fallbackClue(lc, clue, language, sceneTheme);
    }

    private String fallbackClue(LocalizedChallengeContent lc, QuizClue clue, String language, String sceneTheme) {
        if (lc.clueTexts != null && !lc.clueTexts.isEmpty()) {
            return lc.clueTexts.get(Math.min(lc.clueTexts.size() - 1, Math.max(0, clue.afterColorsCompleted - 1)));
        }
        return localization.msg(language, "quiz.clue", sceneTheme);
    }

    private LocalizedChallengeContent defaultChallengeContent(Challenge challenge, String language, String sceneTheme) {
        LocalizedChallengeContent lc = new LocalizedChallengeContent();
        lc.question = localization.msg(language, "quiz.guessAnimal", sceneTheme);
        lc.answer = localization.msg(language, "sample.dinosaur.answer");
        lc.characterName = localization.msg(language, "sample.dinosaur.name");
        lc.congratulations = localization.msg(language, "celebrate.greatJob", sceneTheme);
        lc.countdownMessage = localization.msg(language, "quiz.lastChance", sceneTheme);
        lc.clueTexts = List.of(
                localization.msg(language, "quiz.anyGuesses", sceneTheme),
                localization.msg(language, "quiz.anotherClue", sceneTheme)
        );
        return lc;
    }

    /** Manifest / channel copy that should yield to the current end CTA. */
    private static boolean isStaleEngagementMessage(String message) {
        if (message == null || message.isBlank()) return true;
        String m = message.trim();
        return "Did you get it right?".equalsIgnoreCase(m)
                || "Você acertou?".equalsIgnoreCase(m)
                || "Like and subscribe if you guess right!".equalsIgnoreCase(m)
                || "Curta e se inscreva se você acertou!".equalsIgnoreCase(m)
                || "Like and subscribe!".equalsIgnoreCase(m);
    }

    private TimelineEvent add(Timeline timeline, EventType type, String challengeId, long ts, long duration, String language, String text) {
        TimelineEvent e = new TimelineEvent();
        e.id = Ids.newId();
        e.type = type;
        e.challengeId = challengeId;
        e.timestampMs = ts;
        e.durationMs = duration;
        e.language = language;
        // Never put ElevenLabs audio tags on-screen (e.g. "[playful] Like this video...").
        e.text = NarrationTextUtil.stripAudioTags(text);
        e.layer = 1;
        timeline.events.add(e);
        return e;
    }
}
