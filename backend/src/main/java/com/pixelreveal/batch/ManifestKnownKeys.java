package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Whitelist of manifest keys the importer understands, plus a catalog of keys that are
 * accepted but have no effect yet (reported as warnings, never as hard errors).
 *
 * <p>Detection walks the raw {@link JsonNode} tree so unknown keys never fail Jackson parsing.
 * Config keys are written relative to a config object — the same relative paths apply to
 * {@code defaults}, each project and each {@code localizations.<lang>} override.
 */
public final class ManifestKnownKeys {
    private ManifestKnownKeys() {}

    public enum Kind { UNSUPPORTED, UNKNOWN }

    /** @param path display path, e.g. {@code projects[dinosaur].theme} */
    public record Finding(String path, Kind kind, String reason) {
        public String message() {
            return (kind == Kind.UNKNOWN ? "Unknown property " : "Unsupported property ") + path + " — " + reason;
        }
    }

    static final Set<String> ROOT_KEYS = Set.of(
            "schemaVersion", "manifestType", "name", "description", "baseDirectory", "outputRoot", "$schema");
    static final Set<String> ROOT_CONTAINERS = Set.of("defaults", "projects");

    static final Set<String> PROJECT_ONLY_KEYS = Set.of("id", "name", "imagePath", "outputDirectory");
    static final Set<String> LOCALIZATION_TEXT_KEYS = Set.of(
            "answer", "question", "clues", "congratulations", "outroMessage", "title", "narration");
    static final Set<String> LOCALIZATION_NARRATION_KEYS = Set.of(
            "question", "clues", "reveal", "congratulations", "outro");

    /** Config containers (objects whose children are checked). */
    static final Set<String> CONTAINERS = Set.of(
            "video", "animation", "palette", "quiz", "celebration", "engagement",
            "audio", "audio.soundtrack", "audio.painting", "audio.quiz", "audio.colorCompletion",
            "audio.colorSelection", "audio.countdown", "audio.celebration", "audio.finalReveal",
            "audio.confetti", "audio.transition", "audio.sfx", "audio.narration",
            "audio.generation", "audio.generation.voiceSettings", "audio.mixing",
            "export", "imageProcessing", "imageProcessing.grid",
            "finalReveal", "recognition");

