package com.pixelreveal.narration;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Helpers for expressive narration text with inline ElevenLabs audio tags (e.g. {@code [curious]},
 * {@code [playful]}, {@code [excited]}).
 *
 * <p>Audio tags are preserved only for ElevenLabs models that support them (such as {@code eleven_v3});
 * they are always stripped before display on screen or phrase-map word verification.
 */
public final class NarrationTextUtil {
    private NarrationTextUtil() {}

    /** Matches inline square-bracket expression tags like [curious], [playful], [excited], [whispers]. */
    private static final Pattern AUDIO_TAG = Pattern.compile("\\[[a-zA-Z][a-zA-Z0-9 _-]{0,31}\\]");

    /** True when {@code modelId} supports inline expressive audio tags (Eleven v3 / v4 family). */
    public static boolean supportsAudioTags(String modelId) {
        if (modelId == null || modelId.isBlank()) return false;
        String lower = modelId.trim().toLowerCase(Locale.ROOT);
        return lower.equals("eleven_v3")
                || lower.startsWith("eleven_v3_")
                || lower.equals("eleven_v4")
                || lower.startsWith("eleven_v4_")
                || lower.contains("_v3")
                || lower.contains("_v4");
    }

    /** Strip inline audio tags so the text is clean for display, phrase verification or non-tag TTS models. */
    public static String stripAudioTags(String text) {
        if (text == null) return null;
        String cleaned = AUDIO_TAG.matcher(text).replaceAll(" ");
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    /** Prepare text for ElevenLabs TTS according to whether the configured model supports audio tags. */
    public static String prepareForTts(String text, String modelId) {
        if (text == null) return "";
        if (supportsAudioTags(modelId)) {
            return text.trim().replaceAll("\\s+", " ");
        }
        return stripAudioTags(text);
    }

    /** Short ISO-639-1 language code for ElevenLabs TTS requests (e.g. {@code en-US} -> {@code en}). */
    public static String languageCode(String locale) {
        if (locale == null || locale.isBlank()) return null;
        int dash = locale.indexOf('-');
        String base = dash > 0 ? locale.substring(0, dash) : locale;
        base = base.trim().toLowerCase(Locale.ROOT);
        return base.length() == 2 ? base : null;
    }
}
