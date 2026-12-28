package com.pixelreveal.timeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class TimelineModels {
    private TimelineModels() {}

    public enum EventType {
        VIDEO_STARTED, INTRO_STARTED, INTRO_COMPLETED, CHALLENGE_STARTED, QUESTION_DISPLAYED,
        CELL_PAINTED, COLOR_GROUP_STARTED, COLOR_GROUP_COMPLETED, QUIZ_MESSAGE_DISPLAYED,
        QUIZ_MESSAGE_HIDDEN, COUNTDOWN_STARTED, COUNTDOWN_COMPLETED, SOUND_PLAYED, NARRATION_PLAYED,
        IMAGE_REVEALED, ANSWER_DISPLAYED, CELEBRATION_STARTED, ENGAGEMENT_DISPLAYED,
        CHALLENGE_COMPLETED, TRANSITION_STARTED, TRANSITION_COMPLETED, OUTRO_STARTED, VIDEO_COMPLETED,
        PIXEL_ART_COMPLETED, FINAL_REVEAL_TRANSITION_STARTED, FINAL_REVEAL_TRANSITION_COMPLETED,
        ORIGINAL_ARTWORK_DISPLAYED
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Timeline {
        public String id;
        public String projectId;
        public String language;
        public int schemaVersion = 1;
        public int durationMs;
        public int fps;
        public int width;
        public int height;
        public long randomSeed;
        public List<TimelineEvent> events = new ArrayList<>();
        public Map<String, Object> metadata = new HashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class TimelineEvent {
        public String id;
        public EventType type;
        public String challengeId;
        public long timestampMs;
        public long durationMs;
        public Integer row;
        public Integer col;
        public String colorId;
        public Integer colorNumber;
        public String hexColor;
        public String soundId;
        public Map<String, Object> visual = new HashMap<>();
        public Map<String, Object> audio = new HashMap<>();
        public Map<String, Object> animation = new HashMap<>();
        public String text;
        public String language;
        public int layer;
    }
}
