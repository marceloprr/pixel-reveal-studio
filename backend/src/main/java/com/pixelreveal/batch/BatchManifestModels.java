package com.pixelreveal.batch;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Jackson DTOs for {@code pixel-reveal-batch.json} (schemaVersion 1).
 *
 * <p>Parsing is deliberately lenient ({@code ignoreUnknown = true}); unsupported / unknown keys are
 * detected separately by walking the JSON tree against {@link ManifestKnownKeys}. Scalars are boxed so
 * "absent" can be told apart from "false/0" after {@link ConfigMergeUtil} merging.
 */
public final class BatchManifestModels {
    private BatchManifestModels() {}

    public static final int SCHEMA_VERSION = 1;
    public static final String MANIFEST_TYPE = "pixel-reveal-batch";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BatchManifest {
        public Integer schemaVersion;
        public String manifestType;
        public String name;
        public String description;
        public String baseDirectory;
        public String outputRoot;
        public ProjectConfig defaults;
        public List<ManifestProject> projects;
    }

    /** Shared by manifest defaults, per-project config and (merged) per-language config. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProjectConfig {
        public List<String> languages;
        public String audience;
        public VideoConfig video;
        public AnimationConfig animation;
        public PaletteConfig palette;
        public QuizConfig quiz;
        public CelebrationConfig celebration;
        public EngagementConfig engagement;
        public AudioConfig audio;
        public Map<String, String> channelProfiles;
        public ExportConfig export;
        public ImageProcessingConfig imageProcessing;
        public FinalRevealConfig finalReveal;
        /** Optional semantic recognition regions for engagement-reveal (P0-C). */
        public RecognitionConfig recognition;
        public String theme;
        public String category;
        public String difficulty;
        // Language-level text (project.localizations.<lang>.*)
        public String answer;
        public String question;
        public List<String> clues;
        public String congratulations;
        public String outroMessage;
        public String title;
        /** Spoken character-specific narration separated from displayed text (Requirement 5). */
        public LocalizedNarrationConfig narration;
    }

    /** Spoken lines for a character in one locale (may include expressive ElevenLabs audio tags). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LocalizedNarrationConfig {
        public String question;
        public List<String> clues;
        /** Complete localized reveal sentence, e.g. "[excited] It's a turtle!" / "[excited] É uma tartaruga!". */
        public String reveal;
        public String congratulations;
        public String outro;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ManifestProject extends ProjectConfig {
        public String id;
        public String name;
        public String imagePath;
        public String outputDirectory;
        public Map<String, ProjectConfig> localizations = new LinkedHashMap<>();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class VideoConfig {
        public Integer width;
        public Integer height;
        public Integer fps;
        public String aspectRatio;
        public String videoCodec;
        public String audioCodec;
        public Integer durationSeconds;
        public Double finalRevealSeconds;
        public Double outroSeconds;
        /** Difficulty badge in the header; defaults to on when a difficulty preset is active. */
        public Boolean showDifficultyBadge;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AnimationConfig {
        public String style;
        public String paintingOrder;
        public String revealStrategy;
        public Double startPaintingWithinSeconds;
        public Long randomSeed;
        public String unpaintedCellColor;
        public Boolean hideNumberAfterPainting;
        public Boolean hideGridAtFinalReveal;
        /** {@code color-by-number}, {@code hidden-grid} or {@code mystery-reveal}. */
        public String revealMode;
        /** {@code features-early}, {@code balanced} or {@code features-late} (engagement-reveal order). */
        public String revealBias;
        /** 0..1 tint of each unpainted cell's final color in color-by-number mode. */
        public Double silhouetteHint;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RecognitionConfig {
        public String subject;
        /** Relative path under {@code res/} to a regions JSON file (optional). */
        public String analysisFile;
        public List<RecognitionRegionConfig> regions;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RecognitionRegionConfig {
        public String name;
        public Integer importance;
        /** Normalized 0..1 grid coordinates (top-left + size). */
        public Double x;
        public Double y;
        public Double w;
        public Double h;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class FinalRevealConfig {
        /** {@code original} or {@code pixelated}. */
        public String imageSource;
        /** {@code instant}, {@code crossfade} or {@code magical-reveal}. */
        public String transition;
        public Double transitionDurationSeconds;
        public Double displayDurationSeconds;
        public Boolean hidePalette;
        public Boolean hideProgressBar;
        public Boolean enlargeArtwork;
        public Boolean sparkles;
        public Boolean celebrationSound;
        /** Configurable final reveal sequence (Requirement 6). */
        public Boolean askFinalGuess;
        public Boolean likePromptEnabled;
        public Boolean letsRevealEnabled;
        public Boolean countdownAfterPaint;
        public Boolean separateCountdownClips;
        public Integer naturalPauseMs;
        public Double celebrationDurationSeconds;
        public Double outroDurationSeconds;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PaletteConfig {
        public Integer maxVisibleSwatches;
        public Boolean showColorNames;
        public Boolean highlightActiveColor;
        public Boolean markCompletedColors;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class QuizConfig {
        public Boolean enabled;
        public Integer clueEveryCompletedColors;
        public Boolean cycleGenericMessagesWhenCluesExhausted;
        public Integer countdownSeconds;
        /** Clue i appears when this share of the cells is painted (1..99, strictly increasing). */
        public List<Integer> clueMilestonesPercent;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CelebrationConfig {
        public Boolean enabled;
        public Boolean confetti;
        public Boolean stars;
        public Boolean hidePalette;
        public Boolean enlargeArtwork;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class EngagementConfig {
        public Boolean enabled;
        public Boolean allowCommentRequests;
        public Boolean requireEngagementForAnswer;
        /** Optional like prompt ("Like this video if you got it right!"); disabled by default for kids. */
        public Boolean likePromptEnabled;
        /** 1-based clue number after which the subscribe CTA plays. 0 keeps the closing subscribe beat. */
        public Integer subscribeAfterClue;
        /** 1-based clue number after which the like CTA plays. 0 keeps the early mid-paint like. */
        public Integer likeAfterClue;
        /** End the video when confetti/celebration finishes. */
        public Boolean endAfterCelebration;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AudioConfig {
        public SoundtrackConfig soundtrack;
        public SoundConfig painting;
        public SoundConfig quiz;
        public SoundConfig colorCompletion;
        public SoundConfig colorSelection;
        public SoundConfig countdown;
        public SoundConfig celebration;
        public SoundConfig finalReveal;
        public SoundConfig confetti;
        public SoundConfig transition;
        /** Explicit map of every local SFX role → pack name or file under {@code audio/sfx/}. */
        public SfxConfig sfx;
        public NarrationConfig narration;
        /** ElevenLabs / local audio asset generation settings (never stores API keys). */
        public AudioGenerationConfig generation;
        /** Audio mixing levels and smooth ducking settings (Requirement 10). */
        public AudioMixingConfig mixing;
        public Boolean preventClipping;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AudioGenerationConfig {
        /** {@code local} or {@code elevenlabs}. */
        public String provider;
        public Boolean enabled;
        /** {@code local-only}, {@code manual}, or {@code auto-missing}. */
        public String mode;
        public Boolean generateMissingOnly;
        public Boolean cacheLocalAssets;
        public Integer maxRequests;
        public String narrationModel;
        public String sfxModel;
        /** Map of locale (e.g. {@code en-US}, {@code pt-BR}) → ElevenLabs voice ID. */
        public Map<String, String> voices;
        public VoiceSettingsConfig voiceSettings;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class VoiceSettingsConfig {
        public Double stability;
        public Double similarityBoost;
        public Double style;
        public Boolean useSpeakerBoost;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AudioMixingConfig {
        public Double narrationVolume;
        public Double musicVolume;
        public Double musicDuringNarration;
        public Double paintingVolume;
        public Double paintingDuringNarration;
        public Double quizVolume;
        public Double celebrationVolume;
        public Integer duckAttackMs;
        public Integer duckReleaseMs;
    }

    /**
     * Local SFX catalog. Pack names resolve under {@code audio/sfx/painting/<name>-NN.*};
     * file paths are relative to the resource root.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class SfxConfig {
        public String painting;
        public String bubblePop;
        public String jellyPop;
        public String magicalPop;
        public String paintDrop;
        public String waterDrop;
        public String quizClue;
        public String colorCompletion;
        public String colorSelection;
        public String countdown;
        public String celebration;
        public String finalReveal;
        public String confetti;
        public String transition;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class SoundtrackConfig {
        public Boolean enabled;
        public String style;
        public Integer bpm;
        public Double volume;
        public Boolean loop;
        public Double fadeInSeconds;
        public Double fadeOutSeconds;
        public String source;
        public String filePath;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class SoundConfig {
        public String sound;
        /** Optional list of painting sound packs to vary across (e.g. ["bubble-pop", "jelly-pop", "water-drop", "paint-drop"]). */
        public List<String> variations;
        /** Local file under the resource root, e.g. {@code audio/sfx/quiz-clue.mp3}. */
        public String filePath;
        public Double volume;
        public Boolean pitchVariation;
        /** Subtle random pitch variation percent (e.g. 6.0 for ±6%). */
        public Double pitchVariationPercent;
        /** Subtle random volume variation percent (e.g. 10.0 for ±10%). */
        public Double volumeVariationPercent;
        public Boolean throttleOverlappingEvents;
        public Integer throttleMs;
        public Boolean avoidConsecutiveRepeats;
        public Boolean enabled;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class NarrationConfig {
        public Boolean enabled;
        /** {@code local} (pre-recorded library), {@code elevenlabs} (cached ElevenLabs assets), or {@code tts}. */
        public String source;
        /** Library root relative to baseDirectory, containing {@code <locale>/common} and {@code <locale>/<projectKey>}. */
        public String libraryPath;
        /** Library folder for project clips; defaults to the project id. */
        public String projectKey;
        public Double volume;
        /**
         * Recorded master the library clips are cut from (relative to baseDirectory; may contain {@code {locale}}).
         * Validated and used to refresh stale clips on import.
         */
        public String filePath;
        /** Music level while narration plays (0..1 of the soundtrack volume). */
        public Double duckMusicTo;
        /** Painting/effects level while narration plays (0..1). */
        public Double duckEffectsTo;
        /** Optional common narration variation selection enabled flag. */
        public Boolean commonVariations;
        public String provider;
        public String modelId;
        public Map<String, String> voices;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ExportConfig {
        public Boolean video;
        public Boolean thumbnail;
        public Boolean publishingMetadata;
        public Boolean contactSheet;
        public String filenamePattern;
        public Boolean overwriteExisting;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ImageProcessingConfig {
        public Integer maxColors;
        public GridConfig grid;
        public Boolean preserveAspectRatio;
        public Boolean preserveBlackOutlines;
        public Boolean dithering;
        /** Paper border (cells) around the subject; default 3, or 1 for reveal-mode projects. */
        public Integer contentMarginCells;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class GridConfig {
        public Integer columns;
        public Integer rows;
    }
}
