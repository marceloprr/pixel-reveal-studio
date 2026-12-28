package com.pixelreveal.elevenlabs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.narration.NarrationTextUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Reusable ElevenLabs REST API client (Java 21 {@link HttpClient}, zero external HTTP dependencies).
 *
 * <p>Supports Text-to-Speech ({@code /v1/text-to-speech/{voice_id}}), Text-to-Sound-Effects
 * ({@code /v1/sound-generation}), voice listing and subscription inspection. Handles HTTP 429
 * rate-limits (honoring {@code Retry-After}), transient 5xx retries with bounded backoff,
 * configurable timeouts, and structured usage logging without ever exposing the API key.
 */
@Service
public class ElevenLabsClient {
    private static final Logger log = LoggerFactory.getLogger(ElevenLabsClient.class);
    private static final long MAX_RETRY_BACKOFF_MS = 15_000L;

    /** Pluggable transport for deterministic unit testing with mocked HTTP responses. */
    @FunctionalInterface
    public interface Transport {
        Response send(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout)
                throws IOException, InterruptedException;
    }

    public record Response(int statusCode, Map<String, List<String>> headers, byte[] body) {
        public Optional<String> header(String name) {
            if (headers == null) return Optional.empty();
            for (var e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name) && e.getValue() != null && !e.getValue().isEmpty()) {
                    return Optional.ofNullable(e.getValue().getFirst());
                }
            }
            return Optional.empty();
        }
    }

    /** Pluggable sleeper so retry tests run instantaneously. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public record VoiceSettings(Double stability, Double similarityBoost, Double style, Boolean useSpeakerBoost) {
        public static VoiceSettings defaults() {
            return new VoiceSettings(0.5, 0.75, 0.0, true);
        }
    }

    public record TtsRequest(
            String text,
            String locale,
            String voiceId,
            String modelId,
            String outputFormat,
            VoiceSettings voiceSettings
    ) {}

    public record SfxRequest(
            String prompt,
            Double durationSeconds,
            Double promptInfluence,
            String modelId,
            String outputFormat
    ) {}

    public record AudioResult(
            byte[] audioBytes,
            String contentType,
            String requestId,
            Integer characterCost,
            String modelId,
            long latencyMs
    ) {}

    public record VoiceInfo(String voiceId, String name, String category, Map<String, String> labels) {}

    public record UsageRecord(
            Instant timestamp,
            String operation,
            String modelId,
            String voiceId,
            int characters,
            Integer reportedCharacterCost,
            int statusCode,
            long latencyMs,
            String requestId,
            boolean success,
            String error
    ) {}

    private final ElevenLabsProperties props;
    private final ObjectMapper mapper;
    private final Transport transport;
    private final Sleeper sleeper;
    private final List<UsageRecord> recentUsage = new CopyOnWriteArrayList<>();

    @Autowired
    public ElevenLabsClient(ElevenLabsProperties props, ObjectMapper mapper) {
        this(props, mapper, defaultTransport(props), Thread::sleep);
    }

    public ElevenLabsClient(ElevenLabsProperties props, ObjectMapper mapper, Transport transport, Sleeper sleeper) {
        this.props = props == null ? ElevenLabsProperties.defaults() : props;
        this.mapper = mapper;
        this.transport = transport;
        this.sleeper = sleeper == null ? Thread::sleep : sleeper;
    }

    private static Transport defaultTransport(ElevenLabsProperties props) {
        ElevenLabsProperties effective = props == null ? ElevenLabsProperties.defaults() : props;
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(effective.effectiveConnectTimeoutSeconds()))
                .build();
        return (method, uri, headers, body, timeout) -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(timeout);
            headers.forEach(builder::header);
            if ("POST".equalsIgnoreCase(method)) {
                builder.POST(HttpRequest.BodyPublishers.ofByteArray(body == null ? new byte[0] : body));
            } else {
                builder.GET();
            }
            HttpResponse<byte[]> resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            return new Response(resp.statusCode(), resp.headers().map(), resp.body());
        };
    }

    public boolean isConfigured() {
        return props.hasApiKey();
    }

    public ElevenLabsProperties properties() {
        return props;
    }

    public List<UsageRecord> recentUsage() {
        return List.copyOf(recentUsage);
    }

    /** Generate spoken narration audio via {@code POST /v1/text-to-speech/{voice_id}}. */
    public AudioResult textToSpeech(TtsRequest req) {
        String apiKey = requireApiKey();
        if (req == null || req.text() == null || req.text().isBlank()) {
            throw new ElevenLabsException("TTS text must not be empty", 400, false, null, null);
        }
        String voiceId = req.voiceId() != null && !req.voiceId().isBlank()
                ? req.voiceId().trim() : props.defaultVoiceFor(req.locale());
        if (voiceId == null || voiceId.isBlank()) {
            throw new ElevenLabsException(
                    "No ElevenLabs voiceId configured for locale " + req.locale(), 400, false, null, null);
        }
        String modelId = props.effectiveTtsModel(req.modelId());
        String outputFormat = props.effectiveOutputFormat(req.outputFormat());
        String preparedText = NarrationTextUtil.prepareForTts(req.text(), modelId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", preparedText);
        payload.put("model_id", modelId);
        String langCode = NarrationTextUtil.languageCode(req.locale());
        if (langCode != null && supportsLanguageCode(modelId)) {
            payload.put("language_code", langCode);
        }
        VoiceSettings vs = req.voiceSettings() != null ? req.voiceSettings() : VoiceSettings.defaults();
        Map<String, Object> vsMap = new LinkedHashMap<>();
        if (vs.stability() != null) vsMap.put("stability", vs.stability());
        if (vs.similarityBoost() != null) vsMap.put("similarity_boost", vs.similarityBoost());
        if (vs.style() != null) vsMap.put("style", vs.style());
        if (vs.useSpeakerBoost() != null) vsMap.put("use_speaker_boost", vs.useSpeakerBoost());
        if (!vsMap.isEmpty()) payload.put("voice_settings", vsMap);

        String path = "/v1/text-to-speech/" + urlEncode(voiceId) + "?output_format=" + urlEncode(outputFormat);
        return executeAudioPost("tts", path, apiKey, payload, modelId, voiceId, preparedText.length());
    }

    /** Generate a sound effect via {@code POST /v1/sound-generation}. */
    public AudioResult textToSoundEffects(SfxRequest req) {
        String apiKey = requireApiKey();
        if (req == null || req.prompt() == null || req.prompt().isBlank()) {
            throw new ElevenLabsException("SFX prompt must not be empty", 400, false, null, null);
        }
        String modelId = props.effectiveSfxModel(req.modelId());
        String outputFormat = props.effectiveOutputFormat(req.outputFormat());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", req.prompt().trim());
        if (req.durationSeconds() != null) {
            payload.put("duration_seconds", Math.max(0.5, Math.min(22.0, req.durationSeconds())));
        }
        if (req.promptInfluence() != null) {
            payload.put("prompt_influence", Math.max(0.0, Math.min(1.0, req.promptInfluence())));
        }
        if (modelId != null && !modelId.isBlank()) {
            payload.put("model_id", modelId);
        }

        String path = "/v1/sound-generation?output_format=" + urlEncode(outputFormat);
        return executeAudioPost("sfx", path, apiKey, payload, modelId, null, req.prompt().trim().length());
    }

    /** List available voices (explicit user action only; never called automatically on page load). */
    public List<VoiceInfo> listVoices() {
        String apiKey = requireApiKey();
        Response resp = executeWithRetry("voices", "GET", "/v1/voices", apiKey, null, "application/json", null, null, 0);
        try {
            JsonNode root = mapper.readTree(resp.body());
            List<VoiceInfo> out = new ArrayList<>();
            for (JsonNode v : root.path("voices")) {
                Map<String, String> labels = new LinkedHashMap<>();
                JsonNode lbl = v.path("labels");
                if (lbl.isObject()) {
                    lbl.fields().forEachRemaining(e -> labels.put(e.getKey(), e.getValue().asText("")));
                }
                out.add(new VoiceInfo(
                        v.path("voice_id").asText(""),
                        v.path("name").asText(""),
                        v.path("category").asText(""),
                        labels
                ));
            }
            return out;
        } catch (IOException e) {
            throw new ElevenLabsException("Failed to parse ElevenLabs voices response: " + e.getMessage(), e, false);
        }
    }

    /**
     * Add a shared Voice Library voice to the current account collection
     * ({@code POST /v1/voices/add/{public_owner_id}/{voice_id}}).
     * No-op friendly: callers may check {@link #listVoices()} first.
     */
    public VoiceInfo addSharedVoice(String publicOwnerId, String voiceId, String newName) {
        String apiKey = requireApiKey();
        if (publicOwnerId == null || publicOwnerId.isBlank() || voiceId == null || voiceId.isBlank()) {
            throw new ElevenLabsException("publicOwnerId and voiceId are required to add a shared voice",
                    400, false, null, null);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        if (newName != null && !newName.isBlank()) {
            payload.put("new_name", newName.trim());
        }
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(payload);
        } catch (IOException e) {
            throw new ElevenLabsException("Failed to serialize add-voice request: " + e.getMessage(), e, false);
        }
        String path = "/v1/voices/add/" + urlEncode(publicOwnerId.trim()) + "/" + urlEncode(voiceId.trim());
        Response resp = executeWithRetry("add-voice", "POST", path, apiKey, body, "application/json", null, voiceId, 0);
        try {
            JsonNode root = mapper.readTree(resp.body() == null || resp.body().length == 0
                    ? "{}".getBytes(StandardCharsets.UTF_8) : resp.body());
            String addedId = root.path("voice_id").asText(voiceId);
            String addedName = root.path("name").asText(newName != null ? newName : voiceId);
            return new VoiceInfo(addedId, addedName, "shared", Map.of());
        } catch (IOException e) {
            throw new ElevenLabsException("Failed to parse add-voice response: " + e.getMessage(), e, false);
        }
    }

    /** Inspect user subscription / character quota when explicitly requested. */
    public Map<String, Object> subscriptionInfo() {
        String apiKey = requireApiKey();
        Response resp = executeWithRetry("subscription", "GET", "/v1/user/subscription", apiKey, null,
                "application/json", null, null, 0);
        try {
            JsonNode root = mapper.readTree(resp.body());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("tier", root.path("tier").asText("unknown"));
            out.put("characterCount", root.path("character_count").asLong(0));
            out.put("characterLimit", root.path("character_limit").asLong(0));
            out.put("nextResetUnix", root.path("next_character_count_reset_unix").asLong(0));
            return out;
        } catch (IOException e) {
            throw new ElevenLabsException("Failed to parse subscription info: " + e.getMessage(), e, false);
        }
    }

    // ---------------------------------------------------------------- internals

    private AudioResult executeAudioPost(String operation, String path, String apiKey, Map<String, Object> payload,
                                         String modelId, String voiceId, int charCount) {
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(payload);
        } catch (IOException e) {
            throw new ElevenLabsException("Failed to serialize ElevenLabs request: " + e.getMessage(), e, false);
        }
        long started = System.currentTimeMillis();
        Response resp = executeWithRetry(operation, "POST", path, apiKey, body, "audio/mpeg", modelId, voiceId, charCount);
        long latency = System.currentTimeMillis() - started;
        if (resp.body() == null || resp.body().length < 32) {
            throw new ElevenLabsException("ElevenLabs returned empty audio response", resp.statusCode(), false, null,
                    resp.header("request-id").orElse(null));
        }
        String contentType = resp.header("content-type").orElse("audio/mpeg");
        String requestId = resp.header("request-id").orElse(null);
        Integer charCost = parseInteger(resp.header("character-cost").or(() -> resp.header("x-character-count")).orElse(null));
        return new AudioResult(resp.body(), contentType, requestId, charCost, modelId, latency);
    }

    private Response executeWithRetry(String operation, String method, String path, String apiKey, byte[] body,
                                      String accept, String modelId, String voiceId, int charCount) {
        URI uri = URI.create(props.effectiveBaseUrl() + path);
        Duration timeout = Duration.ofSeconds(props.effectiveReadTimeoutSeconds());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("xi-api-key", apiKey);
        headers.put("Accept", accept);
        if (body != null) headers.put("Content-Type", "application/json");

        int maxRetries = props.effectiveMaxRetries();
        ElevenLabsException lastError = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            long started = System.currentTimeMillis();
            try {
                Response resp = transport.send(method, uri, headers, body, timeout);
                long latency = System.currentTimeMillis() - started;
                String requestId = resp.header("request-id").orElse(null);
                Integer reportedCost = parseInteger(resp.header("character-cost")
                        .or(() -> resp.header("x-character-count")).orElse(null));

                if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                    log.info("ElevenLabs {} succeeded status={} latencyMs={} chars={} reportedCost={} requestId={}",
                            operation, resp.statusCode(), latency, charCount, reportedCost, requestId);
                    recordUsage(new UsageRecord(Instant.now(), operation, modelId, voiceId, charCount,
                            reportedCost, resp.statusCode(), latency, requestId, true, null));
                    return resp;
                }

                String detail = sanitizeErrorDetail(resp.body(), apiKey);
                boolean rateLimited = resp.statusCode() == 429;
                boolean serverError = resp.statusCode() >= 500 && resp.statusCode() < 600;
                boolean retryable = rateLimited || serverError;
                Long retryAfterSec = parseRetryAfterSeconds(resp.header("retry-after").orElse(null));
                String msg = "ElevenLabs " + operation + " HTTP " + resp.statusCode()
                        + (detail.isBlank() ? "" : ": " + detail);
                lastError = new ElevenLabsException(msg, resp.statusCode(), retryable, retryAfterSec, requestId);

                log.warn("ElevenLabs {} failed attempt={}/{} status={} retryable={} latencyMs={} requestId={} detail={}",
                        operation, attempt + 1, maxRetries + 1, resp.statusCode(), retryable, latency, requestId, detail);

                if (!retryable || attempt >= maxRetries) {
                    recordUsage(new UsageRecord(Instant.now(), operation, modelId, voiceId, charCount,
                            reportedCost, resp.statusCode(), latency, requestId, false, msg));
                    throw lastError;
                }
                long waitMs = computeBackoffMs(attempt, retryAfterSec);
                sleeper.sleep(waitMs);
            } catch (ElevenLabsException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                String msg = "ElevenLabs " + operation + " interrupted";
                recordUsage(new UsageRecord(Instant.now(), operation, modelId, voiceId, charCount,
                        null, 0, System.currentTimeMillis() - started, null, false, msg));
                throw new ElevenLabsException(msg, e, false);
            } catch (IOException e) {
                long latency = System.currentTimeMillis() - started;
                String safeErr = redactKey(e.getMessage(), apiKey);
                lastError = new ElevenLabsException("ElevenLabs " + operation + " network error: " + safeErr, e, true);
                log.warn("ElevenLabs {} network error attempt={}/{} latencyMs={}: {}",
                        operation, attempt + 1, maxRetries + 1, latency, safeErr);
                if (attempt >= maxRetries) {
                    recordUsage(new UsageRecord(Instant.now(), operation, modelId, voiceId, charCount,
                            null, 0, latency, null, false, lastError.getMessage()));
                    throw lastError;
                }
                try {
                    sleeper.sleep(computeBackoffMs(attempt, null));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new ElevenLabsException("ElevenLabs " + operation + " interrupted during retry", ie, false);
                }
            }
        }
        throw lastError != null ? lastError
                : new ElevenLabsException("ElevenLabs " + operation + " failed", 0, false, null, null);
    }

    private String requireApiKey() {
        String key = props.resolveApiKey();
        if (key == null || key.isBlank()) {
            throw new ElevenLabsException(
                    "ELEVENLABS_API_KEY environment variable is not set; local assets still work without an API key",
                    401, false, null, null);
        }
        return key;
    }

    private void recordUsage(UsageRecord record) {
        recentUsage.add(record);
        while (recentUsage.size() > 500) {
            recentUsage.removeFirst();
        }
    }

    private static boolean supportsLanguageCode(String modelId) {
        if (modelId == null) return false;
        String lower = modelId.toLowerCase(java.util.Locale.ROOT);
        // Turbo/Flash v2.5, v3 and v4 accept ISO language_code; multilingual_v2 detects language from text.
        return lower.contains("turbo_v2_5") || lower.contains("flash_v2_5")
                || lower.contains("v3") || lower.contains("v4");
    }

    private static long computeBackoffMs(int attempt, Long retryAfterSec) {
        if (retryAfterSec != null && retryAfterSec > 0) {
            return Math.min(MAX_RETRY_BACKOFF_MS, retryAfterSec * 1000L);
        }
        long exp = 600L * (1L << Math.min(attempt, 4));
        return Math.min(MAX_RETRY_BACKOFF_MS, exp);
    }

    private static Long parseRetryAfterSeconds(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseInteger(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String sanitizeErrorDetail(byte[] body, String apiKey) {
        if (body == null || body.length == 0) return "";
        String raw = new String(body, StandardCharsets.UTF_8).trim();
        try {
            JsonNode node = mapper.readTree(raw);
            JsonNode detail = node.path("detail");
            if (detail.isObject() && detail.has("message")) {
                raw = detail.path("message").asText(raw);
            } else if (detail.isTextual()) {
                raw = detail.asText();
            } else if (node.has("message")) {
                raw = node.path("message").asText(raw);
            }
        } catch (Exception ignored) {
            // keep raw snippet
        }
        raw = redactKey(raw, apiKey);
        return raw.length() > 260 ? raw.substring(0, 257) + "..." : raw;
    }

    private static String redactKey(String text, String apiKey) {
        if (text == null) return "";
        if (apiKey == null || apiKey.isBlank()) return text;
        return text.replace(apiKey, "<redacted>");
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
