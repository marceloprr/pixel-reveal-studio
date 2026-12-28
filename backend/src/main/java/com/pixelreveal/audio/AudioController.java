package com.pixelreveal.audio;

import com.pixelreveal.audio.AudioAssetManager.AssetRecord;
import com.pixelreveal.audio.AudioAssetManager.Category;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.elevenlabs.ElevenLabsClient;
import com.pixelreveal.elevenlabs.ElevenLabsClient.VoiceSettings;
import com.pixelreveal.narration.NarrationCatalog;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.project.model.ProjectModels.SoundType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/audio")
public class AudioController {
    private final ProceduralSoundGenerator generator;
    private final AudioMixService mixService;
    private final NarrationService narrationService;
    private final AudioAssetManager assetManager;
    private final ElevenLabsClient elevenLabs;

    @Autowired
    public AudioController(ProceduralSoundGenerator generator,
                           AudioMixService mixService,
                           NarrationService narrationService,
                           AudioAssetManager assetManager,
                           ElevenLabsClient elevenLabs) {
        this.generator = generator;
        this.mixService = mixService;
        this.narrationService = narrationService;
        this.assetManager = assetManager;
        this.elevenLabs = elevenLabs;
    }

    @GetMapping("/sounds")
    public List<String> list() {
        return mixService.listSoundTypes();
    }

    @GetMapping("/narration")
    public Map<String, Object> narrationStatus() {
        var provider = narrationService.activeProvider();
        boolean available = narrationService.isNarrationAvailable();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", available);
        out.put("provider", provider.map(p -> p.id()).orElse("none"));
        out.put("engine", available ? "Windows System.Speech (local, free)" : "unavailable");
        out.put("elevenLabsConfigured", assetManager.isApiKeyConfigured());
        out.put("defaultTtsModel", assetManager.elevenLabsProperties().effectiveTtsModel(null));
        out.put("defaultSfxModel", assetManager.elevenLabsProperties().effectiveSfxModel(null));
        return out;
    }

    /** Browse all local & generated audio assets grouped by category without calling ElevenLabs. */
    @GetMapping("/library")
    public Map<String, Object> library() {
        return assetManager.browseLibrary();
    }

    /** Standard common narration phrases per locale. */
    @GetMapping("/common-phrases")
    public Map<String, Map<String, String>> commonPhrases() {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        out.put("en-US", NarrationCatalog.standardCommonPhrases("en-US"));
        out.put("pt-BR", NarrationCatalog.standardCommonPhrases("pt-BR"));
        return out;
    }

    /** Generation history and reported API usage (never exposes API keys). */
    @GetMapping("/usage")
    public Map<String, Object> usage() {
        return assetManager.usageSummary();
    }

