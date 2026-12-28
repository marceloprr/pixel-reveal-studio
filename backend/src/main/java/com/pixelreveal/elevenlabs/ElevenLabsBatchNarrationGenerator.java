package com.pixelreveal.elevenlabs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pixelreveal.audio.AudioAssetManager;
import com.pixelreveal.audio.AudioAssetManager.GenerationResult;
import com.pixelreveal.audio.LocalSfxLibrary;
import com.pixelreveal.audio.ManifestAudioPlanner;
import com.pixelreveal.batch.BatchConfigResolver;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedManifest;
import com.pixelreveal.batch.BatchPathService;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.config.DotenvLoader;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.rendering.FfmpegService;
import com.pixelreveal.storage.StorageService;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Plans and generates missing/outdated ElevenLabs narration assets for a batch manifest.
 *
 * <pre>
 *   mvnw.cmd -q compile exec:java "-Dexec.mainClass=com.pixelreveal.elevenlabs.ElevenLabsBatchNarrationGenerator"
 * </pre>
 */
public final class ElevenLabsBatchNarrationGenerator {
    private ElevenLabsBatchNarrationGenerator() {}

    public static void main(String[] args) throws Exception {
        DotenvLoader.loadDefaultLocations();

        Path repoRoot = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if (repoRoot.getFileName() != null && "backend".equalsIgnoreCase(repoRoot.getFileName().toString())) {
            repoRoot = repoRoot.getParent();
        }
        Path resRoot = repoRoot.resolve("res");
        String manifestName = args.length > 0 ? args[0] : "kids-favorites-levels_20261212.json";
        Path manifestPath = resRoot.resolve(manifestName);
        if (!Files.isRegularFile(manifestPath)) {
            System.err.println("Manifest not found: " + manifestPath);
            System.exit(2);
            return;
        }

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
        System.out.println("Model=" + elProps.effectiveTtsModel(null)
                + " voiceEn=" + elProps.defaultVoiceFor("en-US")
                + " voicePt=" + elProps.defaultVoiceFor("pt-BR"));

        StorageService storage = new StorageService(appProps, mapper);
        storage.init();
        LocalizationService localization = new LocalizationService();
        ChannelProfileService profiles = new ChannelProfileService(storage, localization);
        profiles.seed();

        FfmpegService ffmpeg = new FfmpegService(appProps);
        NarrationLibrary narration = new NarrationLibrary(resRoot.resolve("audio/narration"), ffmpeg);
        LocalSfxLibrary sfx = new LocalSfxLibrary(appProps);
        ElevenLabsClient client = new ElevenLabsClient(elProps, mapper);
        AudioAssetManager assets = new AudioAssetManager(appProps, client, ffmpeg, narration, sfx, mapper);
        assets.init();
        ManifestAudioPlanner planner = new ManifestAudioPlanner(assets);

        BatchPathService paths = new BatchPathService(appProps);
        BatchConfigResolver resolver = new BatchConfigResolver(mapper, paths, appProps, profiles);
        ResolvedManifest resolved = resolver.resolveFile(manifestPath);
        if (!resolved.valid()) {
            System.err.println("Manifest errors:");
            resolved.errors.forEach(e -> System.err.println("  - " + e));
            resolved.projects.forEach(p -> p.errors.forEach(e -> System.err.println("  [" + p.id + "] " + e)));
            System.exit(2);
            return;
        }
        resolved.warnings.forEach(w -> System.out.println("WARN: " + w));

        var plan = planner.plan(resolved);
        System.out.println("Planned assets=" + plan.report().totalAssets
                + " reuse=" + plan.report().existingCount
                + " missing=" + plan.report().missingCount
                + " outdated=" + plan.report().outdatedCount
                + " estRequests=" + plan.report().estimatedApiRequests
                + " estChars=" + plan.report().estimatedCharacters);
        System.out.println(plan.report().costEstimateNote);
        plan.report().missingAssets.forEach(a ->
                System.out.println("  MISSING " + a.relativePath() + " :: " + a.textOrPrompt()));
        plan.report().outdatedAssets.forEach(a ->
                System.out.println("  OUTDATED " + a.relativePath() + " :: " + a.textOrPrompt()));

        boolean force = false;
        for (String a : args) {
            if ("--force".equalsIgnoreCase(a) || "force".equalsIgnoreCase(a)) force = true;
        }
        if (!force && plan.report().estimatedApiRequests <= 0) {
            System.out.println("Nothing to generate — all assets ready.");
            return;
        }

        System.out.println("Generating " + (force ? "ALL planned (force)" : "missing/outdated") + " narration assets...");
        GenerationResult result = planner.generateMissing(resolved, force, msg -> System.out.println("  " + msg));
        System.out.println("Generated=" + result.generated
                + " reused=" + result.reused
                + " failed=" + result.failed
                + " apiCalls=" + result.totalApiRequests
                + " chars=" + result.totalCharacters);
        if (result.failed > 0) {
            result.errors.forEach(e -> System.err.println("ERR: " + e));
            System.exit(1);
        }
        System.out.println("DONE");
    }
}
