package com.pixelreveal.narration;

import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Service
public class NarrationService {
    private final List<TextToSpeechProvider> providers;

    public NarrationService(List<TextToSpeechProvider> providers) {
        this.providers = providers;
    }

    public Optional<TextToSpeechProvider> activeProvider() {
        return providers.stream()
                .filter(TextToSpeechProvider::isAvailable)
                .filter(p -> !"noop".equals(p.id()))
                .min(Comparator.comparing(TextToSpeechProvider::id))
                .or(() -> providers.stream().filter(TextToSpeechProvider::isAvailable).findFirst());
    }

    public boolean isNarrationAvailable() {
        return activeProvider().filter(p -> !"noop".equals(p.id())).isPresent();
    }

    public Optional<Path> synthesize(String text, String language, Path outputFile) {
        return activeProvider().flatMap(p -> p.synthesize(text, language, outputFile));
    }
}
