package com.pixelreveal.project.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ProjectModels {
    private ProjectModels() {}

    public enum Audience { MADE_FOR_KIDS, GENERAL }
    public enum Difficulty { EASY, MEDIUM, HARD }
    public enum MysteryMode { STANDARD, HIDDEN_SILHOUETTE, FULL_MYSTERY_GRID, PROGRESSIVE_SILHOUETTE }
    public enum PaintSequence {
        COLOR_BY_COLOR, RANDOM_CELL, LEFT_TO_RIGHT, RIGHT_TO_LEFT, TOP_TO_BOTTOM, BOTTOM_TO_TOP,
        SPIRAL, CENTER_OUT, OUTSIDE_IN, LARGEST_FIRST, SMALLEST_FIRST, CUSTOM_COLOR_ORDER
    }
    public enum AnimationStyle {
        INSTANT, SMOOTH_FILL, POP, SCALE_BOUNCE, RIPPLE, GLOW, FADE_IN, PAINT_SPLASH, WAVE
    }
    public enum SoundType {
        BUBBLE_POP, SOFT_CLICK, WATER_DROP, WOODEN_TAP, SOFT_PLUCK, DIGITAL_BLIP,
        PAINTING, SOFT_PERCUSSION, CRYSTAL_CHIME, COLOR_COMPLETE, CELEBRATION
    }
    public enum AspectRatio { VERTICAL_9_16, HORIZONTAL_16_9, SQUARE_1_1 }
    public enum CelebrationEffect { CONFETTI, STARS, SPARKLES, FIREWORKS, BOUNCE, ZOOM, BACKGROUND_TRANSITION }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Project {
        public String id;
        public String name;
        public int schemaVersion = 1;
        public Instant createdAt;
        public Instant updatedAt;
        public VideoSettings video = new VideoSettings();
        public List<String> outputLanguages = new ArrayList<>(List.of("en-US", "pt-BR"));
        public String channelProfileId;
        public Map<String, String> languageChannelProfileIds = new HashMap<>();
        public List<Challenge> challenges = new ArrayList<>();
        public Audience audience = Audience.GENERAL;
        public EngagementSettings engagement = new EngagementSettings();
        public Map<String, LocalizedContent> localized = new HashMap<>();
        public PublishingMetadata publishing = new PublishingMetadata();
        public ThumbnailSettings thumbnail = new ThumbnailSettings();
        public List<ExportRecord> exportHistory = new ArrayList<>();
        public String presetId;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class VideoSettings {
        public int width = 1080;
        public int height = 1920;
        public AspectRatio aspectRatio = AspectRatio.VERTICAL_9_16;
        public int fps = 30;
        public int durationSeconds = 30;
        public String backgroundColor = "#0F172A";
        public String backgroundGradient;
        public boolean showGrid = true;
        public boolean showNumbers = true;
        public String uncoloredBackground = "#1E293B";
        public String numberColor = "#94A3B8";
        public String gridBorderColor = "#334155";
        public int gridBorderWidth = 1;
        public double gridScale = 0.72;
        public boolean showProgressBar = true;
        public boolean showPalette = true;
        public boolean showWatermark = true;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Challenge {
        public String id;
        public String name = "Challenge 1";
        public String category = "Guess the Animal";
        public Difficulty difficulty = Difficulty.EASY;
        public String imageAssetId;
        public int gridWidth = 24;
        public int gridHeight = 24;
        public int maxColors = 8;
        public PixelGrid grid;
        public ColorPalette palette;
        public AnimationSettings animation = new AnimationSettings();
        public AudioSettings audio = new AudioSettings();
        public QuizSettings quiz = new QuizSettings();
        public MysteryMode mysteryMode = MysteryMode.STANDARD;
        public List<Integer> customColorOrder = new ArrayList<>();
        public Map<String, LocalizedChallengeContent> localized = new HashMap<>();
        public int orderIndex;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PixelCell {
        public String id;
        public int row;
        public int col;
        public String colorId;
        public int colorNumber;
        public String finalColor;
        public boolean paintable = true;
        public int sequenceIndex;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PixelGrid {
        public int width;
        public int height;
        public List<PixelCell> cells = new ArrayList<>();
        public String backgroundColor = "#00000000";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PaletteColor {
        public String id;
        public int number;
        public String hex;
        public int cellCount;
        public int priority; // higher = paint later for mystery
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ColorPalette {
        public List<PaletteColor> colors = new ArrayList<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AnimationSettings {
        public AnimationStyle style = AnimationStyle.POP;
        public PaintSequence sequence = PaintSequence.COLOR_BY_COLOR;
        public double cellsPerSecond = 12;
        public int cellDurationMs = 180;
        public int delayBetweenCellsMs = 40;
        public int delayBetweenColorGroupsMs = 400;
        public int batchSize = 1;
        public long randomSeed = 42L;
        public boolean randomWithinColorGroup = false;
        public boolean adaptSpeedToDuration = true;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AudioSettings {
        public SoundType soundType = SoundType.BUBBLE_POP;
        public double volume = 0.7;
        public double pitch = 1.0;
        public double pitchVariation = 0.12;
        public double volumeVariation = 0.08;
        public boolean muted = false;
        public double backgroundMusicVolume = 0.2;
        public String backgroundMusicAssetId;
        public int throttleMs = 35;
        public boolean differentSoundsPerColor = false;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class QuizSettings {
        public boolean enabled = true;
        public String category = "Guess the Animal";
        public List<QuizClue> clues = new ArrayList<>();
        public int countdownSeconds = 1;
        public List<Integer> milestonePercents = new ArrayList<>(List.of(25, 50, 75, 90));
        public CelebrationEffect celebration = CelebrationEffect.CONFETTI;
        public int pauseDurationMs = 1500;
        public boolean paintDuringMessage = false;
        public String messagePosition = "top";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class QuizClue {
        public String id;
        public int afterColorsCompleted;
        public Integer afterCellsPainted;
        public Integer atPercent;
        public Integer atTimestampMs;
        public Map<String, String> text = new HashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LocalizedChallengeContent {
        public String question;
        public String answer;
        public String characterName;
        public List<String> clueTexts = new ArrayList<>();
        public String congratulations;
        public String countdownMessage;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LocalizedContent {
        public String title;
        public String subtitle;
        public String intro;
        public String outro;
        public String engagementMessage;
        public String description;
        public List<String> tags = new ArrayList<>();
        public List<String> hashtags = new ArrayList<>();
        public String narrationAssetId;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class EngagementSettings {
        public boolean enabled = true;
        public boolean thumbsUp = true;
        public boolean subscribeAnimation = true;
        public boolean commentPrompt = true;
        public boolean showScore = false;
        public CelebrationEffect celebration = CelebrationEffect.CONFETTI;
        public Map<String, String> messages = new HashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PublishingMetadata {
        public Map<String, LanguagePublishing> byLanguage = new HashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LanguagePublishing {
        public String title;
        public String description;
        public List<String> tags = new ArrayList<>();
        public List<String> hashtags = new ArrayList<>();
        public String language;
        public String category;
        public String audience;
        public String channelProfileId;
        public String thumbnailFilename;
        public String videoFilename;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ThumbnailSettings {
        public int revealPercent = 35;
        public boolean showQuestionMark = true;
        public boolean showDifficulty = true;
        public boolean showLogo = true;
        public String backgroundColor = "#0F172A";
        public String textColor = "#FFFFFF";
        public String format = "PNG";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ExportRecord {
        public String id;
        public Instant createdAt;
        public String language;
        public String videoPath;
        public String thumbnailPath;
        public String status;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CreateProjectRequest {
        public String name;
        public String presetId;
        public String channelProfileId;
        public List<String> languages;
    }
}
