package com.pixelreveal.elevenlabs;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * Configuration for ElevenLabs API integration.
 *
 * <p>The API key is sourced exclusively from the {@code ELEVENLABS_API_KEY} environment variable
 * (via Spring property binding or direct env lookup) and must never be serialized, logged or
 * exposed to the frontend or batch JSON files.
 */
@ConfigurationProperties(prefix = "pixelreveal.elevenlabs")
public record ElevenLabsProperties(
        String baseUrl,
        String apiKey,
        int connectTimeoutSeconds,
        int readTimeoutSeconds,
        int maxRetries,
        int maxRequestsPerBatch,
        String defaultTtsModel,
        String defaultSfxModel,
        String defaultOutputFormat,
        Map<String, String> defaultVoices
) {
    public static final String DEFAULT_BASE_URL = "https://api.elevenlabs.io";
    public static final String DEFAULT_TTS_MODEL = "eleven_v4";
    public static final String DEFAULT_SFX_MODEL = "eleven_text_to_sound_v2";
    public static final String DEFAULT_OUTPUT_FORMAT = "mp3_44100_128";

    public static ElevenLabsProperties defaults() {
        return new ElevenLabsProperties(
                DEFAULT_BASE_URL,
                firstNonBlank(System.getenv("ELEVENLABS_API_KEY"), System.getProperty("ELEVENLABS_API_KEY")),
                10,
                45,
                3,
                50,
                firstNonBlank(System.getenv("ELEVENLABS_TTS_MODEL"), System.getProperty("ELEVENLABS_TTS_MODEL"), DEFAULT_TTS_MODEL),
                firstNonBlank(System.getenv("ELEVENLABS_SFX_MODEL"), System.getProperty("ELEVENLABS_SFX_MODEL"), DEFAULT_SFX_MODEL),
                DEFAULT_OUTPUT_FORMAT,
                Map.of(
                        "en-US", nullToEmpty(firstNonBlank(System.getenv("ELEVENLABS_VOICE_EN_US"), System.getProperty("ELEVENLABS_VOICE_EN_US"))),
                        "pt-BR", nullToEmpty(firstNonBlank(System.getenv("ELEVENLABS_VOICE_PT_BR"), System.getProperty("ELEVENLABS_VOICE_PT_BR")))
                )
        );
    }

    public String effectiveBaseUrl() {
        String raw = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    /**
     * Resolves API key from Spring config, process environment, or system property
     * (populated from repo-root {@code .env} by {@code DotenvLoader}). Never log the result.
     */
    public String resolveApiKey() {
        if (apiKey != null && !apiKey.isBlank()) {
            return apiKey.trim();
        }
        return firstNonBlank(System.getenv("ELEVENLABS_API_KEY"), System.getProperty("ELEVENLABS_API_KEY"));
    }

    public boolean hasApiKey() {
        return resolveApiKey() != null;
    }

    public int effectiveConnectTimeoutSeconds() {
        return connectTimeoutSeconds > 0 ? connectTimeoutSeconds : 10;
    }

    public int effectiveReadTimeoutSeconds() {
        return readTimeoutSeconds > 0 ? readTimeoutSeconds : 45;
    }

    public int effectiveMaxRetries() {
        return Math.max(0, Math.min(5, maxRetries >= 0 ? maxRetries : 3));
    }

    public int effectiveMaxRequestsPerBatch() {
        return maxRequestsPerBatch > 0 ? maxRequestsPerBatch : 50;
    }

    public String effectiveTtsModel(String override) {
        if (override != null && !override.isBlank()) return override.trim();
        return defaultTtsModel == null || defaultTtsModel.isBlank() ? DEFAULT_TTS_MODEL : defaultTtsModel.trim();
    }

    public String effectiveSfxModel(String override) {
        if (override != null && !override.isBlank()) return override.trim();
        return defaultSfxModel == null || defaultSfxModel.isBlank() ? DEFAULT_SFX_MODEL : defaultSfxModel.trim();
    }

    public String effectiveOutputFormat(String override) {
        if (override != null && !override.isBlank()) return override.trim();
        return defaultOutputFormat == null || defaultOutputFormat.isBlank() ? DEFAULT_OUTPUT_FORMAT : defaultOutputFormat.trim();
    }

    public String defaultVoiceFor(String locale) {
        if (defaultVoices == null || locale == null) return null;
        String exact = defaultVoices.get(locale);
        if (exact != null && !exact.isBlank()) return exact.trim();
        String lower = locale.toLowerCase(java.util.Locale.ROOT);
        for (var e : defaultVoices.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(lower) && e.getValue() != null && !e.getValue().isBlank()) {
                return e.getValue().trim();
            }
        }
        return null;
    }

    /** Never include the API key in {@code toString()} output. */
    @Override
    public String toString() {
        return "ElevenLabsProperties[baseUrl=" + effectiveBaseUrl()
                + ", apiKey=" + (hasApiKey() ? "<configured>" : "<missing>")
                + ", connectTimeoutSeconds=" + effectiveConnectTimeoutSeconds()
                + ", readTimeoutSeconds=" + effectiveReadTimeoutSeconds()
                + ", maxRetries=" + effectiveMaxRetries()
                + ", maxRequestsPerBatch=" + effectiveMaxRequestsPerBatch()
                + ", defaultTtsModel=" + effectiveTtsModel(null)
                + ", defaultSfxModel=" + effectiveSfxModel(null) + "]";
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
