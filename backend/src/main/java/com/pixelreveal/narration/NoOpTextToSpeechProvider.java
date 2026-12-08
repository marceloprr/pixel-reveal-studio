package com.pixelreveal.narration;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

@Component
public class NoOpTextToSpeechProvider implements TextToSpeechProvider {
    @Override public String id() { return "noop"; }
    @Override public boolean isAvailable() { return false; }
    @Override public Optional<Path> synthesize(String text, String language, Path outputFile) {
        return Optional.empty();
    }
}
