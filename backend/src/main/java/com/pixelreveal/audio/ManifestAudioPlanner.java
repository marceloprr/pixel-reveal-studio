package com.pixelreveal.audio;

import com.pixelreveal.audio.AudioAssetManager.AudioReadinessReport;
import com.pixelreveal.audio.AudioAssetManager.Category;
import com.pixelreveal.audio.AudioAssetManager.GenerationMode;
import com.pixelreveal.audio.AudioAssetManager.GenerationResult;
import com.pixelreveal.audio.AudioAssetManager.PlannedAsset;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedBatchProject;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedManifest;
import com.pixelreveal.batch.BatchManifestModels.AudioConfig;
import com.pixelreveal.batch.BatchManifestModels.AudioGenerationConfig;
import com.pixelreveal.batch.BatchManifestModels.VoiceSettingsConfig;
import com.pixelreveal.elevenlabs.ElevenLabsClient.VoiceSettings;
import com.pixelreveal.narration.NarrationCatalog;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationTextUtil;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.FinalRevealSettings;
import com.pixelreveal.project.model.ProjectModels.LocalizedChallengeContent;
import com.pixelreveal.project.model.ProjectModels.QuizClue;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Plans and inspects all audio assets required by a {@link ResolvedManifest}, deduplicating
 * shared common and character-specific assets across difficulty levels, and executes generation
 * strictly when enabled and confirmed.
 */
@Service
public class ManifestAudioPlanner {
    private final AudioAssetManager assetManager;

    public ManifestAudioPlanner(AudioAssetManager assetManager) {
        this.assetManager = assetManager;
    }

    /** Per-project + per-locale readiness summary for the batch dashboard queue. */
    public record VideoAudioStatus(String projectId, String language, boolean ready, int missingCount, int outdatedCount) {}

    public record ManifestPlan(AudioReadinessReport report, List<PlannedAsset> allPlanned,
                               Map<String, VideoAudioStatus> perVideo) {}

