package com.pixelreveal.audio;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.elevenlabs.ElevenLabsClient;
import com.pixelreveal.elevenlabs.ElevenLabsClient.AudioResult;
import com.pixelreveal.elevenlabs.ElevenLabsClient.SfxRequest;
import com.pixelreveal.elevenlabs.ElevenLabsClient.TtsRequest;
import com.pixelreveal.elevenlabs.ElevenLabsClient.VoiceSettings;
import com.pixelreveal.elevenlabs.ElevenLabsProperties;
import com.pixelreveal.narration.NarrationCatalog;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationPhraseMap;
import com.pixelreveal.narration.NarrationTextUtil;
import com.pixelreveal.rendering.FfmpegService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Centralized audio asset manager separating ElevenLabs audio generation from video rendering.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Existing local assets under {@code res/audio/{music,narration,sfx}} are preserved and reused
 *       without needing {@code ELEVENLABS_API_KEY}.</li>
 *   <li>Content/settings hashing detects outdated generated assets when text, prompt, voice ID,
 *       model ID or generation settings change.</li>
 *   <li>Every generated audio asset is validated via FFprobe before being committed atomically.</li>
 *   <li>Concurrent or repeated requests for the same asset/hash are deduplicated.</li>
 *   <li>Only approved assets are automatically used during rendering.</li>
 *   <li>Never exposes API keys in metadata, logs or API responses.</li>
 * </ul>
 */
@Service
public class AudioAssetManager {
    private static final Logger log = LoggerFactory.getLogger(AudioAssetManager.class);
    public static final String REGISTRY_FILE = "asset-registry.json";
    public static final String HISTORY_FILE = "generation-history.json";

    public enum Category {
        MUSIC, COMMON_NARRATION, CHARACTER_NARRATION, PAINTING_SFX, OTHER_SFX
    }

    public enum GenerationMode {
        LOCAL_ONLY, MANUAL, AUTO_MISSING;

