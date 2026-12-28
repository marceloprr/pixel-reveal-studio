package com.pixelreveal.audio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pixelreveal.audio.AudioAssetManager.AssetRecord;
import com.pixelreveal.audio.AudioAssetManager.Category;
import com.pixelreveal.audio.AudioAssetManager.GenerationResult;
import com.pixelreveal.audio.AudioAssetManager.PlannedAsset;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.elevenlabs.ElevenLabsClient;
import com.pixelreveal.elevenlabs.ElevenLabsClient.Response;
import com.pixelreveal.elevenlabs.ElevenLabsClient.VoiceSettings;
import com.pixelreveal.elevenlabs.ElevenLabsProperties;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.rendering.FfmpegService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AudioAssetManagerTest {
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private AppProperties props(Path resRoot) {
        return new AppProperties(
                new AppProperties.Storage(resRoot.resolve("data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 5, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString())
        );
    }

    private ElevenLabsProperties elProps(String key) {
        return new ElevenLabsProperties(
                "https://api.elevenlabs.io", key, 5, 10, 1, 20,
                "eleven_multilingual_v2", "eleven_text_to_sound_v2", "mp3_44100_128",
                Map.of("en-US", "voice-en", "pt-BR", "voice-pt")
        );
    }

    static byte[] validSineWavBytes(int durationMs, double freqHz) {
        int sr = 48_000;
        int samples = sr * durationMs / 1000;
        int dataBytes = samples * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes());
        buf.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(sr).putInt(sr * 2).putShort((short) 2).putShort((short) 16);
        buf.put("data".getBytes()).putInt(dataBytes);
        for (int i = 0; i < samples; i++) {
            short v = (short) Math.round(0.35 * 32767 * Math.sin(2 * Math.PI * freqHz * i / sr));
            buf.putShort(v);
        }
        return buf.array();
    }

    @Test
    void reusesExistingLocalAssetsWithoutApiKeyAndZeroCalls(@TempDir Path temp) throws Exception {
        Path resRoot = temp.resolve("res");
        Path existingClip = resRoot.resolve("audio/narration/en-US/turtle/reveal.wav");
        Files.createDirectories(existingClip.getParent());
        Files.write(existingClip, validSineWavBytes(250, 440.0));

        AtomicInteger apiCalls = new AtomicInteger();
        ElevenLabsClient client = new ElevenLabsClient(elProps(""), mapper,
                (m, u, h, b, t) -> {
                    apiCalls.incrementAndGet();
                    return new Response(200, Map.of(), new byte[0]);
                }, ms -> {});

        AppProperties appProps = props(resRoot);
        FfmpegService ffmpeg = new FfmpegService(appProps);
        NarrationLibrary narration = new NarrationLibrary(resRoot.resolve("audio/narration"), ffmpeg);
        LocalSfxLibrary sfx = new LocalSfxLibrary(appProps);
        AudioAssetManager manager = new AudioAssetManager(appProps, client, ffmpeg, narration, sfx, mapper);
        manager.init();

        String hash = AudioAssetManager.computeSettingsHash("tts", "It's a turtle!", "en-US", "voice-en",
                "eleven_multilingual_v2", VoiceSettings.defaults(), null, null, false);
        assertEquals("REUSE", manager.evaluateAssetStatus("narration/en-US/turtle/reveal.wav", hash, false));

        PlannedAsset planned = new PlannedAsset(
                "narration/en-US/turtle/reveal.wav", Category.CHARACTER_NARRATION, "en-US", "reveal", "turtle",
                "It's a turtle!", "voice-en", "eleven_multilingual_v2", VoiceSettings.defaults(),
                null, null, false, hash, "REUSE");

        GenerationResult result = manager.generatePlannedAssets(List.of(planned), false, 10, null);
        assertEquals(1, result.reused);
        assertEquals(0, result.generated);
        assertEquals(0, result.totalApiRequests);
        assertEquals(0, apiCalls.get());
    }

    @Test
    void generatesMissingAssetReusesOnRepeatAndInvalidatesWhenTextChanges(@TempDir Path temp) throws Exception {
        Path resRoot = temp.resolve("res");
        byte[] wavBytes = validSineWavBytes(250, 440.0);
        AtomicInteger apiCalls = new AtomicInteger();
        ElevenLabsClient client = new ElevenLabsClient(elProps("test-key"), mapper,
                (m, u, h, b, t) -> {
                    apiCalls.incrementAndGet();
                    return new Response(200, Map.of("request-id", List.of("req-" + apiCalls.get())), wavBytes);
                }, ms -> {});

        AppProperties appProps = props(resRoot);
        FfmpegService ffmpeg = new FfmpegService(appProps);
        NarrationLibrary narration = new NarrationLibrary(resRoot.resolve("audio/narration"), ffmpeg);
        LocalSfxLibrary sfx = new LocalSfxLibrary(appProps);
        AudioAssetManager manager = new AudioAssetManager(appProps, client, ffmpeg, narration, sfx, mapper);
        manager.init();

        String rel = "narration/pt-BR/turtle/reveal.wav";
        String textV1 = "[excited] É uma tartaruga!";
        String hashV1 = AudioAssetManager.computeSettingsHash("tts", textV1, "pt-BR", "voice-pt",
                "eleven_multilingual_v2", VoiceSettings.defaults(), null, null, false);

        assertEquals("MISSING", manager.evaluateAssetStatus(rel, hashV1, true));

        // 1st run generates once
        AssetRecord rec1 = manager.ensureNarrationAsset(rel, Category.CHARACTER_NARRATION, "pt-BR", "reveal",
                "turtle", textV1, "voice-pt", "eleven_multilingual_v2", VoiceSettings.defaults(), false, null);
        assertTrue(rec1.validated);
        assertTrue(rec1.durationMs > 100);
        assertEquals(1, apiCalls.get());
        assertTrue(Files.isRegularFile(resRoot.resolve("audio").resolve(rel)));

        // Repeat run reuses with ZERO additional API calls
        assertEquals("REUSE", manager.evaluateAssetStatus(rel, hashV1, true));
        AssetRecord rec2 = manager.ensureNarrationAsset(rel, Category.CHARACTER_NARRATION, "pt-BR", "reveal",
                "turtle", textV1, "voice-pt", "eleven_multilingual_v2", VoiceSettings.defaults(), false, null);
        assertEquals(rec1.settingsHash, rec2.settingsHash);
        assertEquals(1, apiCalls.get(), "Repeat run must make zero ElevenLabs API calls");

        // Changing text invalidates cache -> OUTDATED -> regenerates cleanly
        String textV2 = "[excited] Olha só, é uma tartaruga!";
        String hashV2 = AudioAssetManager.computeSettingsHash("tts", textV2, "pt-BR", "voice-pt",
                "eleven_multilingual_v2", VoiceSettings.defaults(), null, null, false);
        assertEquals("OUTDATED", manager.evaluateAssetStatus(rel, hashV2, true));

        AssetRecord rec3 = manager.ensureNarrationAsset(rel, Category.CHARACTER_NARRATION, "pt-BR", "reveal",
                "turtle", textV2, "voice-pt", "eleven_multilingual_v2", VoiceSettings.defaults(), false, null);
        assertEquals(hashV2, rec3.settingsHash);
        assertEquals(2, apiCalls.get());
    }

    @Test
    void deduplicatesConcurrentRequestsAndRespectsApprovalFilter(@TempDir Path temp) throws Exception {
        Path resRoot = temp.resolve("res");
        byte[] wavBytes = validSineWavBytes(250, 520.0);
        AtomicInteger apiCalls = new AtomicInteger();
        CountDownLatch insideTransport = new CountDownLatch(1);
        CountDownLatch releaseTransport = new CountDownLatch(1);

        ElevenLabsClient client = new ElevenLabsClient(elProps("test-key"), mapper,
                (m, u, h, b, t) -> {
                    apiCalls.incrementAndGet();
                    insideTransport.countDown();
                    try { releaseTransport.await(); } catch (InterruptedException ignored) {}
                    return new Response(200, Map.of("request-id", List.of("req-dedup")), wavBytes);
                }, ms -> {});

        AppProperties appProps = props(resRoot);
        FfmpegService ffmpeg = new FfmpegService(appProps);
        NarrationLibrary narration = new NarrationLibrary(resRoot.resolve("audio/narration"), ffmpeg);
        LocalSfxLibrary sfx = new LocalSfxLibrary(appProps);
        AudioAssetManager manager = new AudioAssetManager(appProps, client, ffmpeg, narration, sfx, mapper);
        manager.init();

        String rel = "sfx/painting/bubble-pop-01.wav";
        CompletableFuture<AssetRecord> f1 = CompletableFuture.supplyAsync(() ->
                manager.ensureSfxAsset(rel, Category.PAINTING_SFX, "Soft bubble pop", 0.5, 0.5, null, false, false, null));
        insideTransport.await();
        CompletableFuture<AssetRecord> f2 = CompletableFuture.supplyAsync(() ->
                manager.ensureSfxAsset(rel, Category.PAINTING_SFX, "Soft bubble pop", 0.5, 0.5, null, false, false, null));
        releaseTransport.countDown();

        AssetRecord a1 = f1.get();
        AssetRecord a2 = f2.get();
        assertEquals(1, apiCalls.get(), "Concurrent requests for same asset must deduplicate to 1 API call");
        assertEquals(a1.settingsHash, a2.settingsHash);

        // Approval / rejection filtering
        Path assetPath = resRoot.resolve("audio").resolve(rel);
        assertTrue(manager.isApprovedPath(assetPath));
        manager.setApproved(rel, false);
        assertFalse(manager.isApprovedPath(assetPath));
        assertTrue(sfx.approvedFilesForPacks(List.of("bubble-pop")).isEmpty(),
                "Rejected painting variation must not be auto-selected during rendering");
        manager.setApproved(rel, true);
        assertEquals(1, sfx.approvedFilesForPacks(List.of("bubble-pop")).size());
    }
}