    public ManifestPlan plan(ResolvedManifest manifest) {
        AudioReadinessReport report = new AudioReadinessReport();
        report.apiKeyConfigured = assetManager.isApiKeyConfigured();
        report.maxRequestsLimit = assetManager.elevenLabsProperties().effectiveMaxRequestsPerBatch();

        Map<String, PlannedAsset> unique = new LinkedHashMap<>();
        Map<String, List<String>> videoAssetKeys = new LinkedHashMap<>();

        String provider = "local";
        GenerationMode mode = GenerationMode.LOCAL_ONLY;
        boolean elevenLabsEnabled = false;

        for (ResolvedBatchProject rp : manifest.projects) {
            if (rp.project == null || rp.project.challenges.isEmpty()) continue;
            Challenge ch = rp.project.challenges.getFirst();
            AudioSettings audio = ch.audio;
            AudioConfig rawAudio = rp.config != null ? rp.config.audio : null;
            AudioGenerationConfig gen = rawAudio != null ? rawAudio.generation : null;

            if (gen != null) {
                if (gen.provider != null && !gen.provider.isBlank()) provider = gen.provider.trim().toLowerCase();
                if (Boolean.TRUE.equals(gen.enabled) || "elevenlabs".equalsIgnoreCase(audio.narrationSource)) {
                    elevenLabsEnabled = true;
                }
                if (gen.mode != null) {
                    mode = GenerationMode.parse(gen.mode, mode);
                } else if (Boolean.TRUE.equals(gen.enabled)) {
                    mode = GenerationMode.AUTO_MISSING;
                }
                if (gen.maxRequests != null && gen.maxRequests > 0) {
                    report.maxRequestsLimit = gen.maxRequests;
                }
            } else if ("elevenlabs".equalsIgnoreCase(audio.narrationSource)) {
                provider = "elevenlabs";
                elevenLabsEnabled = true;
                mode = GenerationMode.AUTO_MISSING;
            }

            VoiceSettings vs = toVoiceSettings(gen != null ? gen.voiceSettings : null);
            String ttsModel = assetManager.elevenLabsProperties().effectiveTtsModel(audio.elevenLabsNarrationModel);

            for (String lang : rp.languages) {
                String videoKey = rp.id + "|" + lang;
                List<String> keysForVideo = videoAssetKeys.computeIfAbsent(videoKey, k -> new ArrayList<>());
                if (!audio.narrationEnabled || !NarrationLibrary.usesLocal(audio)) continue;

                String voiceId = resolveVoice(audio, lang);
                String charKey = audio.narrationProjectKey != null ? audio.narrationProjectKey : rp.id;
                LocalizedChallengeContent lc = ch.localized.get(lang);
                FinalRevealSettings fr = ch.finalReveal;

                // Common cues used by this video
                addCommon(unique, keysForVideo, lang, NarrationCatalog.QUESTION,
                        firstNonBlank(lc != null ? lc.narrationQuestion : null,
                                lc != null ? lc.question : null,
                                NarrationCatalog.commonPhrase(lang, NarrationCatalog.QUESTION)),
                        voiceId, ttsModel, vs, elevenLabsEnabled);

                if (fr != null && fr.askFinalGuess) {
                    addCommon(unique, keysForVideo, lang, NarrationCatalog.FINAL_GUESS,
                            NarrationCatalog.commonPhrase(lang, NarrationCatalog.FINAL_GUESS),
                            voiceId, ttsModel, vs, elevenLabsEnabled);
                }
                if (fr != null && fr.likePromptEnabled) {
                    addCommon(unique, keysForVideo, lang, NarrationCatalog.LIKE_IF_RIGHT,
                            NarrationCatalog.commonPhrase(lang, NarrationCatalog.LIKE_IF_RIGHT),
                            voiceId, ttsModel, vs, elevenLabsEnabled);
                }
                if (fr != null && fr.letsRevealEnabled) {
                    addCommon(unique, keysForVideo, lang, NarrationCatalog.LETS_REVEAL,
                            NarrationCatalog.commonPhrase(lang, NarrationCatalog.LETS_REVEAL),
                            voiceId, ttsModel, vs, elevenLabsEnabled);
                }
                if (ch.quiz.enabled) {
                    if (fr != null && fr.separateCountdownClips && hasAnyCountdownDigitOrElevenLabs(lang, elevenLabsEnabled)) {
                        for (int d = 3; d >= 1; d--) {
                            String cue = NarrationCatalog.countdownDigitCue(d);
                            addCommon(unique, keysForVideo, lang, cue,
                                    NarrationCatalog.commonPhrase(lang, cue),
                                    voiceId, ttsModel, vs, elevenLabsEnabled);
                        }
                    } else {
                        addCommon(unique, keysForVideo, lang, NarrationCatalog.COUNTDOWN,
                                "3, 2, 1!", voiceId, ttsModel, vs, elevenLabsEnabled);
                    }
                }
                addCommon(unique, keysForVideo, lang, NarrationCatalog.CONGRATULATIONS,
                        firstNonBlank(lc != null ? lc.narrationCongratulations : null,
                                lc != null ? lc.congratulations : null,
                                NarrationCatalog.commonPhrase(lang, NarrationCatalog.GREAT_JOB)),
                        voiceId, ttsModel, vs, elevenLabsEnabled);

                // Character-specific clues (shared across easy/medium/hard via charKey!)
                int clueCount = ch.quiz.clueMilestonesPercent != null && !ch.quiz.clueMilestonesPercent.isEmpty()
                        ? Math.min(ch.quiz.clues.size(), ch.quiz.clueMilestonesPercent.size())
                        : ch.quiz.clues.size();
                for (int i = 0; i < clueCount; i++) {
                    QuizClue clue = ch.quiz.clues.get(i);
                    String spoken = (lc != null && lc.narrationClues != null && i < lc.narrationClues.size()
                            && lc.narrationClues.get(i) != null && !lc.narrationClues.get(i).isBlank())
                            ? lc.narrationClues.get(i)
                            : (clue.text != null ? clue.text.get(lang) : null);
                    if (spoken == null || spoken.isBlank()) continue;
                    String cue = NarrationCatalog.clueCue(i + 1);
                    addCharacter(unique, keysForVideo, lang, charKey, cue, spoken, voiceId, ttsModel, vs, elevenLabsEnabled);
                }

                // Character-specific reveal sentence (or legacy answer clip when no separate reveal exists)
                String revealText = lc != null && lc.narrationReveal != null && !lc.narrationReveal.isBlank()
                        ? lc.narrationReveal : (lc != null ? lc.answer : null);
                if (revealText != null && !revealText.isBlank()) {
                    String revealRel = "narration/" + lang + "/" + charKey + "/reveal.wav";
                    String answerRel = "narration/" + lang + "/" + charKey + "/answer.wav";
                    boolean hasExplicitReveal = lc != null && lc.narrationReveal != null && !lc.narrationReveal.isBlank();
                    String targetCue;
                    if (hasExplicitReveal) {
                        // Reuse existing reveal.wav if present, OR if local-only and answer.wav exists, reuse answer.wav
                        String revealStatus = assetManager.evaluateAssetStatus(revealRel, null, false);
                        String answerStatus = assetManager.evaluateAssetStatus(answerRel, null, false);
                        if (!elevenLabsEnabled && !"REUSE".equals(revealStatus) && "REUSE".equals(answerStatus)) {
                            targetCue = NarrationCatalog.ANSWER;
                        } else {
                            targetCue = NarrationCatalog.REVEAL;
                        }
                    } else {
                        targetCue = NarrationCatalog.ANSWER;
                    }
                    addCharacter(unique, keysForVideo, lang, charKey, targetCue, revealText, voiceId, ttsModel, vs, elevenLabsEnabled);
                }
            }
        }

        report.provider = provider;
        report.mode = mode.name().toLowerCase().replace('_', '-');
        List<PlannedAsset> all = new ArrayList<>(unique.values());
        report.totalAssets = all.size();
        for (PlannedAsset a : all) {
            switch (a.status()) {
                case "REUSE" -> report.existingCount++;
                case "MISSING" -> {
                    report.missingCount++;
                    report.missingAssets.add(a);
                }
                case "OUTDATED" -> {
                    report.outdatedCount++;
                    report.outdatedAssets.add(a);
                }
            }
        }
        int needed = report.missingCount + report.outdatedCount;
        report.estimatedApiRequests = elevenLabsEnabled ? Math.min(needed, report.maxRequestsLimit) : 0;
        int chars = 0;
        for (PlannedAsset a : report.missingAssets) chars += lengthOf(a.textOrPrompt(), a.modelId());
        for (PlannedAsset a : report.outdatedAssets) chars += lengthOf(a.textOrPrompt(), a.modelId());
        report.estimatedCharacters = elevenLabsEnabled ? chars : 0;
        report.ready = needed == 0;

        if (needed == 0) {
            report.costEstimateNote = "All audio assets are cached locally (0 ElevenLabs API calls required).";
        } else if (!elevenLabsEnabled || mode == GenerationMode.LOCAL_ONLY) {
            report.costEstimateNote = needed + " optional narration clip(s) missing; local-only mode will not call ElevenLabs.";
        } else if (!report.apiKeyConfigured) {
            report.costEstimateNote = needed + " asset(s) missing (~" + chars
                    + " chars), but ELEVENLABS_API_KEY is not set. Existing local assets will still be reused.";
            report.warnings.add("ELEVENLABS_API_KEY is not configured; missing assets cannot be generated via ElevenLabs.");
        } else {
            report.costEstimateNote = report.estimatedApiRequests + " ElevenLabs request(s), ~"
                    + report.estimatedCharacters + " characters. Exact billing depends on your ElevenLabs plan.";
        }

        Map<String, VideoAudioStatus> perVideo = new LinkedHashMap<>();
        for (var e : videoAssetKeys.entrySet()) {
            String[] parts = e.getKey().split("\\|", 2);
            int miss = 0;
            int out = 0;
            for (String rel : e.getValue()) {
                PlannedAsset pa = unique.get(rel);
                if (pa == null) continue;
                if ("MISSING".equals(pa.status())) miss++;
                else if ("OUTDATED".equals(pa.status())) out++;
            }
            perVideo.put(e.getKey(), new VideoAudioStatus(parts[0], parts[1], miss == 0 && out == 0, miss, out));
        }
        return new ManifestPlan(report, all, perVideo);
    }