    /** Config leaves that are applied, or whose built-in behaviour already matches (silent). */
    static final Set<String> LEAVES = Set.of(
            "languages", "audience", "category", "difficulty", "channelProfiles", "theme",
            "video.width", "video.height", "video.fps", "video.aspectRatio", "video.durationSeconds",
            "video.videoCodec", "video.audioCodec", "video.showDifficultyBadge",
            "animation.style", "animation.paintingOrder", "animation.randomSeed", "animation.unpaintedCellColor",
            "animation.hideNumberAfterPainting", "animation.hideGridAtFinalReveal",
            "animation.revealMode", "animation.revealBias", "animation.silhouetteHint",
            "palette.maxVisibleSwatches", "palette.highlightActiveColor", "palette.markCompletedColors",
            "quiz.enabled", "quiz.clueEveryCompletedColors", "quiz.cycleGenericMessagesWhenCluesExhausted",
            "quiz.countdownSeconds", "quiz.clueMilestonesPercent",
            "finalReveal.imageSource", "finalReveal.transition", "finalReveal.transitionDurationSeconds",
            "finalReveal.displayDurationSeconds", "finalReveal.hidePalette", "finalReveal.hideProgressBar",
            "finalReveal.enlargeArtwork", "finalReveal.sparkles", "finalReveal.celebrationSound",
            "finalReveal.askFinalGuess", "finalReveal.likePromptEnabled", "finalReveal.letsRevealEnabled",
            "finalReveal.countdownAfterPaint",
            "finalReveal.separateCountdownClips", "finalReveal.naturalPauseMs",
            "finalReveal.celebrationDurationSeconds", "finalReveal.outroDurationSeconds",
            "celebration.enabled", "celebration.confetti", "celebration.hidePalette", "celebration.enlargeArtwork",
            "engagement.enabled", "engagement.allowCommentRequests", "engagement.likePromptEnabled",
            "engagement.subscribeAfterClue", "engagement.likeAfterClue", "engagement.endAfterCelebration",
            "audio.soundtrack.enabled", "audio.soundtrack.volume", "audio.soundtrack.loop",
            "audio.soundtrack.fadeInSeconds", "audio.soundtrack.fadeOutSeconds",
            "audio.soundtrack.filePath", "audio.soundtrack.source",
            "audio.painting.sound", "audio.painting.variations", "audio.painting.volume",
            "audio.painting.pitchVariation", "audio.painting.pitchVariationPercent",
            "audio.painting.volumeVariationPercent", "audio.painting.throttleOverlappingEvents",
            "audio.painting.throttleMs", "audio.painting.avoidConsecutiveRepeats", "audio.painting.filePath",
            "audio.quiz.sound", "audio.quiz.volume", "audio.quiz.filePath",
            "audio.colorCompletion.sound", "audio.colorCompletion.enabled", "audio.colorCompletion.filePath", "audio.colorCompletion.volume",
            "audio.colorSelection.sound", "audio.colorSelection.enabled", "audio.colorSelection.filePath", "audio.colorSelection.volume",
            "audio.countdown.sound", "audio.countdown.filePath", "audio.countdown.volume",
            "audio.celebration.sound", "audio.celebration.volume", "audio.celebration.filePath",
            "audio.finalReveal.sound", "audio.finalReveal.filePath", "audio.finalReveal.volume",
            "audio.confetti.sound", "audio.confetti.filePath", "audio.confetti.volume",
            "audio.transition.sound", "audio.transition.filePath", "audio.transition.volume",
            "audio.sfx.painting", "audio.sfx.bubblePop", "audio.sfx.jellyPop", "audio.sfx.magicalPop",
            "audio.sfx.paintDrop", "audio.sfx.waterDrop", "audio.sfx.quizClue", "audio.sfx.colorCompletion",
            "audio.sfx.colorSelection", "audio.sfx.countdown", "audio.sfx.celebration", "audio.sfx.finalReveal",
            "audio.sfx.confetti", "audio.sfx.transition",
            "audio.narration.enabled", "audio.narration.source",
            "audio.narration.libraryPath", "audio.narration.projectKey", "audio.narration.volume",
            "audio.narration.filePath", "audio.narration.duckMusicTo", "audio.narration.duckEffectsTo",
            "audio.narration.commonVariations", "audio.narration.provider", "audio.narration.modelId",
            "audio.narration.voices",
            "audio.generation.provider", "audio.generation.enabled", "audio.generation.mode",
            "audio.generation.generateMissingOnly", "audio.generation.cacheLocalAssets",
            "audio.generation.maxRequests", "audio.generation.narrationModel", "audio.generation.sfxModel",
            "audio.generation.voices",
            "audio.generation.voiceSettings.stability", "audio.generation.voiceSettings.similarityBoost",
            "audio.generation.voiceSettings.style", "audio.generation.voiceSettings.useSpeakerBoost",
            "audio.mixing.narrationVolume", "audio.mixing.musicVolume", "audio.mixing.musicDuringNarration",
            "audio.mixing.paintingVolume", "audio.mixing.paintingDuringNarration",
            "audio.mixing.quizVolume", "audio.mixing.celebrationVolume",
            "audio.mixing.duckAttackMs", "audio.mixing.duckReleaseMs",
            "audio.preventClipping",
            "export.video", "export.thumbnail", "export.publishingMetadata", "export.contactSheet",
            "export.filenamePattern", "export.overwriteExisting",
            "imageProcessing.maxColors", "imageProcessing.grid.columns", "imageProcessing.grid.rows",
            "imageProcessing.preserveAspectRatio", "imageProcessing.dithering", "imageProcessing.contentMarginCells",
            "recognition.subject", "recognition.analysisFile", "recognition.regions");

    /** Recognised but not (fully) implemented — reported as warnings. */
    static final Map<String, String> UNSUPPORTED = Map.ofEntries(
            Map.entry("video.finalRevealSeconds", "reveal pacing is built into the timeline generator; value ignored"),
            Map.entry("video.outroSeconds", "outro pacing is built into the timeline generator; value ignored"),
            Map.entry("animation.revealStrategy", "reveal strategy is not configurable yet; built-in order is used"),
            Map.entry("animation.startPaintingWithinSeconds", "painting start follows the built-in timeline pacing"),
            Map.entry("palette.showColorNames", "palette swatches show numbers only"),
            Map.entry("celebration.stars", "only one celebration effect is rendered at a time (confetti preferred)"),
            Map.entry("engagement.requireEngagementForAnswer", "not modelled; the answer is always shown"),
            Map.entry("audio.soundtrack.style", "music is not generated from a style; audio.soundtrack.filePath or the built-in music is used"),
            Map.entry("audio.soundtrack.bpm", "music tempo is not adjustable; audio.soundtrack.filePath or the built-in music is used"),
            Map.entry("imageProcessing.colorCountAlternatives", "optional preset only; maxColors is used"),
            Map.entry("imageProcessing.higherQualityGrid", "optional preset only; imageProcessing.grid is used"),
            Map.entry("imageProcessing.preserveBlackOutlines", "outline handling is built into the quantizer"));

