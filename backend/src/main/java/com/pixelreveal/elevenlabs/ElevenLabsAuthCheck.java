package com.pixelreveal.elevenlabs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.config.DotenvLoader;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One-shot authentication / voice discovery check (no paid TTS or SFX generation).
 *
 * <pre>
 *   mvnw.cmd -q exec:java -Dexec.mainClass=com.pixelreveal.elevenlabs.ElevenLabsAuthCheck
 * </pre>
 */
public final class ElevenLabsAuthCheck {
    private ElevenLabsAuthCheck() {}

    public static void main(String[] args) {
        DotenvLoader.loadDefaultLocations();
        ElevenLabsProperties props = ElevenLabsProperties.defaults();
        if (!props.hasApiKey()) {
            System.err.println("FAIL: ELEVENLABS_API_KEY is not configured (.env or process environment).");
            System.exit(2);
            return;
        }

        String key = props.resolveApiKey();
        String last4 = key.length() <= 4 ? "****" : key.substring(key.length() - 4);
        System.out.println("OK: API key configured (ends with " + last4 + ").");
        System.out.println("Base URL: " + props.effectiveBaseUrl());

        ElevenLabsClient client = new ElevenLabsClient(props, new ObjectMapper());
        try {
            Map<String, Object> sub = client.subscriptionInfo();
            System.out.println("Subscription:");
            System.out.println("  tier=" + sub.get("tier"));
            System.out.println("  characters=" + sub.get("characterCount") + " / " + sub.get("characterLimit"));

            List<ElevenLabsClient.VoiceInfo> voices = client.listVoices();
            System.out.println("Voices available: " + voices.size());
            int shown = 0;
            for (ElevenLabsClient.VoiceInfo v : voices) {
                String lang = v.labels() != null ? v.labels().getOrDefault("language", "") : "";
                String accent = v.labels() != null ? v.labels().getOrDefault("accent", "") : "";
                System.out.printf(Locale.ROOT, "  - %s  id=%s  category=%s  language=%s  accent=%s%n",
                        safe(v.name()), safe(v.voiceId()), safe(v.category()), safe(lang), safe(accent));
                shown++;
                if (shown >= 40) {
                    System.out.println("  ... (" + (voices.size() - shown) + " more)");
                    break;
                }
            }
            System.out.println("Auth check succeeded (voices + subscription only; no TTS/SFX generated).");
            System.exit(0);
        } catch (ElevenLabsException e) {
            System.err.println("FAIL: ElevenLabs API error HTTP " + e.statusCode() + ": " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            System.err.println("FAIL: " + e.getMessage());
            System.exit(1);
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('\r', ' ');
    }
}
