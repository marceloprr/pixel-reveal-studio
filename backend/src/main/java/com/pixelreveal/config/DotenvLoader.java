package com.pixelreveal.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Minimal {@code .env} loader (no third-party dependency).
 *
 * <p>Never logs or returns secret values. Existing process environment variables always win
 * over {@code .env} entries. Suitable for local development so Spring Boot and the batch CLI
 * can read {@code ELEVENLABS_API_KEY} from the repo-root {@code .env} file.
 */
public final class DotenvLoader {
    private static final Logger log = LoggerFactory.getLogger(DotenvLoader.class);

    private DotenvLoader() {}

    /**
     * Loads the first readable {@code .env} from common project locations into system properties
     * (only for keys that are not already present in the process environment or as a system property).
     *
     * @return absolute path of the loaded file, if any
     */
    public static Optional<Path> loadDefaultLocations() {
        String explicit = System.getenv("PIXEL_REVEAL_ENV_FILE");
        if (explicit == null || explicit.isBlank()) {
            explicit = System.getProperty("PIXEL_REVEAL_ENV_FILE");
        }
        if (explicit != null && !explicit.isBlank()) {
            return loadFile(Path.of(explicit.trim()));
        }

        Path cwd = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        Path[] candidates = {
                cwd.resolve(".env"),
                cwd.resolve("..").resolve(".env").normalize(),
                cwd.resolve("backend").resolve(".env")
        };
        for (Path candidate : candidates) {
            Optional<Path> loaded = loadFile(candidate);
            if (loaded.isPresent()) {
                return loaded;
            }
        }
        return Optional.empty();
    }

    /**
     * Parses {@code file} and applies non-empty KEY=VALUE pairs as system properties when the key
     * is not already set in the process environment.
     */
    public static Optional<Path> loadFile(Path file) {
        if (file == null) return Optional.empty();
        Path absolute = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) return Optional.empty();

        Map<String, String> parsed;
        try {
            parsed = parse(absolute);
        } catch (Exception e) {
            log.warn("Failed to parse env file at {} (values not logged): {}", absolute.getFileName(), e.getMessage());
            return Optional.empty();
        }

        int applied = 0;
        for (var e : parsed.entrySet()) {
            String key = e.getKey();
            String value = e.getValue();
            if (key == null || key.isBlank() || value == null) continue;
            if (hasProcessEnv(key)) continue;
            String existingProp = System.getProperty(key);
            if (existingProp != null && !existingProp.isBlank()) continue;
            System.setProperty(key, value);
            applied++;
        }
        log.info("Loaded {} variable(s) from env file {} (secrets not logged)", applied, absolute.getFileName());
        return Optional.of(absolute);
    }

    /** Parse KEY=VALUE lines; never log values. */
    public static Map<String, String> parse(Path file) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first) {
                    // Strip UTF-8 BOM if present.
                    if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                        line = line.substring(1);
                    }
                    first = false;
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                if (trimmed.startsWith("export ")) {
                    trimmed = trimmed.substring("export ".length()).trim();
                }
                int eq = trimmed.indexOf('=');
                if (eq <= 0) continue;
                String key = trimmed.substring(0, eq).trim();
                String value = trimmed.substring(eq + 1).trim();
                value = stripWrappingQuotes(value);
                if (!key.isEmpty()) {
                    out.put(key, value);
                }
            }
        }
        return out;
    }

    private static boolean hasProcessEnv(String key) {
        String env = System.getenv(key);
        return env != null && !env.isBlank();
    }

    private static String stripWrappingQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
