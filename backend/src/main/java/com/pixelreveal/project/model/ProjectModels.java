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
        SPIRAL, CENTER_OUT, OUTSIDE_IN, LARGEST_FIRST, SMALLEST_FIRST, CUSTOM_COLOR_ORDER,
        /** Kids retention: environment/body early, distinctive face details last. */
        ENGAGEMENT_REVEAL
    }
    public enum AnimationStyle {
        INSTANT, SMOOTH_FILL, POP, SCALE_BOUNCE, RIPPLE, GLOW, FADE_IN, PAINT_SPLASH, WAVE
    }
    /** Initial presentation of the canvas (what an unpainted cell looks like). */
    public enum RevealMode { COLOR_BY_NUMBER, HIDDEN_GRID, MYSTERY_REVEAL }
    /** How {@link PaintSequence#ENGAGEMENT_REVEAL} schedules recognizable features; null keeps the classic color order. */
    public enum RevealBias { FEATURES_EARLY, BALANCED, FEATURES_LATE }
    public enum FinalRevealTransition { INSTANT, CROSSFADE, MAGICAL_REVEAL }
    public enum SoundType {
        BUBBLE_POP, SOFT_CLICK, WATER_DROP, WOODEN_TAP, SOFT_PLUCK, DIGITAL_BLIP,
        PAINTING, SOFT_PERCUSSION, CRYSTAL_CHIME, COLOR_COMPLETE, CELEBRATION, KIDS_BGM,
        MAGIC_SPARKLE, VICTORY_FANFARE, CLOCK_TICK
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
        /**
         * Seasonal scene theme wire name ({@code default}, {@code christmas}, {@code winter}, {@code summer}).
         * Existing projects omit this and keep the classic look.
         */
        public String sceneTheme = "default";
        /** Batch import metadata (null for hand-made projects). */
        public String batchId;
        public String externalId;
        public String outputDirectory;
        public String sourceImagePath;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class VideoSettings {
        public int width = 1080;
        public int height = 1920;
        public AspectRatio aspectRatio = AspectRatio.VERTICAL_9_16;
        public int fps = 30;
        public int durationSeconds = 30;
        public String backgroundColor = "#28C7FA";
        public String backgroundGradient;
        public boolean showGrid = true;
        public boolean showNumbers = true;
        public String uncoloredBackground = "#F8FAFC";
        public String numberColor = "#475569";
        public String gridBorderColor = "#0F172A";
        public int gridBorderWidth = 1;
        public double gridScale = 0.90;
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
        public int gridWidth = 48;
        public int gridHeight = 48;
        public int maxColors = 8;
        /** Max palette swatches drawn in the video; 0 = show all. */
        public int maxVisibleSwatches = 0;
        public PixelGrid grid;
        public ColorPalette palette;
        public AnimationSettings animation = new AnimationSettings();
        public AudioSettings audio = new AudioSettings();
        public QuizSettings quiz = new QuizSettings();
        public MysteryMode mysteryMode = MysteryMode.STANDARD;
        /** Null = classic numbered worksheet (pre-difficulty-preset projects). */
        public RevealMode revealMode;
        /** Opacity (0..1) of each unpainted cell's final color in {@link RevealMode#COLOR_BY_NUMBER}; null/0 = plain paper. */
        public Double silhouetteHint;
        public RevealBias revealBias;
        public boolean showDifficultyBadge = false;
        /** Null = classic pixelated reveal scene. */
        public FinalRevealSettings finalReveal;
        public ArtworkPlacement artPlacement;
        /** Paper border (cells) kept around the subject when pixelating; null = {@code CONTENT_MARGIN_CELLS}. */
        public Integer contentMarginCells;
        public List<Integer> customColorOrder = new ArrayList<>();
        public Map<String, LocalizedChallengeContent> localized = new HashMap<>();
        public int orderIndex;
        /**
         * Optional semantic recognition hints (subject name + normalized regions). Used by engagement-reveal
         * painting order; absent metadata falls back to local image heuristics.
         */
        public RecognitionSettings recognition;
    }

    /** Artwork-specific recognition guidance for mystery-preserving paint order (P0-C). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RecognitionSettings {
        public String subject;
        public List<RecognitionRegion> regions = new ArrayList<>();
        /** Optional relative path under {@code res/} to a reusable analysis/regions JSON file. */
        public String analysisFile;
    }

    /**
     * A named region of the pixel grid. Coordinates are normalized 0..1 relative to grid width/height
     * ({@code x}/{@code y} = top-left, {@code w}/{@code h} = size). Importance is 0..100.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RecognitionRegion {
        public String name;
        public int importance = 50;
        public Double x;
        public Double y;
        public Double w;
        public Double h;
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
        public String name;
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

    /**
     * Where the uploaded illustration sits on the pixel grid: the crop taken from the source image (pixels) and the
     * rectangle it was contain-fitted into (grid cells, fractional). Lets the final reveal line the original up with
     * the pixel art exactly.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ArtworkPlacement {
        public int sourceWidth;
        public int sourceHeight;
        public int cropX;
        public int cropY;
        public int cropW;
        public int cropH;
        public double x;
        public double y;
        public double w;
        public double h;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FinalRevealSettings {
        /** {@code original} (uploaded illustration) or {@code pixelated} (processed grid). */
        public String imageSource = "original";
        public FinalRevealTransition transition = FinalRevealTransition.MAGICAL_REVEAL;
        public double transitionDurationSeconds = 1.0;
        public double displayDurationSeconds = 4.0;
        public boolean hidePalette = true;
        public boolean hideProgressBar = true;
        public boolean enlargeArtwork = true;
        public boolean sparkles = true;
        public boolean celebrationSound = true;
        public boolean confetti = true;
        /** Configurable reveal sequence (Requirement 6). */
        public boolean askFinalGuess = false;
        /** Optional like prompt with synchronized animated thumbs-up; disabled by default for young children. */
        public boolean likePromptEnabled = false;
        public boolean letsRevealEnabled = false;
        /** Finish every paintable cell, then run the countdown, instead of overlapping the last painted cells. */
        public boolean countdownAfterPaint = false;
        /** Use separate countdown-3/2/1 clips synchronized to visual digits when available. */
        public boolean separateCountdownClips = true;
        /** Natural breathing pause between reveal sequence beats (ms). */
        public int naturalPauseMs = 220;
        public Double celebrationDurationSeconds;
        public Double outroDurationSeconds;

        public boolean useOriginal() {
            return !"pixelated".equalsIgnoreCase(imageSource);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AudioSettings {
        public SoundType soundType = SoundType.BUBBLE_POP;
        /**
         * Recorded paint-hit pack under {@code audio/sfx/painting/} (e.g. {@code magical-pop} →
         * {@code magical-pop-01.mp3}…). When set, export mixes those files instead of procedural
         * {@link #soundType} for {@code CELL_PAINTED}.
         */
        public String paintingSfxPack;
        /** Optional multi-family painting sound variation pool (e.g. bubble-pop, jelly-pop, water-drop, paint-drop). */
        public List<String> paintingSfxPacks = new ArrayList<>();
        /** Avoid playing the exact same painting sound file twice in a row. */
        public boolean avoidConsecutivePaintingSounds = true;
        /** Subtle deterministic random pitch variation per paint hit (default ±6% = 0.06). */
        public double paintingPitchRandomVariation = 0.06;
        /** Subtle deterministic random volume variation per paint hit (default ±10% = 0.10). */
        public double paintingVolumeRandomVariation = 0.10;
        /** Absolute or resource-relative one-shot SFX files (see {@code audio/sfx/*.mp3}). */
        public String sfxQuizClueFile;
        public String sfxColorCompletionFile;
        public String sfxColorSelectionFile;
        public String sfxCountdownFile;
        public String sfxCelebrationFile;
        public String sfxFinalRevealFile;
        public String sfxConfettiFile;
        public String sfxTransitionFile;
        public double volume = 0.35;
        public double pitch = 1.0;
        /** Optional linear pitch rise across painting (added to {@link #pitch} from first → last cell). */
        public double pitchVariation = 0.0;
        public double volumeVariation = 0.10;
        public boolean muted = false;
        public double backgroundMusicVolume = 0.20;
        public String backgroundMusicAssetId;
        /** Absolute path of a local WAV/MP3 soundtrack; null = use {@link #backgroundMusicAssetId}. */
        public String backgroundMusicFile;
        public boolean backgroundMusicLoop = true;
        public double backgroundMusicFadeInSeconds = 0.4;
        public double backgroundMusicFadeOutSeconds = 0.6;
        public int throttleMs = 75;
        public boolean differentSoundsPerColor = false;
        /** Narration enabled flag (local recorded library, ElevenLabs cached assets, or local TTS). */
        public boolean narrationEnabled = false;
        public double narrationVolume = 1.0;
        /** {@code tts} = system speech; {@code local} = pre-recorded library; {@code elevenlabs} = cached ElevenLabs assets. */
        public String narrationSource = "tts";
        /** Absolute narration library root ({@code <root>/<locale>/...}); null = {@code <resources>/audio/narration}. */
        public String narrationLibraryDir;
        /** Folder for project clips ({@code clue-NN}, {@code answer}, {@code reveal}) inside each locale of the library. */
        public String narrationProjectKey;
        /** Recorded narration master the library clips were cut from (informational). */
        public String narrationMasterFile;
        /** Background music gain while narration plays (fraction of {@link #backgroundMusicVolume}; default 0.35 → 7% at 20% BGM). */
        public double narrationDuckLevel = 0.35;
        /** Painting/effect gain while narration plays (fraction of {@link #volume}; default 0.43 → ~15% at 35% paint). */
        public double narrationEffectsDuckLevel = 0.43;
        /** Smooth ducking attack / release ramps (ms). */
        public int duckAttackMs = 100;
        public int duckReleaseMs = 350;
        public boolean colorCompletionSound = false;
        public boolean colorSelectionSound = false;
        public double quizSoundVolume = 0.45;
        public double celebrationVolume = 0.55;
        public double countdownVolume = 0.55;
        public double finalRevealVolume = 0.65;
        public double confettiVolume = 0.55;
        public double transitionVolume = 0.50;
        public double colorSelectionVolume = 0.45;
        public double colorCompletionVolume = 0.55;
        /**
         * Optional seasonal SFX profile ({@code christmas}) used when one-shot files are missing —
         * falls back to original procedural Christmas cues without changing non-seasonal projects.
         */
        public String seasonalSfxProfile;
        /** Audio generation metadata (no API keys ever stored here). */
        public String audioGenerationProvider = "local";
        public boolean audioGenerationEnabled = false;
        public String audioGenerationMode = "local-only";
        public String elevenLabsNarrationModel;
        public String elevenLabsSfxModel;
        public Map<String, String> elevenLabsVoices = new HashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class QuizSettings {
        public boolean enabled = true;
        public String category = "Guess the Animal";
        public List<QuizClue> clues = new ArrayList<>();
        public int countdownSeconds = 1;
        public List<Integer> milestonePercents = new ArrayList<>(List.of(25, 50, 75));
        /** Clue i appears at this painted percentage; when set it replaces color-group clue timing and checkpoints. */
        public List<Integer> clueMilestonesPercent = new ArrayList<>();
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
        /** Spoken character-specific narration (separated from displayed text; may contain audio tags). */
        public List<String> narrationClues = new ArrayList<>();
        /** Complete localized reveal sentence, e.g. "[excited] It's a turtle!" / "[excited] É uma tartaruga!". */
        public String narrationReveal;
        public String narrationQuestion;
        public String narrationCongratulations;
        public String narrationOutro;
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
        /** 1-based clue number after which the subscribe CTA plays. 0 keeps the closing subscribe beat. */
        public int subscribeAfterClue = 0;
        /** 1-based clue number after which the like CTA plays. 0 keeps the early mid-paint like. */
        public int likeAfterClue = 0;
        /** End the video when confetti/celebration finishes, without a closing subscribe hold. */
        public boolean endAfterCelebration = false;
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
