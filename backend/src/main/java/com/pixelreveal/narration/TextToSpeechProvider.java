package com.pixelreveal.narration;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Extension point for local/OS/external TTS providers.
 * MVP remains fully functional without narration.
 */
public interface TextToSpeechProvider {
    String id();
    boolean isAvailable();
    Optional<Path> synthesize(String text, String language, Path outputFile);
}
