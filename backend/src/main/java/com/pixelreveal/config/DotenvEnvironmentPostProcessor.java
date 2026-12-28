package com.pixelreveal.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Loads repo-root {@code .env} into the Spring {@link ConfigurableEnvironment} before
 * {@code application.yml} placeholders such as {@code ${ELEVENLABS_API_KEY:}} are resolved.
 *
 * <p>Process environment variables always take precedence. Secret values are never logged.
 */
public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {
    public static final String PROPERTY_SOURCE_NAME = "pixelrevealDotenv";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Optional<Path> loaded = DotenvLoader.loadDefaultLocations();
        if (loaded.isEmpty()) {
            return;
        }

        // Re-read via system properties applied by DotenvLoader (env already wins there).
        // Expose a small property source so Spring placeholders resolve even when the OS env is unset.
        Map<String, Object> map = new LinkedHashMap<>();
        putIfPresent(map, "ELEVENLABS_API_KEY");
        putIfPresent(map, "ELEVENLABS_BASE_URL");
        putIfPresent(map, "ELEVENLABS_TTS_MODEL");
        putIfPresent(map, "ELEVENLABS_SFX_MODEL");
        putIfPresent(map, "ELEVENLABS_VOICE_EN_US");
        putIfPresent(map, "ELEVENLABS_VOICE_PT_BR");
        putIfPresent(map, "SERVER_PORT");
        putIfPresent(map, "PIXEL_REVEAL_DATA");
        putIfPresent(map, "PIXEL_REVEAL_RESOURCES");
        putIfPresent(map, "FFMPEG_PATH");
        putIfPresent(map, "FFPROBE_PATH");

        if (map.isEmpty()) {
            return;
        }
        if (environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        // After systemEnvironment / systemProperties so real OS env still wins for Spring resolution.
        if (environment.getPropertySources().contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            environment.getPropertySources().addAfter(
                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    new MapPropertySource(PROPERTY_SOURCE_NAME, map));
        } else {
            environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, map));
        }
    }

    private static void putIfPresent(Map<String, Object> map, String key) {
        String fromEnv = System.getenv(key);
        if (fromEnv != null && !fromEnv.isBlank()) {
            // Already available via systemEnvironment; no need to duplicate.
            return;
        }
        String fromProp = System.getProperty(key);
        if (fromProp != null && !fromProp.isBlank()) {
            map.put(key, fromProp);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
