package com.pixelreveal.theme;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pixelreveal.audio.AudioAssetManager;
import com.pixelreveal.audio.AudioAssetManager.Category;
import com.pixelreveal.audio.LocalSfxLibrary;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.config.DotenvLoader;
import com.pixelreveal.elevenlabs.ElevenLabsClient;
import com.pixelreveal.elevenlabs.ElevenLabsProperties;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.rendering.FfmpegService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Force-regenerates Christmas soundtrack + seasonal SFX via ElevenLabs Sound Effects API,
 * including the christmas-pop painting pack. No procedural / local synthesis.
 *
 * <pre>
 *   mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.pixelreveal.theme.ChristmasElevenLabsAudioMain"
 * </pre>
 */
public final class ChristmasElevenLabsAudioMain {
    private ChristmasElevenLabsAudioMain() {}

    public static void main(String[] args) throws Exception {
        DotenvLoader.loadDefaultLocations();

        Path repoRoot = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if (repoRoot.getFileName() != null && "backend".equalsIgnoreCase(repoRoot.getFileName().toString())) {
            repoRoot = repoRoot.getParent();
        }
        Path resRoot = repoRoot.resolve("res");

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        AppProperties appProps = new AppProperties(
                new AppProperties.Storage(repoRoot.resolve("backend/data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 30, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString())
        );
        ElevenLabsProperties elProps = ElevenLabsProperties.defaults();
        if (!elProps.hasApiKey()) {
            System.err.println("FAIL: ELEVENLABS_API_KEY is not configured");
            System.exit(2);
            return;
        }

        FfmpegService ffmpeg = new FfmpegService(appProps);
        NarrationLibrary narration = new NarrationLibrary(resRoot.resolve("audio/narration"), ffmpeg);
        LocalSfxLibrary sfx = new LocalSfxLibrary(appProps);
        ElevenLabsClient client = new ElevenLabsClient(elProps, mapper);
        AudioAssetManager assets = new AudioAssetManager(appProps, client, ffmpeg, narration, sfx, mapper);
        assets.init();

        ThemeAudioHints hints = ChristmasSceneTheme.INSTANCE.audioHints();
        Map<String, Spec> specs = new LinkedHashMap<>();
        specs.put(hints.soundtrackFile(), new Spec(
                Category.MUSIC,
                "Upbeat cheerful kids Christmas background music bed with soft jingle bells, "
                        + "sleigh bells, warm xylophone, pizzicato strings and a gentle bounce. "
                        + "Bright festive and playful, no vocals, loop-friendly, high quality studio recording.",
                18.0, 0.65, false));
        specs.put(hints.quizClueSfx(), new Spec(
                Category.OTHER_SFX,
                "Short cheerful Christmas quiz clue chime for kids: sparkling bells and a soft twinkle, cute and bright.",
                1.1, 0.7, true));
        specs.put(hints.colorCompletionSfx(), new Spec(
                Category.OTHER_SFX,
                "Short magical Christmas color-complete chime for kids: soft bell sparkle and warm twinkle.",
                1.0, 0.65, true));
        specs.put(hints.countdownSfx(), new Spec(
                Category.OTHER_SFX,
                "Tiny Christmas countdown tick for kids: soft jingle bell tap, short and clean.",
                0.7, 0.6, true));
        // Celebration + final-reveal intentionally reuse the animals playlist assets
        // (audio/sfx/celebration.mp3 and audio/sfx/final-reveal.mp3) — do not regenerate here.

        // Drop any leftover confetti asset so the mixer cannot overlay it.
        Path confetti = resRoot.resolve("audio/sfx/christmas/confetti.wav");
        if (Files.isRegularFile(confetti)) {
            Files.delete(confetti);
            System.out.println("Removed legacy confetti asset: " + confetti);
        }

        System.out.println("Generating Christmas ElevenLabs audio into " + resRoot.resolve("audio"));
        int ok = 0;
        int failed = 0;
        for (var e : specs.entrySet()) {
            String rel = e.getKey();
            if (rel == null || rel.isBlank()) continue;
            Spec spec = e.getValue();
            try {
                var rec = assets.ensureSfxAsset(rel, spec.category(), spec.prompt(), spec.durationSeconds(),
                        spec.promptInfluence(), null, spec.trimSilence(), true,
                        msg -> System.out.println("  " + msg));
                System.out.println("OK " + rel + " (" + rec.durationMs + " ms)");
                ok++;
            } catch (RuntimeException ex) {
                System.err.println("ERR " + rel + ": " + ex.getMessage());
                failed++;
            }
        }

        // Single painting hit only — multiple variations sound like random changing SFX.
        System.out.println("Generating single christmas-pop painting hit (ElevenLabs)...");
        try {
            var paint = assets.ensureSfxAsset(
                    "sfx/painting/christmas-pop-01.mp3",
                    Category.PAINTING_SFX,
                    "Tiny soft cute kids paint dab pop for a Christmas coloring video: gentle jelly bubble pop, "
                            + "short clean pleasant tap, high quality studio SFX, no click, no harsh noise, "
                            + "no bells, no whoosh.",
                    0.45,
                    0.75,
                    null,
                    true,
                    false,
                    msg -> System.out.println("  " + msg));
            System.out.println("OK " + paint.relativePath + " (" + paint.durationMs + " ms)");
            ok++;
            for (int i = 2; i <= 4; i++) {
                Path extra = resRoot.resolve(String.format("audio/sfx/painting/christmas-pop-%02d.mp3", i));
                if (Files.isRegularFile(extra)) {
                    Files.delete(extra);
                    System.out.println("Removed extra paint variation: " + extra.getFileName());
                }
            }
        } catch (RuntimeException ex) {
            System.err.println("ERR christmas-pop: " + ex.getMessage());
            failed++;
        }

        System.out.println("DONE ok=" + ok + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private record Spec(Category category, String prompt, Double durationSeconds, Double promptInfluence,
                        boolean trimSilence) {}
}
