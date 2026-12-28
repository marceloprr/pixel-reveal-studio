package com.pixelreveal.theme;

import com.pixelreveal.audio.ProceduralSoundGenerator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes original (non-copyrighted) Christmas WAV assets under the trusted resource root.
 * Safe to call repeatedly — existing readable files are left untouched.
 */
public final class ChristmasAudioAssets {
    private ChristmasAudioAssets() {}

    public record Report(List<String> created, List<String> reused, List<String> missingHints) {}

    public static Report ensurePresent(Path resourceRoot) throws IOException {
        return ensurePresent(resourceRoot, new ProceduralSoundGenerator());
    }

    public static Report ensurePresent(Path resourceRoot, ProceduralSoundGenerator sounds) throws IOException {
        List<String> created = new ArrayList<>();
        List<String> reused = new ArrayList<>();
        ThemeAudioHints hints = ChristmasSceneTheme.INSTANCE.audioHints();
        Map<String, byte[]> assets = new LinkedHashMap<>();
        assets.put(hints.soundtrackFile(), sounds.generateChristmasBgm(16.0, 0.22));
        assets.put(hints.quizClueSfx(), sounds.generateChristmasSfx("quiz-clue", 1.0, 0.55, 11));
        assets.put(hints.colorCompletionSfx(), sounds.generateChristmasSfx("color-completion", 1.0, 0.55, 22));
        assets.put(hints.countdownSfx(), sounds.generateChristmasSfx("countdown", 1.0, 0.55, 33));
        assets.put(hints.celebrationSfx(), sounds.generateChristmasSfx("celebration", 1.0, 0.55, 44));
        assets.put(hints.finalRevealSfx(), sounds.generateChristmasSfx("final-reveal", 1.0, 0.55, 55));
        assets.put(hints.confettiSfx(), sounds.generateChristmasSfx("confetti", 1.0, 0.45, 66));

        for (var e : assets.entrySet()) {
            Path file = resourceRoot.resolve(e.getKey()).normalize();
            if (Files.isRegularFile(file) && Files.size(file) > 44) {
                reused.add(e.getKey());
                continue;
            }
            Files.createDirectories(file.getParent());
            sounds.writeWav(file, e.getValue());
            created.add(e.getKey());
        }
        return new Report(List.copyOf(created), List.copyOf(reused), List.of());
    }
}