        public static GenerationMode parse(String raw, GenerationMode fallback) {
            if (raw == null || raw.isBlank()) return fallback;
            String norm = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            return switch (norm) {
                case "local-only", "local" -> LOCAL_ONLY;
                case "manual" -> MANUAL;
                case "auto-missing", "auto", "automatic" -> AUTO_MISSING;
                default -> fallback;
            };
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class AssetRecord {
        public String assetId;
        public Category category;
        /** Relative to {@code res/audio/}, e.g. {@code narration/en-US/turtle/reveal.wav}. */
        public String relativePath;
        public String locale;
        public String cue;
        public String characterKey;
        public String source; // existing-local | master-extracted | elevenlabs-tts | elevenlabs-sfx
        public boolean approved = true;
        public String settingsHash;
        public long durationMs;
        public boolean validated;
        public String textOrPrompt;
        public String voiceId;
        public String modelId;
        public Integer characterCost;
        public String requestId;
        public Instant generatedAt;
        public Instant updatedAt;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class HistoryEntry {
        public Instant timestamp = Instant.now();
        public String operation; // tts | sfx | reuse | approve | reject
        public String relativePath;
        public String modelId;
        public String voiceId;
        public int characters;
        public Integer reportedCharacterCost;
        public String requestId;
        public long durationMs;
        public boolean success;
        public String message;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RegistryFile {
        public int schemaVersion = 1;
        public Map<String, AssetRecord> assets = new LinkedHashMap<>();
    }

    /** A planned audio asset required by a manifest or explicit generation call. */
    public record PlannedAsset(
            String relativePath,
            Category category,
            String locale,
            String cue,
            String characterKey,
            String textOrPrompt,
            String voiceId,
            String modelId,
            VoiceSettings voiceSettings,
            Double durationSeconds,
            Double promptInfluence,
            boolean trimSilence,
            String settingsHash,
            String status // REUSE | MISSING | OUTDATED
    ) {}

    public static class AudioReadinessReport {
        public boolean ready;
        public boolean apiKeyConfigured;
        public String provider = "local";
        public String mode = "local-only";
        public int totalAssets;
        public int existingCount;
        public int missingCount;
        public int outdatedCount;
        public int estimatedApiRequests;
        public int estimatedCharacters;
        public int maxRequestsLimit;
        public String costEstimateNote;
        public List<PlannedAsset> missingAssets = new ArrayList<>();
        public List<PlannedAsset> outdatedAssets = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    public static class GenerationResult {
        public int reused;
        public int generated;
        public int skipped;
        public int failed;
        public int totalApiRequests;
        public int totalCharacters;
        public List<String> generatedPaths = new ArrayList<>();
        public List<String> errors = new ArrayList<>();
    }

    /** Default painting SFX families and kid-friendly prompts (Requirement 8). */
    public static final Map<String, String> DEFAULT_PAINTING_SFX_PROMPTS = Map.of(
            "bubble-pop", "A single short, soft and satisfying cartoon bubble pop. Warm, rounded, playful and gentle. Suitable for a children's coloring game. No background music, voice, echo or reverb. Pleasant when repeated.",
            "jelly-pop", "A single short, soft cartoon jelly pop squish sound. Playful, warm, bouncy and gentle. Suitable for a children's coloring game. No background music, voice, echo or reverb. Pleasant when repeated.",
            "water-drop", "A single short, gentle, warm water droplet plop sound. Clean, playful, soothing cartoon style for a children's coloring game. No background music, voice, echo or reverb. Pleasant when repeated.",
            "paint-drop", "A single short, soft watercolor paint drop dab sound. Warm, rounded, gentle cartoon style for a children's coloring game. No background music, voice, echo or reverb. Pleasant when repeated."
    );

    private final Path audioRoot;
    private final ElevenLabsClient elevenLabs;
    private final FfmpegService ffmpeg;
    private final NarrationLibrary narrationLibrary;
    private final LocalSfxLibrary localSfxLibrary;
    private final ObjectMapper mapper;
    private final Map<String, AssetRecord> registry = new ConcurrentHashMap<>();
    private final List<HistoryEntry> history = new ArrayList<>();
    private final Map<String, CompletableFuture<AssetRecord>> inFlight = new ConcurrentHashMap<>();
    private final Object ioLock = new Object();

    @Autowired
    public AudioAssetManager(AppProperties props,
                             ElevenLabsClient elevenLabs,
                             FfmpegService ffmpeg,
                             NarrationLibrary narrationLibrary,
                             LocalSfxLibrary localSfxLibrary,
                             ObjectMapper mapper) {
        Path resRoot = Path.of(props.resources() == null || props.resources().root() == null
                || props.resources().root().isBlank() ? "../res" : props.resources().root())
                .toAbsolutePath().normalize();
        this.audioRoot = resRoot.resolve("audio");
        this.elevenLabs = elevenLabs;
        this.ffmpeg = ffmpeg;
        this.narrationLibrary = narrationLibrary;
        this.localSfxLibrary = localSfxLibrary;
        this.mapper = mapper;
    }

    public AudioAssetManager(Path audioRoot,
                             ElevenLabsClient elevenLabs,
                             FfmpegService ffmpeg,
                             NarrationLibrary narrationLibrary,
                             LocalSfxLibrary localSfxLibrary,
                             ObjectMapper mapper) {
        this.audioRoot = audioRoot.toAbsolutePath().normalize();
        this.elevenLabs = elevenLabs;
        this.ffmpeg = ffmpeg;
        this.narrationLibrary = narrationLibrary;
        this.localSfxLibrary = localSfxLibrary;
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() {
        loadRegistry();
        loadHistory();
        wireApprovalFilters();
    }

    public void wireApprovalFilters() {
        if (narrationLibrary != null) {
            narrationLibrary.setApprovalFilter(this::isApprovedPath);
        }
        if (localSfxLibrary != null) {
            localSfxLibrary.setApprovalFilter(this::isApprovedPath);
        }
    }

    public Path audioRoot() {
        return audioRoot;
    }

    public boolean isApiKeyConfigured() {
        return elevenLabs != null && elevenLabs.isConfigured();
    }

    public ElevenLabsProperties elevenLabsProperties() {
        return elevenLabs == null ? ElevenLabsProperties.defaults() : elevenLabs.properties();
    }

    /** True unless explicitly marked {@code approved = false} in the asset registry. */
    public boolean isApprovedPath(Path file) {
        if (file == null) return false;
        Path norm = file.toAbsolutePath().normalize();
        if (!norm.startsWith(audioRoot)) return true;
        String rel = toRelativeKey(norm);
        AssetRecord rec = registry.get(rel);
        return rec == null || rec.approved;
    }

    // ---------------------------------------------------------------- hashing & status

    /** Deterministic SHA-256 hash of all generation inputs so changes invalidate cached generated assets. */
    public static String computeSettingsHash(String type, String textOrPrompt, String locale, String voiceId,
                                             String modelId, VoiceSettings voiceSettings,
                                             Double durationSeconds, Double promptInfluence, boolean trimSilence) {
        StringBuilder sb = new StringBuilder();
        sb.append("type=").append(nullSafe(type))
                .append("|text=").append(nullSafe(textOrPrompt).trim())
                .append("|locale=").append(nullSafe(locale))
                .append("|voice=").append(nullSafe(voiceId))
                .append("|model=").append(nullSafe(modelId))
                .append("|trim=").append(trimSilence);
        if (voiceSettings != null) {
            sb.append("|stab=").append(voiceSettings.stability())
                    .append("|sim=").append(voiceSettings.similarityBoost())
                    .append("|style=").append(voiceSettings.style())
                    .append("|boost=").append(voiceSettings.useSpeakerBoost());
        }
        if (durationSeconds != null) sb.append("|dur=").append(durationSeconds);
        if (promptInfluence != null) sb.append("|inf=").append(promptInfluence);
        return sha256Hex(sb.toString());
    }

    /**
     * Decide whether an audio asset at {@code relativePath} can be reused, is missing, or is outdated.
     * Existing local assets without an ElevenLabs registry record are always preserved and reused!
     */
    public String evaluateAssetStatus(String relativePath, String desiredHash, boolean elevenLabsEnabled) {
        Path file = resolveUnderAudioRoot(relativePath);
        if (!Files.isRegularFile(file) || !isValidFile(file)) {
            return "MISSING";
        }
        AssetRecord rec = registry.get(normalizeRel(relativePath));
        if (rec == null) {
            // Existing local/master-extracted file on disk — preserve and reuse without API calls.
            return "REUSE";
        }
        if (!elevenLabsEnabled) {
            return "REUSE";
        }
        // Only invalidate when it was generated by ElevenLabs and the desired settings/text hash changed.
        if (rec.source != null && rec.source.startsWith("elevenlabs")
                && desiredHash != null && rec.settingsHash != null
                && !desiredHash.equals(rec.settingsHash)) {
            return "OUTDATED";
        }
        return "REUSE";
    }

    /**
     * Generate (or reuse) a single TTS narration asset, deduplicating concurrent requests and
     * validating with FFprobe before atomic publish.
     */
    public AssetRecord ensureNarrationAsset(String relativePath, Category category, String locale, String cue,
                                            String characterKey, String text, String voiceId, String modelId,
                                            VoiceSettings voiceSettings, boolean forceRegenerate,
                                            Consumer<String> logger) {
        String rel = normalizeRel(relativePath);
        Path target = resolveUnderAudioRoot(rel);
        String effectiveModel = elevenLabsProperties().effectiveTtsModel(modelId);
        String effectiveVoice = (voiceId != null && !voiceId.isBlank())
                ? voiceId.trim() : elevenLabsProperties().defaultVoiceFor(locale);
        String hash = computeSettingsHash("tts", text, locale, effectiveVoice, effectiveModel,
                voiceSettings, null, null, false);

        if (!forceRegenerate && Files.isRegularFile(target) && isValidFile(target)) {
            String status = evaluateAssetStatus(rel, hash, true);
            if ("REUSE".equals(status)) {
                AssetRecord existing = registry.get(rel);
                if (existing == null) {
                    existing = buildExistingRecord(rel, category, locale, cue, characterKey, target, text);
                }
                if (logger != null) logger.accept("Audio asset reused: " + rel);
                return existing;
            }
        }

        String dedupKey = rel + "|" + hash + "|" + forceRegenerate;
        CompletableFuture<AssetRecord> future = inFlight.computeIfAbsent(dedupKey, k ->
                CompletableFuture.supplyAsync(() -> generateTtsInternal(
                        rel, target, category, locale, cue, characterKey, text,
                        effectiveVoice, effectiveModel, voiceSettings, hash, logger)));
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Audio generation interrupted for " + rel);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Audio generation failed for " + rel + ": " + e.getCause().getMessage());
        } finally {
            inFlight.remove(dedupKey, future);
        }
    }

    /**
     * Generate (or reuse) a single Sound Effect asset, optionally trimming silence with FFmpeg,
     * validating with FFprobe and deduplicating identical concurrent requests.
     */
    public AssetRecord ensureSfxAsset(String relativePath, Category category, String prompt,
                                      Double durationSeconds, Double promptInfluence, String modelId,
                                      boolean trimSilence, boolean forceRegenerate,
                                      Consumer<String> logger) {
        String rel = normalizeRel(relativePath);
        Path target = resolveUnderAudioRoot(rel);
        String effectiveModel = elevenLabsProperties().effectiveSfxModel(modelId);
        String hash = computeSettingsHash("sfx", prompt, null, null, effectiveModel,
                null, durationSeconds, promptInfluence, trimSilence);

        if (!forceRegenerate && Files.isRegularFile(target) && isValidFile(target)) {
            String status = evaluateAssetStatus(rel, hash, true);
            if ("REUSE".equals(status)) {
                AssetRecord existing = registry.get(rel);
                if (existing == null) {
                    existing = buildExistingRecord(rel, category, null, null, null, target, prompt);
                }
                if (logger != null) logger.accept("Audio asset reused: " + rel);
                return existing;
            }
        }

        String dedupKey = rel + "|" + hash + "|" + forceRegenerate;
        CompletableFuture<AssetRecord> future = inFlight.computeIfAbsent(dedupKey, k ->
                CompletableFuture.supplyAsync(() -> generateSfxInternal(
                        rel, target, category, prompt, durationSeconds, promptInfluence,
                        effectiveModel, trimSilence, hash, logger)));
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SFX generation interrupted for " + rel);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SFX generation failed for " + rel + ": " + e.getCause().getMessage());
        } finally {
            inFlight.remove(dedupKey, future);
        }
    }

    /** Generate multiple variations of a sound effect from a prompt (e.g. painting SFX family). */
    public List<AssetRecord> generateSfxVariations(String familyName, Category category, String prompt,
                                                   int count, Double durationSeconds, Double promptInfluence,
                                                   String modelId, boolean trimSilence, boolean forceRegenerate,
                                                   Consumer<String> logger) {
        int clamped = Math.max(1, Math.min(12, count));
        String safeFamily = LocalSfxLibrary.normalizePack(familyName);
        if (safeFamily == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid sound family name: " + familyName);
        }
        String dir = category == Category.PAINTING_SFX ? "sfx/painting/" : "sfx/";
        List<AssetRecord> results = new ArrayList<>();
        for (int i = 1; i <= clamped; i++) {
            String rel = String.format(Locale.ROOT, "%s%s-%02d.mp3", dir, safeFamily, i);
            String variedPrompt = clamped > 1 ? prompt + " (variation " + i + ")" : prompt;
            results.add(ensureSfxAsset(rel, category, variedPrompt, durationSeconds, promptInfluence,
                    modelId, trimSilence, forceRegenerate, logger));
        }
        return results;
    }

    /** Execute a batch of planned assets while honoring cost limits and deduplication. */
    public GenerationResult generatePlannedAssets(List<PlannedAsset> assets, boolean forceRegenerate,
                                                  Integer maxRequestsOverride, Consumer<String> logger) {
        GenerationResult result = new GenerationResult();
        if (assets == null || assets.isEmpty()) return result;
        int limit = maxRequestsOverride != null && maxRequestsOverride > 0
                ? maxRequestsOverride : elevenLabsProperties().effectiveMaxRequestsPerBatch();

        Map<String, PlannedAsset> unique = new LinkedHashMap<>();
        for (PlannedAsset a : assets) {
            unique.putIfAbsent(normalizeRel(a.relativePath()), a);
        }

        for (PlannedAsset asset : unique.values()) {
            boolean needsCall = forceRegenerate || !"REUSE".equals(asset.status());
            if (!needsCall) {
                result.reused++;
                if (logger != null) logger.accept("Audio asset reused: " + asset.relativePath());
                continue;
            }
            if (result.totalApiRequests >= limit) {
                result.skipped++;
                String msg = "Generation limit (" + limit + " requests) reached; skipped " + asset.relativePath();
                result.errors.add(msg);
                if (logger != null) logger.accept(msg);
                continue;
            }
            try {
                AssetRecord rec;
                if (asset.category() == Category.COMMON_NARRATION || asset.category() == Category.CHARACTER_NARRATION) {
                    rec = ensureNarrationAsset(asset.relativePath(), asset.category(), asset.locale(), asset.cue(),
                            asset.characterKey(), asset.textOrPrompt(), asset.voiceId(), asset.modelId(),
                            asset.voiceSettings(), forceRegenerate, logger);
                } else {
                    rec = ensureSfxAsset(asset.relativePath(), asset.category(), asset.textOrPrompt(),
                            asset.durationSeconds(), asset.promptInfluence(), asset.modelId(),
                            asset.trimSilence(), forceRegenerate, logger);
                }
                result.generated++;
                result.totalApiRequests++;
                result.totalCharacters += asset.textOrPrompt() == null ? 0 : asset.textOrPrompt().length();
                result.generatedPaths.add(rec.relativePath);
            } catch (Exception e) {
                result.failed++;
                String err = asset.relativePath() + ": " + e.getMessage();
                result.errors.add(err);
                if (logger != null) logger.accept("Audio generation failed: " + err);
            }
        }
        return result;
    }

    /** Approve or reject an existing or generated audio asset (only approved variations are auto-used). */
    public AssetRecord setApproved(String relativePath, boolean approved) {
        String rel = normalizeRel(relativePath);
        Path target = resolveUnderAudioRoot(rel);
        if (!Files.isRegularFile(target)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Audio asset not found: " + rel);
        }
        AssetRecord rec = registry.computeIfAbsent(rel,
                k -> buildExistingRecord(rel, inferCategory(rel), inferLocale(rel), inferCue(rel), inferCharacter(rel), target, null));
        rec.approved = approved;
        rec.updatedAt = Instant.now();
        saveRegistry();
        appendHistory(approved ? "approve" : "reject", rel, rec.modelId, rec.voiceId, 0, null, null, rec.durationMs, true,
                approved ? "Approved for automatic rendering" : "Rejected from automatic rendering");
        if (narrationLibrary != null) narrationLibrary.invalidateCache();
        if (localSfxLibrary != null) localSfxLibrary.invalidateCache();
        return rec;
    }

    /** Browse all audio assets grouped by category without making any ElevenLabs API calls. */
    public Map<String, Object> browseLibrary() {
        Map<String, List<AssetRecord>> grouped = new LinkedHashMap<>();
        grouped.put("backgroundMusic", new ArrayList<>());
        grouped.put("commonNarration", new ArrayList<>());
        grouped.put("characterNarration", new ArrayList<>());
        grouped.put("paintingSounds", new ArrayList<>());
        grouped.put("otherSoundEffects", new ArrayList<>());

        if (Files.isDirectory(audioRoot)) {
            try (Stream<Path> walk = Files.walk(audioRoot)) {
                List<Path> files = walk.filter(Files::isRegularFile)
                        .filter(AudioAssetManager::isAudioExtension)
                        .sorted(Comparator.comparing(Path::toString))
                        .toList();
                for (Path file : files) {
                    String rel = toRelativeKey(file);
                    Category cat = inferCategory(rel);
                    AssetRecord rec = registry.get(rel);
                    if (rec == null) {
                        rec = buildExistingRecord(rel, cat, inferLocale(rel), inferCue(rel), inferCharacter(rel), file, null);
                    }
                    String bucket = switch (cat) {
                        case MUSIC -> "backgroundMusic";
                        case COMMON_NARRATION -> "commonNarration";
                        case CHARACTER_NARRATION -> "characterNarration";
                        case PAINTING_SFX -> "paintingSounds";
                        case OTHER_SFX -> "otherSoundEffects";
                    };
                    grouped.get(bucket).add(rec);
                }
            } catch (IOException e) {
                log.warn("Failed scanning audio library {}: {}", audioRoot, e.getMessage());
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("apiKeyConfigured", isApiKeyConfigured());
        out.put("defaultTtsModel", elevenLabsProperties().effectiveTtsModel(null));
        out.put("defaultSfxModel", elevenLabsProperties().effectiveSfxModel(null));
        out.put("maxRequestsPerBatch", elevenLabsProperties().effectiveMaxRequestsPerBatch());
        out.put("categories", grouped);
        out.put("usage", usageSummary());
        return out;
    }

    public Map<String, Object> usageSummary() {
        List<HistoryEntry> snapshot;
        synchronized (ioLock) {
            snapshot = new ArrayList<>(history);
        }
        int totalRequests = 0;
        int totalChars = 0;
        int totalReportedCost = 0;
        int failures = 0;
        for (HistoryEntry h : snapshot) {
            if ("tts".equals(h.operation) || "sfx".equals(h.operation)) {
                totalRequests++;
                totalChars += h.characters;
                if (h.reportedCharacterCost != null) totalReportedCost += h.reportedCharacterCost;
                if (!h.success) failures++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("apiKeyConfigured", isApiKeyConfigured());
        out.put("totalGenerationRequests", totalRequests);
        out.put("totalCharactersSent", totalChars);
        out.put("totalReportedCharacterCost", totalReportedCost);
        out.put("failedRequests", failures);
        out.put("history", snapshot.size() > 100 ? snapshot.subList(snapshot.size() - 100, snapshot.size()) : snapshot);
        return out;
    }

    public Path resolveSafeAssetFile(String relativePath) {
        Path p = resolveUnderAudioRoot(normalizeRel(relativePath));
        if (!Files.isRegularFile(p)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Audio asset not found: " + relativePath);
        }
        return p;
    }

    // ---------------------------------------------------------------- generation internals

    private AssetRecord generateTtsInternal(String rel, Path target, Category category, String locale, String cue,
                                            String characterKey, String text, String voiceId, String modelId,
                                            VoiceSettings voiceSettings, String hash, Consumer<String> logger) {
        if (elevenLabs == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ElevenLabs client is not configured");
        }
        Path tmpRaw = null;
        Path tmpWav = null;
        try {
            AudioResult res = elevenLabs.textToSpeech(new TtsRequest(text, locale, voiceId, modelId, null, voiceSettings));
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            tmpRaw = Files.createTempFile(target.getParent(), ".el-tts-", ".mp3");
            Files.write(tmpRaw, res.audioBytes());

            // Convert to 48 kHz mono PCM16 WAV when target is .wav, otherwise keep encoded format.
            Path candidate;
            if (rel.toLowerCase(Locale.ROOT).endsWith(".wav")) {
                tmpWav = Files.createTempFile(target.getParent(), ".el-tts-", ".wav");
                ffmpeg.convertToMonoWav(tmpRaw, tmpWav, (int) ProceduralSoundGenerator.SAMPLE_RATE);
                candidate = tmpWav;
            } else {
                candidate = tmpRaw;
            }

            FfmpegService.AudioProbe probe = ffmpeg.probeAudio(candidate);
            backupIfReplaced(target);
            Files.move(candidate, target, StandardCopyOption.REPLACE_EXISTING);

            // Keep phrase-map.json synchronized so NarrationLibrary verifies and plays the generated clip.
            updatePhraseMap(locale, rel, NarrationTextUtil.stripAudioTags(text));

            AssetRecord rec = new AssetRecord();
            rec.assetId = rel;
            rec.category = category;
            rec.relativePath = rel;
            rec.locale = locale;
            rec.cue = cue;
            rec.characterKey = characterKey;
            rec.source = "elevenlabs-tts";
            rec.approved = true;
            rec.settingsHash = hash;
            rec.durationMs = probe.durationMs();
            rec.validated = true;
            rec.textOrPrompt = text;
            rec.voiceId = voiceId;
            rec.modelId = res.modelId();
            rec.characterCost = res.characterCost();
            rec.requestId = res.requestId();
            rec.generatedAt = Instant.now();
            rec.updatedAt = rec.generatedAt;
            registry.put(rel, rec);
            saveRegistry();
            appendHistory("tts", rel, rec.modelId, voiceId, text.length(), res.characterCost(), res.requestId(),
                    probe.durationMs(), true, "Generated narration (" + probe.durationMs() + " ms)");
            if (narrationLibrary != null) narrationLibrary.invalidateCache();
            if (logger != null) logger.accept("Audio asset generated: " + rel + " (" + probe.durationMs() + " ms)");
            return rec;
        } catch (IOException e) {
            appendHistory("tts", rel, modelId, voiceId, text == null ? 0 : text.length(), null, null, 0, false, e.getMessage());
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed writing generated narration " + rel + ": " + e.getMessage());
        } catch (RuntimeException e) {
            appendHistory("tts", rel, modelId, voiceId, text == null ? 0 : text.length(), null, null, 0, false, e.getMessage());
            throw e;
        } finally {
            deleteQuietly(tmpRaw);
            deleteQuietly(tmpWav);
        }
    }

    private AssetRecord generateSfxInternal(String rel, Path target, Category category, String prompt,
                                            Double durationSeconds, Double promptInfluence, String modelId,
                                            boolean trimSilence, String hash, Consumer<String> logger) {
        if (elevenLabs == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ElevenLabs client is not configured");
        }
        Path tmpRaw = null;
        Path tmpProcessed = null;
        try {
            AudioResult res = elevenLabs.textToSoundEffects(
                    new SfxRequest(prompt, durationSeconds, promptInfluence, modelId, null));
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            tmpRaw = Files.createTempFile(target.getParent(), ".el-sfx-", ".mp3");
            Files.write(tmpRaw, res.audioBytes());

            Path candidate = tmpRaw;
            if (trimSilence) {
                String ext = rel.toLowerCase(Locale.ROOT).endsWith(".wav") ? ".wav" : ".mp3";
                tmpProcessed = Files.createTempFile(target.getParent(), ".el-sfx-trim-", ext);
                try {
                    ffmpeg.trimSilence(tmpRaw, tmpProcessed, (int) ProceduralSoundGenerator.SAMPLE_RATE);
                    FfmpegService.AudioProbe trimmedProbe = ffmpeg.probeAudio(tmpProcessed);
                    if (trimmedProbe.durationMs() >= 40) {
                        candidate = tmpProcessed;
                    }
                } catch (RuntimeException e) {
                    log.warn("Silence trim skipped for {} (keeping untrimmed audio): {}", rel, e.getMessage());
                }
            } else if (rel.toLowerCase(Locale.ROOT).endsWith(".wav")) {
                tmpProcessed = Files.createTempFile(target.getParent(), ".el-sfx-", ".wav");
                ffmpeg.convertToMonoWav(tmpRaw, tmpProcessed, (int) ProceduralSoundGenerator.SAMPLE_RATE);
                candidate = tmpProcessed;
            }

            FfmpegService.AudioProbe probe = ffmpeg.probeAudio(candidate);
            backupIfReplaced(target);
            Files.move(candidate, target, StandardCopyOption.REPLACE_EXISTING);

            AssetRecord rec = new AssetRecord();
            rec.assetId = rel;
            rec.category = category;
            rec.relativePath = rel;
            rec.source = "elevenlabs-sfx";
            rec.approved = true;
            rec.settingsHash = hash;
            rec.durationMs = probe.durationMs();
            rec.validated = true;
            rec.textOrPrompt = prompt;
            rec.modelId = res.modelId();
            rec.characterCost = res.characterCost();
            rec.requestId = res.requestId();
            rec.generatedAt = Instant.now();
            rec.updatedAt = rec.generatedAt;
            registry.put(rel, rec);
            saveRegistry();
            appendHistory("sfx", rel, rec.modelId, null, prompt.length(), res.characterCost(), res.requestId(),
                    probe.durationMs(), true, "Generated SFX (" + probe.durationMs() + " ms)");
            if (localSfxLibrary != null) localSfxLibrary.invalidateCache();
            if (logger != null) logger.accept("Audio asset generated: " + rel + " (" + probe.durationMs() + " ms)");
            return rec;
        } catch (IOException e) {
            appendHistory("sfx", rel, modelId, null, prompt == null ? 0 : prompt.length(), null, null, 0, false, e.getMessage());
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed writing generated SFX " + rel + ": " + e.getMessage());
        } catch (RuntimeException e) {
            appendHistory("sfx", rel, modelId, null, prompt == null ? 0 : prompt.length(), null, null, 0, false, e.getMessage());
            throw e;
        } finally {
            deleteQuietly(tmpRaw);
            deleteQuietly(tmpProcessed);
        }
    }

    /** Preserve previously generated audio file in a {@code .archive} subfolder when regenerating. */
    private void backupIfReplaced(Path target) {
        if (!Files.isRegularFile(target)) return;
        try {
            Path archive = audioRoot.resolve(".archive");
            Files.createDirectories(archive);
            String stamp = String.valueOf(System.currentTimeMillis());
            String safeName = toRelativeKey(target).replace('/', '_') + "." + stamp;
            Files.copy(target, archive.resolve(safeName), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.debug("Could not archive previous audio {}: {}", target, e.getMessage());
        }
    }

    /** Upsert a generated narration clip entry in {@code res/audio/narration/<locale>/phrase-map.json}. */
    private void updatePhraseMap(String locale, String relAudioPath, String cleanText) {
        if (locale == null || cleanText == null || cleanText.isBlank()) return;
        String prefix = "narration/" + locale + "/";
        if (!relAudioPath.startsWith(prefix)) return;
        String clipRel = relAudioPath.substring(prefix.length());
        Path localeDir = audioRoot.resolve("narration").resolve(locale);
        Path mapFile = localeDir.resolve(NarrationPhraseMap.PHRASE_MAP_FILE);
        synchronized (ioLock) {
            try {
                Files.createDirectories(localeDir);
                ObjectNode root;
                if (Files.isRegularFile(mapFile)) {
                    JsonNode existing = mapper.readTree(mapFile.toFile());
                    root = existing.isObject() ? (ObjectNode) existing : mapper.createObjectNode();
                } else {
                    root = mapper.createObjectNode();
                    root.put("locale", locale);
                }
                ArrayNode phrases = root.has("phrases") && root.get("phrases").isArray()
                        ? (ArrayNode) root.get("phrases")
                        : root.putArray("phrases");
                ObjectNode found = null;
                for (JsonNode n : phrases) {
                    if (n.isObject() && clipRel.equals(n.path("file").asText())) {
                        found = (ObjectNode) n;
                        break;
                    }
                }
                if (found == null) {
                    found = phrases.addObject();
                    found.put("file", clipRel);
                }
                found.put("text", cleanText);
                found.put("source", "elevenlabs");
                Path tmp = mapFile.resolveSibling(mapFile.getFileName() + ".tmp");
                mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), root);
                Files.move(tmp, mapFile, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                log.warn("Could not update phrase-map.json for {}: {}", relAudioPath, e.getMessage());
            }
        }
    }

    // ---------------------------------------------------------------- persistence & helpers

    private boolean isValidFile(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) < 44) return false;
            if (ffmpeg == null) return true;
            return ffmpeg.probeDurationMs(file) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    private AssetRecord buildExistingRecord(String rel, Category category, String locale, String cue,
                                            String characterKey, Path file, String textOrPrompt) {
        AssetRecord rec = new AssetRecord();
        rec.assetId = rel;
        rec.category = category;
        rec.relativePath = rel;
        rec.locale = locale;
        rec.cue = cue;
        rec.characterKey = characterKey;
        rec.source = "existing-local";
        rec.approved = !isExcludedLegacyPainting(rel);
        rec.durationMs = ffmpeg != null ? Math.max(0, ffmpeg.probeDurationMs(file)) : 0;
        rec.validated = rec.durationMs > 0 || Files.isRegularFile(file);
        rec.textOrPrompt = textOrPrompt;
        try {
            rec.updatedAt = Files.getLastModifiedTime(file).toInstant();
        } catch (IOException ignored) {
        }
        return rec;
    }

    private static boolean isExcludedLegacyPainting(String rel) {
        if (!rel.startsWith("sfx/painting/")) return false;
        String name = rel.substring("sfx/painting/".length()).toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        return LocalSfxLibrary.EXCLUDED_PAINTING_STEMS.contains(stem);
    }

    private void loadRegistry() {
        Path file = audioRoot.resolve(REGISTRY_FILE);
        if (!Files.isRegularFile(file)) return;
        try {
            RegistryFile rf = mapper.readValue(file.toFile(), RegistryFile.class);
            if (rf != null && rf.assets != null) {
                registry.putAll(rf.assets);
            }
        } catch (IOException e) {
            log.warn("Cannot read audio asset registry {}: {}", file, e.getMessage());
        }
    }

    private void saveRegistry() {
        synchronized (ioLock) {
            try {
                Files.createDirectories(audioRoot);
                RegistryFile rf = new RegistryFile();
                rf.assets = new LinkedHashMap<>(registry);
                Path file = audioRoot.resolve(REGISTRY_FILE);
                Path tmp = audioRoot.resolve(REGISTRY_FILE + ".tmp");
                mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), rf);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                log.warn("Cannot persist audio asset registry: {}", e.getMessage());
            }
        }
    }

    private void loadHistory() {
        Path file = audioRoot.resolve(HISTORY_FILE);
        if (!Files.isRegularFile(file)) return;
        try {
            HistoryEntry[] arr = mapper.readValue(file.toFile(), HistoryEntry[].class);
            synchronized (ioLock) {
                history.clear();
                if (arr != null) history.addAll(List.of(arr));
            }
        } catch (IOException e) {
            log.warn("Cannot read audio generation history {}: {}", file, e.getMessage());
        }
    }

    private void appendHistory(String operation, String relPath, String modelId, String voiceId,
                               int characters, Integer reportedCost, String requestId,
                               long durationMs, boolean success, String message) {
        HistoryEntry entry = new HistoryEntry();
        entry.timestamp = Instant.now();
        entry.operation = operation;
        entry.relativePath = relPath;
        entry.modelId = modelId;
        entry.voiceId = voiceId;
        entry.characters = characters;
        entry.reportedCharacterCost = reportedCost;
        entry.requestId = requestId;
        entry.durationMs = durationMs;
        entry.success = success;
        entry.message = message;
        synchronized (ioLock) {
            history.add(entry);
            while (history.size() > 500) history.removeFirst();
            try {
                Files.createDirectories(audioRoot);
                Path file = audioRoot.resolve(HISTORY_FILE);
                Path tmp = audioRoot.resolve(HISTORY_FILE + ".tmp");
                mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), history);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                log.debug("Could not persist audio history: {}", e.getMessage());
            }
        }
    }