    /** Stream an audio asset under {@code res/audio/} for previewing. */
    @GetMapping("/assets/preview")
    public ResponseEntity<Resource> previewAsset(@RequestParam("path") String relativePath) {
        Path file = assetManager.resolveSafeAssetFile(relativePath);
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        String mime = name.endsWith(".mp3") ? "audio/mpeg"
                : name.endsWith(".m4a") ? "audio/mp4"
                : name.endsWith(".ogg") ? "audio/ogg"
                : "audio/wav";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + file.getFileName() + "\"")
                .contentType(MediaType.parseMediaType(mime))
                .body(new FileSystemResource(file));
    }

    /** Approve or reject an audio asset variation for automatic rendering. */
    @PostMapping("/assets/approve")
    public AssetRecord approveAsset(@RequestBody Map<String, Object> body) {
        String path = stringVal(body.get("path"));
        if (path == null) throw new ApiException(HttpStatus.BAD_REQUEST, "path is required");
        boolean approved = !Boolean.FALSE.equals(body.get("approved"));
        return assetManager.setApproved(path, approved);
    }

    /** Explicit manual generation/regeneration of a single narration asset. */
    @PostMapping("/generate/narration")
    public AssetRecord generateNarration(@RequestBody Map<String, Object> body) {
        String path = stringVal(body.get("relativePath"));
        String text = stringVal(body.get("text"));
        String locale = stringVal(body.get("locale"));
        String cue = stringVal(body.get("cue"));
        String characterKey = stringVal(body.get("characterKey"));
        String voiceId = stringVal(body.get("voiceId"));
        String modelId = stringVal(body.get("modelId"));
        boolean force = Boolean.TRUE.equals(body.get("forceRegenerate"));
        if (path == null || text == null || locale == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "relativePath, text and locale are required");
        }
        Category cat = characterKey != null && !characterKey.isBlank()
                ? Category.CHARACTER_NARRATION : Category.COMMON_NARRATION;
        return assetManager.ensureNarrationAsset(path, cat, locale, cue, characterKey, text,
                voiceId, modelId, VoiceSettings.defaults(), force, null);
    }

    /** Explicit manual generation of custom sound effect or multiple painting SFX variations. */
    @PostMapping("/generate/sfx")
    public List<AssetRecord> generateSfx(@RequestBody Map<String, Object> body) {
        String family = stringVal(body.get("family"));
        String relativePath = stringVal(body.get("relativePath"));
        String prompt = stringVal(body.get("prompt"));
        String modelId = stringVal(body.get("modelId"));
        Double duration = doubleVal(body.get("durationSeconds"));
        Double influence = doubleVal(body.get("promptInfluence"));
        boolean trimSilence = !Boolean.FALSE.equals(body.get("trimSilence"));
        boolean force = Boolean.TRUE.equals(body.get("forceRegenerate"));
        boolean painting = !Boolean.FALSE.equals(body.get("painting"));
        int variations = intVal(body.get("variations"), 1);

        if (prompt == null) throw new ApiException(HttpStatus.BAD_REQUEST, "prompt is required");
        Category cat = painting ? Category.PAINTING_SFX : Category.OTHER_SFX;
        if (family != null && (variations > 1 || relativePath == null)) {
            return assetManager.generateSfxVariations(family, cat, prompt, variations, duration, influence,
                    modelId, trimSilence, force, null);
        }
        if (relativePath == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "relativePath or family is required");
        }
        return List.of(assetManager.ensureSfxAsset(relativePath, cat, prompt, duration, influence,
                modelId, trimSilence, force, null));
    }

    /**
     * Safe ElevenLabs status for the batch dashboard (never returns the API key).
     * Does not call ElevenLabs until {@code probe=true}.
     */
    @GetMapping("/elevenlabs/status")
    public Map<String, Object> elevenLabsStatus(@RequestParam(value = "probe", defaultValue = "false") boolean probe) {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean configured = elevenLabs.isConfigured();
        out.put("configured", configured);
        out.put("baseUrl", elevenLabs.properties().effectiveBaseUrl());
        out.put("defaultTtsModel", elevenLabs.properties().effectiveTtsModel(null));
        out.put("defaultSfxModel", elevenLabs.properties().effectiveSfxModel(null));
        out.put("defaultVoiceEnUsConfigured",
                elevenLabs.properties().defaultVoiceFor("en-US") != null);
        out.put("defaultVoicePtBrConfigured",
                elevenLabs.properties().defaultVoiceFor("pt-BR") != null);
        if (configured) {
            String key = elevenLabs.properties().resolveApiKey();
            out.put("apiKeyLast4", key != null && key.length() >= 4 ? key.substring(key.length() - 4) : null);
        } else {
            out.put("apiKeyLast4", null);
        }
        if (probe) {
            if (!configured) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                        "ELEVENLABS_API_KEY is not configured");
            }
            out.put("subscription", elevenLabs.subscriptionInfo());
            out.put("voiceCount", elevenLabs.listVoices().size());
        }
        return out;
    }

    /** Explicit manual query for ElevenLabs voices (never invoked automatically on UI open). */
    @GetMapping("/elevenlabs/voices")
    public List<ElevenLabsClient.VoiceInfo> voices() {
        return elevenLabs.listVoices();
    }

    /** Explicit manual subscription / quota probe (never invoked automatically on UI open). */
    @GetMapping("/elevenlabs/subscription")
    public Map<String, Object> subscription() {
        return elevenLabs.subscriptionInfo();
    }

    @GetMapping(value = "/sounds/{type}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> preview(@PathVariable String type,
                                          @RequestParam(defaultValue = "1.0") double pitch,
                                          @RequestParam(defaultValue = "0.7") double volume) {
        SoundType soundType = SoundType.valueOf(type);
        byte[] pcm = generator.generatePcm(soundType, pitch, volume, 42L);
        byte[] wav = generator.wrapWav(pcm);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + type + ".wav\"")
                .contentType(MediaType.parseMediaType("audio/wav"))
                .body(wav);
    }

    private static String stringVal(Object o) {
        return o instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static Double doubleVal(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s && !s.isBlank()) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static int intVal(Object o, int fallback) {
        if (o instanceof Number n) return n.intValue();
        if (o instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }
}