    /** Generate missing/outdated planned assets for a manifest (deduplicated across difficulty levels). */
    public GenerationResult generateMissing(ResolvedManifest manifest, boolean forceRegenerate, Consumer<String> logger) {
        ManifestPlan plan = plan(manifest);
        return assetManager.generatePlannedAssets(plan.allPlanned(), forceRegenerate,
                plan.report().maxRequestsLimit, logger);
    }

    private boolean hasAnyCountdownDigitOrElevenLabs(String lang, boolean elevenLabsEnabled) {
        if (elevenLabsEnabled) return true;
        String c3 = "narration/" + lang + "/common/countdown-3.wav";
        return "REUSE".equals(assetManager.evaluateAssetStatus(c3, null, false));
    }

    private void addCommon(Map<String, PlannedAsset> unique, List<String> videoKeys, String locale, String cue,
                           String text, String voiceId, String modelId, VoiceSettings vs, boolean elevenLabsEnabled) {
        if (text == null || text.isBlank()) return;
        String rel = "narration/" + locale + "/common/" + cue + ".wav";
        videoKeys.add(rel);
        unique.computeIfAbsent(rel, k -> {
            String hash = AudioAssetManager.computeSettingsHash("tts", text, locale, voiceId, modelId, vs, null, null, false);
            String status = assetManager.evaluateAssetStatus(rel, hash, elevenLabsEnabled);
            return new PlannedAsset(rel, Category.COMMON_NARRATION, locale, cue, null,
                    text, voiceId, modelId, vs, null, null, false, hash, status);
        });
    }