    private Path resolveUnderAudioRoot(String relativePath) {
        String rel = normalizeRel(relativePath);
        if (rel.contains("..") || rel.startsWith("/") || rel.contains(":")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid audio asset path: " + relativePath);
        }
        Path resolved = audioRoot.resolve(rel).normalize();
        if (!resolved.startsWith(audioRoot)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Audio asset path escapes audio root: " + relativePath);
        }
        return resolved;
    }

    private String toRelativeKey(Path file) {
        return audioRoot.relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    public static String normalizeRel(String rel) {
        if (rel == null) return "";
        String s = rel.trim().replace('\\', '/');
        if (s.startsWith("audio/")) s = s.substring("audio/".length());
        return s;
    }

    private static boolean isAudioExtension(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        if (p.toString().contains(".archive")) return false;
        return n.endsWith(".wav") || n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".ogg");
    }

    private static Category inferCategory(String rel) {
        if (rel.startsWith("music/")) return Category.MUSIC;
        if (rel.startsWith("sfx/painting/")) return Category.PAINTING_SFX;
        if (rel.startsWith("sfx/")) return Category.OTHER_SFX;
        if (rel.startsWith("narration/")) {
            if (rel.contains("/common/")) return Category.COMMON_NARRATION;
            return Category.CHARACTER_NARRATION;
        }
        return Category.OTHER_SFX;
    }

    private static String inferLocale(String rel) {
        if (!rel.startsWith("narration/")) return null;
        String[] parts = rel.split("/");
        return parts.length >= 3 && NarrationCatalog.isValidLocale(parts[1]) ? parts[1] : null;
    }

    private static String inferCharacter(String rel) {
        if (!rel.startsWith("narration/")) return null;
        String[] parts = rel.split("/");
        if (parts.length >= 4 && !"common".equals(parts[2])) return parts[2];
        return null;
    }

    private static String inferCue(String rel) {
        int slash = rel.lastIndexOf('/');
        String name = slash >= 0 ? rel.substring(slash + 1) : rel;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteQuietly(Path p) {
        if (p == null) return;
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
        }
    }
}
