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

import java.nio.file.Path;

/** Force-regenerate soft Christmas celebration + confetti SFX only. */
public final class RegenChristmasCheerMain {
    private RegenChristmasCheerMain() {}

    public static void main(String[] args) throws Exception {
        DotenvLoader.loadDefaultLocations();
        Path repoRoot = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if ("backend".equalsIgnoreCase(String.valueOf(repoRoot.getFileName()))) {
            repoRoot = repoRoot.getParent();
        }
        Path resRoot = repoRoot.resolve("res");
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        AppProperties appProps = new AppProperties(
                new AppProperties.Storage(repoRoot.resolve("backend/data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 30, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString()));
        ElevenLabsProperties elProps = ElevenLabsProperties.defaults();
        if (!elProps.hasApiKey()) {
            System.err.println("FAIL: ELEVENLABS_API_KEY missing");
            System.exit(2);
            return;
        }
        FfmpegService ffmpeg = new FfmpegService(appProps);
        AudioAssetManager assets = new AudioAssetManager(appProps, new ElevenLabsClient(elProps, mapper), ffmpeg,
                new NarrationLibrary(resRoot.resolve("audio/narration"), ffmpeg), new LocalSfxLibrary(appProps), mapper);
        assets.init();
        ThemeAudioHints hints = ChristmasSceneTheme.INSTANCE.audioHints();
        String cheer = "Soft gentle kids Christmas cheer sound: warm quiet jingle bells, a soft happy sparkle, "
                + "light cuddly whoosh, cute and calm, no brass, no loud fanfare, no crowd yelling, no vocals.";
        String confetti = "Very soft Christmas confetti flutter for kids: airy paper rustle and tiny distant bell "
                + "sparkles, gentle and quiet.";
        assets.ensureSfxAsset(hints.celebrationSfx(), Category.OTHER_SFX, cheer, 2.0, 0.75, null, true, true,
                System.out::println);
        assets.ensureSfxAsset(hints.confettiSfx(), Category.OTHER_SFX, confetti, 1.0, 0.7, null, true, true,
                System.out::println);
        System.out.println("DONE");
    }
}
