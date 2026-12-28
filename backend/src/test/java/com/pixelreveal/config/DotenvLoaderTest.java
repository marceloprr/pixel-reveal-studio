package com.pixelreveal.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DotenvLoaderTest {

    @TempDir
    Path temp;

    @Test
    void parseIgnoresCommentsAndSupportsQuotes() throws Exception {
        Path env = temp.resolve(".env");
        Files.writeString(env, """
                # comment
                FOO=bar
                export QUOTED="hello world"
                EMPTY=
                """);
        Map<String, String> parsed = DotenvLoader.parse(env);
        assertEquals("bar", parsed.get("FOO"));
        assertEquals("hello world", parsed.get("QUOTED"));
        assertTrue(parsed.containsKey("EMPTY"));
        assertEquals("", parsed.get("EMPTY"));
        assertFalse(parsed.containsKey("# comment"));
    }

    @Test
    void loadFileDoesNotOverrideExistingSystemProperty() throws Exception {
        Path env = temp.resolve(".env");
        Files.writeString(env, "PIXEL_REVEAL_DOTENV_TEST_KEY=from-file\n");
        System.setProperty("PIXEL_REVEAL_DOTENV_TEST_KEY", "already-set");
        try {
            DotenvLoader.loadFile(env);
            assertEquals("already-set", System.getProperty("PIXEL_REVEAL_DOTENV_TEST_KEY"));
        } finally {
            System.clearProperty("PIXEL_REVEAL_DOTENV_TEST_KEY");
        }
    }

    @Test
    void loadFileAppliesMissingKeysAsSystemProperties() throws Exception {
        Path env = temp.resolve(".env");
        String key = "PIXEL_REVEAL_DOTENV_APPLY_" + System.nanoTime();
        Files.writeString(env, key + "=applied-value\n");
        try {
            assertTrue(DotenvLoader.loadFile(env).isPresent());
            assertEquals("applied-value", System.getProperty(key));
        } finally {
            System.clearProperty(key);
        }
    }
}