    private void addCharacter(Map<String, PlannedAsset> unique, List<String> videoKeys, String locale,
                              String characterKey, String cue, String text, String voiceId, String modelId,
                              VoiceSettings vs, boolean elevenLabsEnabled) {
        if (text == null || text.isBlank()) return;
        String rel = "narration/" + locale + "/" + characterKey + "/" + cue + ".wav";
        videoKeys.add(rel);
        unique.computeIfAbsent(rel, k -> {
            String hash = AudioAssetManager.computeSettingsHash("tts", text, locale, voiceId, modelId, vs, null, null, false);
            String status = assetManager.evaluateAssetStatus(rel, hash, elevenLabsEnabled);
            return new PlannedAsset(rel, Category.CHARACTER_NARRATION, locale, cue, characterKey,
                    text, voiceId, modelId, vs, null, null, false, hash, status);
        });
    }

    private String resolveVoice(AudioSettings audio, String locale) {
        if (audio != null && audio.elevenLabsVoices != null) {
            String v = audio.elevenLabsVoices.get(locale);
            if (v != null && !v.isBlank()) return v.trim();
        }
        return assetManager.elevenLabsProperties().defaultVoiceFor(locale);
    }

    private static VoiceSettings toVoiceSettings(VoiceSettingsConfig cfg) {
        if (cfg == null) return VoiceSettings.defaults();
        return new VoiceSettings(
                cfg.stability != null ? cfg.stability : 0.5,
                cfg.similarityBoost != null ? cfg.similarityBoost : 0.75,
                cfg.style != null ? cfg.style : 0.0,
                cfg.useSpeakerBoost != null ? cfg.useSpeakerBoost : true
        );
    }

    private static int lengthOf(String text, String modelId) {
        if (text == null) return 0;
        return NarrationTextUtil.prepareForTts(text, modelId).length();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }
}