    /**
     * Collect every unsupported/unknown property path in a manifest tree (all findings are warnings).
     * Project elements are labelled {@code projects[<id>]}.
     */
    public static List<Finding> collectUnsupported(JsonNode root) {
        List<Finding> out = new ArrayList<>();
        if (root == null || !root.isObject()) return out;
        for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); ) {
            var e = it.next();
            String key = e.getKey();
            if (ROOT_KEYS.contains(key)) continue;
            if (key.equals("defaults")) {
                walkConfig(e.getValue(), "defaults", "", out);
            } else if (key.equals("projects")) {
                if (e.getValue().isArray()) {
                    int i = 0;
                    for (JsonNode project : e.getValue()) {
                        String label = "projects[" + (project.hasNonNull("id") ? project.get("id").asText() : i) + "]";
                        walkProject(project, label, out);
                        i++;
                    }
                }
            } else {
                out.add(new Finding(key, Kind.UNKNOWN, "not part of schemaVersion 1"));
            }
        }
        return out;
    }

    public static List<String> collectUnsupportedPaths(JsonNode root) {
        return collectUnsupported(root).stream().map(Finding::path).toList();
    }

    private static void walkProject(JsonNode project, String label, List<Finding> out) {
        if (project == null || !project.isObject()) return;
        for (Iterator<Map.Entry<String, JsonNode>> it = project.fields(); it.hasNext(); ) {
            var e = it.next();
            String key = e.getKey();
            if (PROJECT_ONLY_KEYS.contains(key)) continue;
            if (key.equals("localizations")) {
                if (!e.getValue().isObject()) continue;
                for (Iterator<Map.Entry<String, JsonNode>> lit = e.getValue().fields(); lit.hasNext(); ) {
                    var le = lit.next();
                    walkLocalization(le.getValue(), label + ".localizations." + le.getKey(), out);
                }
                continue;
            }
            checkConfigKey(key, key, e.getValue(), label, out);
        }
    }

    private static void walkLocalization(JsonNode loc, String label, List<Finding> out) {
        if (loc == null || !loc.isObject()) return;
        for (Iterator<Map.Entry<String, JsonNode>> it = loc.fields(); it.hasNext(); ) {
            var e = it.next();
            if ("narration".equals(e.getKey()) && e.getValue().isObject()) {
                for (Iterator<Map.Entry<String, JsonNode>> nit = e.getValue().fields(); nit.hasNext(); ) {
                    var ne = nit.next();
                    if (!LOCALIZATION_NARRATION_KEYS.contains(ne.getKey())) {
                        out.add(new Finding(label + ".narration." + ne.getKey(), Kind.UNKNOWN, "not a recognised narration field"));
                    }
                }
                continue;
            }
            if (LOCALIZATION_TEXT_KEYS.contains(e.getKey())) continue;
            checkConfigKey(e.getKey(), e.getKey(), e.getValue(), label, out);
        }
    }

    private static void walkConfig(JsonNode node, String display, String rel, List<Finding> out) {
        if (node == null || !node.isObject()) return;
        for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
            var e = it.next();
            String r = rel.isEmpty() ? e.getKey() : rel + "." + e.getKey();
            checkConfigKey(r, e.getKey(), e.getValue(), display, out);
        }
    }

    /** @param rel path relative to the config object; @param display path of the parent for messages */
    private static void checkConfigKey(String rel, String key, JsonNode value, String display, List<Finding> out) {
        String shown = display + "." + key;
        String reason = UNSUPPORTED.get(rel);
        if (reason != null) {
            out.add(new Finding(shown, Kind.UNSUPPORTED, reason));
            return;
        }
        if (LEAVES.contains(rel)) return;
        if (CONTAINERS.contains(rel)) {
            walkConfig(value, shown, rel, out);
            return;
        }
        out.add(new Finding(shown, Kind.UNKNOWN, "not a recognised setting"));
    }
}
