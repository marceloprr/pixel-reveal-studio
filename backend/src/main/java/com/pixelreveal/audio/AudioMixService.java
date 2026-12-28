package com.pixelreveal.audio;

import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.project.model.ProjectModels.SoundType;
import com.pixelreveal.rendering.FfmpegService;
import com.pixelreveal.theme.SeasonalThemes;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Mixes the timeline into a 48 kHz stereo WAV on dedicated buses:
 * background music, painting sound effects, quiz/countdown/reveal/celebration effects, and narration voice.
 *
 * <p>Implements smooth raised-cosine audio ducking (configurable attack/release, defaults 100 ms / 350 ms),
 * deterministic painting sound variation with non-consecutive selection and subtle pitch (±6%) / volume (±10%)
 * variation, and a linked look-ahead peak limiter to prevent clipping.
 */
@Service
public class AudioMixService {
    public static final String PROCEDURAL_KIDS_BGM = SeasonalThemes.PROCEDURAL_KIDS_BGM;
    public static final String PROCEDURAL_CHRISTMAS_BGM = SeasonalThemes.PROCEDURAL_CHRISTMAS_BGM;
    /** Music level under narration (fraction of music volume; 0.35 * 0.20 = 0.07). */
    static final float MUSIC_DUCK = 0.35f;
    /** Painting SFX level under narration (fraction of painting volume; 0.43 * 0.35 ≈ 0.15). */
    static final float PAINT_DUCK = 0.43f;
    /** Other SFX level under narration (light duck so quiz/countdown cues stay clear). */
    static final float SFX_DUCK = 0.65f;
    static final int DUCK_ATTACK_MS = 100;
    static final int DUCK_RELEASE_MS = 350;
    static final float LIMIT_CEILING = 0.89f; // -1 dBFS headroom for AAC

    private static final Logger log = LoggerFactory.getLogger(AudioMixService.class);
    private static final Set<EventType> NARRATED_TYPES = Set.of(
            EventType.INTRO_STARTED,
            EventType.QUESTION_DISPLAYED,
            EventType.QUIZ_MESSAGE_DISPLAYED,
            EventType.COUNTDOWN_STARTED,
            EventType.ANSWER_DISPLAYED,
            EventType.CELEBRATION_STARTED,
            EventType.ENGAGEMENT_DISPLAYED,
            EventType.OUTRO_STARTED
    );

    private final ProceduralSoundGenerator sounds;
    private final NarrationService narration;
    private final NarrationLibrary library;
    private final LocalSfxLibrary localSfx;
    private final FfmpegService ffmpeg;

    public AudioMixService(ProceduralSoundGenerator sounds, NarrationService narration) {
        this(sounds, narration, null, null, null);
    }

    public AudioMixService(ProceduralSoundGenerator sounds, NarrationService narration, NarrationLibrary library) {
        this(sounds, narration, library, null, null);
    }

    public AudioMixService(ProceduralSoundGenerator sounds, NarrationService narration, NarrationLibrary library,
                           LocalSfxLibrary localSfx) {
        this(sounds, narration, library, localSfx, null);
    }

    @Autowired
    public AudioMixService(ProceduralSoundGenerator sounds, NarrationService narration, NarrationLibrary library,
                           LocalSfxLibrary localSfx, FfmpegService ffmpeg) {
        this.sounds = sounds;
        this.narration = narration;
        this.library = library;
        this.localSfx = localSfx;
        this.ffmpeg = ffmpeg;
    }

    public Path mixTimeline(Timeline timeline, Path outputWav, int throttleMs) throws IOException {
        return mixTimeline(timeline, outputWav, throttleMs, null);
    }

    /** Event types that may carry a one-shot effect (procedural or local file). */
    private static final Set<EventType> SFX_TYPES = Set.of(
            EventType.CELL_PAINTED, EventType.CELEBRATION_STARTED, EventType.QUIZ_MESSAGE_DISPLAYED,
            EventType.IMAGE_REVEALED, EventType.PIXEL_ART_COMPLETED, EventType.FINAL_REVEAL_TRANSITION_STARTED,
            EventType.COUNTDOWN_STARTED, EventType.SOUND_PLAYED,
            EventType.COLOR_GROUP_STARTED, EventType.COLOR_GROUP_COMPLETED, EventType.TRANSITION_STARTED);

    /**
     * Renders the timeline to a 48 kHz 16-bit stereo WAV. Music keeps its stereo image, painting pops get
     * subtle deterministic variation and slight pan, narration sits cleanly in the center.
     */
    public Path mixTimeline(Timeline timeline, Path outputWav, int throttleMs, AudioSettings audio) throws IOException {
        float rate = ProceduralSoundGenerator.SAMPLE_RATE;
        int totalSamples = (int) ((timeline.durationMs / 1000.0) * rate) + (int) rate;
        float[] musicL = new float[totalSamples];
        float[] musicR = new float[totalSamples];
        float[] paintL = new float[totalSamples];
        float[] paintR = new float[totalSamples];
        float[] sfxL = new float[totalSamples];
        float[] sfxR = new float[totalSamples];
        float[] voice = new float[totalSamples];
        List<int[]> speech = new ArrayList<>();

        if (audio != null && !audio.muted && !mixSoundtrackFile(audio, musicL, musicR, timeline.durationMs)
                && audio.backgroundMusicAssetId != null && !audio.backgroundMusicAssetId.isBlank()) {
            String asset = audio.backgroundMusicAssetId;
            if (PROCEDURAL_KIDS_BGM.equals(asset) || "KIDS_BGM".equals(asset)) {
                byte[] bgm = sounds.generateKidsBgm(timeline.durationMs / 1000.0 + 1.0, audio.backgroundMusicVolume);
                overlayScaled(musicL, bgm, 0, 1.0);
                overlayScaled(musicR, bgm, 0, 1.0);
            } else if (PROCEDURAL_CHRISTMAS_BGM.equals(asset) || "CHRISTMAS_BGM".equals(asset)) {
                byte[] bgm = sounds.generateChristmasBgm(timeline.durationMs / 1000.0 + 1.0, audio.backgroundMusicVolume);
                overlayScaled(musicL, bgm, 0, 1.0);
                overlayScaled(musicR, bgm, 0, 1.0);
            }
        }

        if (audio != null && audio.narrationEnabled && !audio.muted) {
            if (NarrationLibrary.usesLocal(audio)) {
                mixLocalNarration(timeline, audio, voice, speech);
            } else if (narration.isNarrationAvailable()) {
                mixNarration(timeline, audio, voice, speech, outputWav.getParent());
            }
        }

        boolean localVoice = audio != null && NarrationLibrary.usesLocal(audio);
        long lastPaintMs = -10_000;
        int paintThrottle = Math.max(throttleMs, 70);
        Path lastPaintFile = null;
        List<String> paintPacks = resolvePaintPacks(audio);
        boolean avoidConsecutive = audio == null || audio.avoidConsecutivePaintingSounds;

        for (TimelineEvent event : timeline.events) {
            if (!SFX_TYPES.contains(event.type)) continue;
            // Color selection/completion sounds are opt-in to keep the mix clean unless configured.
            if (event.type == EventType.COLOR_GROUP_STARTED) {
                if (audio == null || !audio.colorSelectionSound || audio.sfxColorSelectionFile == null) continue;
            }
            if (event.type == EventType.COLOR_GROUP_COMPLETED || event.type == EventType.PIXEL_ART_COMPLETED) {
                // Old "change color" / color-done chime — only when explicitly enabled.
                if (audio == null || !audio.colorCompletionSound || audio.sfxColorCompletionFile == null) continue;
            }
            boolean countdownTick = event.type == EventType.SOUND_PLAYED
                    && Boolean.TRUE.equals(event.audio.get("countdownTick"));
            if (event.type == EventType.COUNTDOWN_STARTED) continue;
            if (event.type == EventType.IMAGE_REVEALED
                    && event.visual != null && Boolean.TRUE.equals(event.visual.get("finalReveal"))) {
                continue;
            }
            String localFile = countdownTick && audio != null ? audio.sfxCountdownFile : localSfxFile(audio, event.type);
            // Christmas (and other seasonal profiles) must use ElevenLabs/local files only — never procedural stubs.
            boolean elevenLabsOnlySeasonal = audio != null && audio.seasonalSfxProfile != null
                    && !audio.seasonalSfxProfile.isBlank();
            if (event.soundId == null && localFile == null
                    && !(event.type == EventType.CELL_PAINTED && !paintPacks.isEmpty())) {
                continue;
            }
            if (event.type == EventType.CELL_PAINTED) {
                if (event.timestampMs - lastPaintMs < paintThrottle) {
                    continue;
                }
                lastPaintMs = event.timestampMs;
            }
            SoundType type;
            try {
                type = event.soundId == null ? SoundType.BUBBLE_POP : SoundType.valueOf(event.soundId);
            } catch (Exception e) {
                type = SoundType.BUBBLE_POP;
            }
            double volume = asDouble(event.audio.get("volume"), defaultVolume(audio, event.type));
            double pitch = asDouble(event.audio.get("pitch"), 1.0);
            double defaultPitchVar = event.type == EventType.CELL_PAINTED
                    ? (audio != null ? clampRange(audio.paintingPitchRandomVariation, 0.0, 0.25) : 0.06)
                    : 0.0;
            double defaultVolVar = event.type == EventType.CELL_PAINTED
                    ? (audio != null ? clampRange(audio.paintingVolumeRandomVariation, 0.0, 0.35) : 0.10)
                    : 0.0;
            double pitchVar = asDouble(event.audio.get("pitchVariation"), defaultPitchVar);
            double volVar = asDouble(event.audio.get("volumeVariation"), defaultVolVar);
            long seed = (long) asDouble(event.audio.get("seed"), event.timestampMs);
            Random rnd = new Random(seed);
            if (pitchVar > 0) {
                pitch *= 1.0 + (rnd.nextDouble() * 2.0 - 1.0) * pitchVar;
            }
            if (volVar > 0) {
                volume *= 1.0 + (rnd.nextDouble() * 2.0 - 1.0) * volVar;
            }
            if (event.type == EventType.CELEBRATION_STARTED && type != SoundType.VICTORY_FANFARE) {
                type = SoundType.CELEBRATION;
            }
            if (event.type == EventType.QUIZ_MESSAGE_DISPLAYED && type == SoundType.BUBBLE_POP) {
                type = SoundType.CRYSTAL_CHIME;
            }
            if (type == SoundType.KIDS_BGM) continue;
            if (audio != null && audio.narrationEnabled && !localVoice && event.type == EventType.CELL_PAINTED) {
                volume *= 0.55;
            }
            if (event.type == EventType.QUIZ_MESSAGE_DISPLAYED) {
                volume *= 0.80;
            }
            byte[] pcm = null;
            if (localSfx != null) {
                if (event.type == EventType.CELL_PAINTED && !paintPacks.isEmpty()) {
                    var hit = localSfx.samplePacksAvoiding(paintPacks, lastPaintFile, pitch, volume, seed, avoidConsecutive);
                    if (hit.isPresent()) {
                        pcm = hit.get().pcm();
                        lastPaintFile = hit.get().sourceFile();
                    }
                } else if (localFile != null) {
                    pcm = localSfx.samplePath(localFile, pitch, volume).orElse(null);
                }
            }
            // Never fall back to procedural / locally synthesized SFX for seasonal themes.
            if (pcm == null && !elevenLabsOnlySeasonal && event.soundId != null) {
                pcm = sounds.generatePcm(type, pitch, volume, seed);
            }
            if (pcm == null) continue;
            long delayMs = Math.max(0, (long) asDouble(event.audio.get("delayMs"), 0));
            int start = (int) (((event.timestampMs + delayMs) / 1000.0) * rate);
            double pan = event.type == EventType.CELL_PAINTED ? (rnd.nextDouble() * 2.0 - 1.0) * 0.28 : 0.0;
            double angle = (pan + 1.0) * Math.PI / 4.0;
            double gainL = Math.cos(angle) * Math.sqrt(2.0);
            double gainR = Math.sin(angle) * Math.sqrt(2.0);
            if (event.type == EventType.CELL_PAINTED) {
                overlayScaled(paintL, pcm, start, gainL);
                overlayScaled(paintR, pcm, start, gainR);
            } else {
                overlayScaled(sfxL, pcm, start, gainL);
                overlayScaled(sfxR, pcm, start, gainR);
            }
            if (event.type == EventType.CELEBRATION_STARTED && audio != null && audio.sfxConfettiFile != null
                    && localSfx != null) {
                double confettiVol = audio.confettiVolume > 0 ? audio.confettiVolume : volume * 0.85;
                localSfx.samplePath(audio.sfxConfettiFile, 1.0, confettiVol).ifPresent(confetti -> {
                    overlayScaled(sfxL, confetti, start, gainL);
                    overlayScaled(sfxR, confetti, start, gainR);
                });
            }
        }

        int attackMs = audio != null && audio.duckAttackMs > 0 ? audio.duckAttackMs : DUCK_ATTACK_MS;
        int releaseMs = audio != null && audio.duckReleaseMs > 0 ? audio.duckReleaseMs : DUCK_RELEASE_MS;
        float musicDuck = audio == null ? MUSIC_DUCK : clampDuck(audio.narrationDuckLevel, MUSIC_DUCK);
        float paintDuck = audio == null ? PAINT_DUCK : clampDuck(audio.narrationEffectsDuckLevel, PAINT_DUCK);
        float otherSfxDuck = Math.max(paintDuck, SFX_DUCK);

        float[] musicGain = duckEnvelope(totalSamples, speech, musicDuck, attackMs, releaseMs);
        float[] paintGain = duckEnvelope(totalSamples, speech, paintDuck, attackMs, releaseMs);
        float[] sfxGain = duckEnvelope(totalSamples, speech, otherSfxDuck, attackMs, releaseMs);

        float[] left = new float[totalSamples];
        float[] right = new float[totalSamples];
        for (int i = 0; i < totalSamples; i++) {
            left[i] = musicL[i] * musicGain[i] + paintL[i] * paintGain[i] + sfxL[i] * sfxGain[i] + voice[i];
            right[i] = musicR[i] * musicGain[i] + paintR[i] * paintGain[i] + sfxR[i] * sfxGain[i] + voice[i];
        }
        limitStereo(left, right, LIMIT_CEILING);
        writeStereoWav(outputWav, left, right, (int) rate);
        return outputWav;
    }

    private static List<String> resolvePaintPacks(AudioSettings audio) {
        if (audio == null) return List.of();
        if (audio.paintingSfxPacks != null && !audio.paintingSfxPacks.isEmpty()) {
            return audio.paintingSfxPacks;
        }
        if (audio.paintingSfxPack != null && !audio.paintingSfxPack.isBlank()) {
            return List.of(audio.paintingSfxPack);
        }
        return List.of();
    }

    private static String localSfxFile(AudioSettings audio, EventType type) {
        if (audio == null) return null;
        return switch (type) {
            case QUIZ_MESSAGE_DISPLAYED -> audio.sfxQuizClueFile;
            case PIXEL_ART_COMPLETED, COLOR_GROUP_COMPLETED -> audio.sfxColorCompletionFile;
            case COLOR_GROUP_STARTED -> audio.sfxColorSelectionFile;
            case COUNTDOWN_STARTED -> audio.sfxCountdownFile;
            case CELEBRATION_STARTED -> audio.sfxCelebrationFile;
            case FINAL_REVEAL_TRANSITION_STARTED -> audio.sfxFinalRevealFile;
            case IMAGE_REVEALED, TRANSITION_STARTED -> audio.sfxTransitionFile;
            default -> null;
        };
    }

    private static double defaultVolume(AudioSettings audio, EventType type) {
        if (audio == null) return 0.5;
        return switch (type) {
            case QUIZ_MESSAGE_DISPLAYED -> audio.quizSoundVolume;
            case CELEBRATION_STARTED -> audio.celebrationVolume;
            case CELL_PAINTED -> audio.volume;
            case FINAL_REVEAL_TRANSITION_STARTED -> audio.finalRevealVolume;
            case COLOR_GROUP_STARTED -> audio.colorSelectionVolume;
            case COLOR_GROUP_COMPLETED, PIXEL_ART_COMPLETED -> audio.colorCompletionVolume;
            case TRANSITION_STARTED, IMAGE_REVEALED -> audio.transitionVolume;
            case SOUND_PLAYED -> audio.countdownVolume;
            default -> 0.5;
        };
    }

    private static float clampDuck(double configured, float fallback) {
        return configured > 0 && configured <= 1 ? (float) configured : fallback;
    }

    private static double clampRange(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    private static void writeStereoWav(Path path, float[] left, float[] right, int rate) throws IOException {
        int frames = left.length;
        int dataLen = frames * 4;
        ByteBuffer b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + dataLen).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 2)
                .putInt(rate).putInt(rate * 4).putShort((short) 4).putShort((short) 16);
        b.putInt(0x61746164).putInt(dataLen);
        for (int i = 0; i < frames; i++) {
            b.putShort(toShort(left[i]));
            b.putShort(toShort(right[i]));
        }
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        Files.write(path, b.array());
    }

    private static short toShort(float v) {
        return (short) Math.round(Math.max(-1f, Math.min(1f, v)) * Short.MAX_VALUE);
    }

    /** Linked-channel version of {@link #limit}: both channels get the same gain so the image doesn't shift. */
    static void limitStereo(float[] left, float[] right, float ceiling) {
        int n = left.length;
        float[] peak = new float[n];
        for (int i = 0; i < n; i++) peak[i] = Math.max(Math.abs(left[i]), Math.abs(right[i]));
        float[] gain = new float[n];
        java.util.Arrays.fill(gain, 1f);
        float[] probe = peak.clone();
        limit(probe, ceiling);
        for (int i = 0; i < n; i++) {
            if (peak[i] > 1e-9f) gain[i] = probe[i] / peak[i];
            left[i] *= gain[i];
            right[i] *= gain[i];
        }
    }

    /** Crossfade at the loop point so a looped soundtrack has no click or gap. */
    static final int LOOP_CROSSFADE_MS = 60;

    /**
     * Mix {@code audio.backgroundMusicFile} in stereo (16-bit PCM WAV, or MP3/M4A via FFmpeg), looped
     * with a smooth crossfade or trimmed to the video length, with fade-in/out.
     */
    private boolean mixSoundtrackFile(AudioSettings audio, float[] left, float[] right, long durationMs) throws IOException {
        if (audio.backgroundMusicFile == null || audio.backgroundMusicFile.isBlank()) return false;
        float rate = ProceduralSoundGenerator.SAMPLE_RATE;
        Path musicPath = Path.of(audio.backgroundMusicFile);
        float[][] src;
        try {
            if (musicPath.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".wav")) {
                src = WavPcm.readStereo(musicPath, rate);
            } else if (ffmpeg != null) {
                src = ffmpeg.decodeStereoFloat(musicPath, (int) rate);
            } else {
                src = WavPcm.readStereo(musicPath, rate);
            }
        } catch (IOException | RuntimeException e) {
            throw new IOException("Soundtrack " + audio.backgroundMusicFile + " is not usable (" + e.getMessage() + ")", e);
        }
        int srcSamples = src[0].length;
        if (srcSamples == 0) throw new IOException("Soundtrack " + audio.backgroundMusicFile + " is empty");
        int total = Math.min(left.length, (int) (durationMs / 1000.0 * rate));
        int length = audio.backgroundMusicLoop ? total : Math.min(total, srcSamples);
        int fadeIn = (int) (Math.max(0, audio.backgroundMusicFadeInSeconds) * rate);
        int fadeOut = (int) (Math.max(0, audio.backgroundMusicFadeOutSeconds) * rate);
        int xfade = Math.min(srcSamples / 4, (int) (rate * LOOP_CROSSFADE_MS / 1000));
        int period = Math.max(1, srcSamples - xfade);
        float volume = (float) Math.max(0, Math.min(1, audio.backgroundMusicVolume));
        for (int i = 0; i < length; i++) {
            float l;
            float r;
            if (!audio.backgroundMusicLoop || xfade == 0) {
                int p = i % srcSamples;
                l = src[0][p];
                r = src[1][p];
            } else {
                int k = i / period;
                int q = i % period;
                l = src[0][q];
                r = src[1][q];
                if (k > 0 && q < xfade) {
                    float w = q / (float) xfade;
                    float fadeUp = (float) Math.sin(w * Math.PI / 2);
                    float fadeDown = (float) Math.cos(w * Math.PI / 2);
                    l = l * fadeUp + src[0][q + period] * fadeDown;
                    r = r * fadeUp + src[1][q + period] * fadeDown;
                }
            }
            float edge = 1f;
            if (fadeIn > 0 && i < fadeIn) edge = i / (float) fadeIn;
            if (fadeOut > 0 && i > length - fadeOut) edge = Math.min(edge, Math.max(0, (length - i) / (float) fadeOut));
            left[i] += l * volume * edge;
            right[i] += r * volume * edge;
        }
        return true;
    }

    /** Pre-recorded / cached ElevenLabs clips scheduled by the timeline ({@link EventType#NARRATION_PLAYED}). */
    private void mixLocalNarration(Timeline timeline, AudioSettings audio, float[] voice, List<int[]> speech) {
        if (library == null) {
            log.warn("Local narration requested but no narration library is configured");
            return;
        }
        double voiceVol = audio.narrationVolume > 0 ? audio.narrationVolume : 1.0;
        int voiceUntil = 0;
        for (TimelineEvent event : timeline.events) {
            if (event.type != EventType.NARRATION_PLAYED) continue;
            String clip = event.audio.get("narrationClip") instanceof String s ? s : null;
            String language = event.language != null ? event.language : timeline.language;
            var info = library.resolveClip(audio, language, clip);
            if (info.isEmpty()) {
                log.warn("Narration clip {}/{} missing; event stays silent", language, clip);
                continue;
            }
            try {
                byte[] pcm = WavPcm.readPcm16Mono(info.get().file(), ProceduralSoundGenerator.SAMPLE_RATE);
                int samples = pcm.length / 2;
                int start = Math.max(voiceUntil, (int) ((event.timestampMs / 1000.0) * ProceduralSoundGenerator.SAMPLE_RATE));
                double gain = asDouble(event.audio.get("narrationGain"), info.get().gain()) * voiceVol;
                overlayScaled(voice, pcm, start, gain);
                speech.add(new int[]{start, start + samples});
                voiceUntil = start + samples;
            } catch (IOException e) {
                log.warn("Failed mixing narration clip {}: {}", clip, e.getMessage());
            }
        }
    }

    private void mixNarration(Timeline timeline, AudioSettings audio, float[] voice, List<int[]> speech, Path workDir) {
        Path dir = workDir.resolve("narration");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            log.warn("Could not create narration dir: {}", e.getMessage());
            return;
        }
        double voiceVol = audio.narrationVolume > 0 ? audio.narrationVolume : 1.0;
        int gapSamples = (int) (ProceduralSoundGenerator.SAMPLE_RATE * 0.18);
        int voiceUntil = 0;
        List<TimelineEvent> narrated = timeline.events.stream()
                .filter(e -> NARRATED_TYPES.contains(e.type) && e.text != null && !e.text.isBlank())
                .sorted(java.util.Comparator.comparingLong((TimelineEvent e) -> e.timestampMs)
                        .thenComparingInt(e -> e.layer))
                .toList();
        for (TimelineEvent event : narrated) {
            if (event.type == EventType.CELEBRATION_STARTED) {
                continue;
            }
            Path wav = dir.resolve(event.id + ".wav");
            var synthesized = narration.synthesize(event.text, event.language, wav);
            if (synthesized.isEmpty()) continue;
            try {
                byte[] pcm = WavPcm.readPcm16Mono(synthesized.get(), ProceduralSoundGenerator.SAMPLE_RATE);
                int samples = pcm.length / 2;
                int start = (int) ((event.timestampMs / 1000.0) * ProceduralSoundGenerator.SAMPLE_RATE);
                if (start < voiceUntil) {
                    start = voiceUntil + gapSamples;
                }
                overlayScaled(voice, pcm, start, voiceVol);
                speech.add(new int[]{start, start + samples});
                voiceUntil = start + samples;
            } catch (Exception e) {
                log.warn("Failed mixing narration for {}: {}", event.type, e.getMessage());
            }
        }
    }

    static float[] duckEnvelope(int length, List<int[]> spans, float floor) {
        return duckEnvelope(length, spans, floor, DUCK_ATTACK_MS, DUCK_RELEASE_MS);
    }

    /**
     * Gain curve that sits at {@code floor} while any speech span is active, ramping down (raised-cosine)
     * {@code attackMs} before each span and back up over {@code releaseMs} after it.
     */
    static float[] duckEnvelope(int length, List<int[]> spans, float floor, int attackMs, int releaseMs) {
        float[] env = new float[length];
        java.util.Arrays.fill(env, 1f);
        int attack = Math.max(1, (int) (ProceduralSoundGenerator.SAMPLE_RATE * Math.max(10, attackMs) / 1000));
        int release = Math.max(1, (int) (ProceduralSoundGenerator.SAMPLE_RATE * Math.max(10, releaseMs) / 1000));
        for (int[] span : spans) {
            int s = Math.max(0, span[0]);
            int e = Math.min(length, span[1]);
            for (int i = Math.max(0, s - attack); i < s && i < length; i++) {
                env[i] = Math.min(env[i], ramp(floor, (s - i) / (float) attack));
            }
            for (int i = s; i < e; i++) env[i] = Math.min(env[i], floor);
            for (int i = Math.max(0, e); i < Math.min(length, e + release); i++) {
                env[i] = Math.min(env[i], ramp(floor, (i - e) / (float) release));
            }
        }
        return env;
    }

    /** {@code floor} at x=0 rising smoothly to 1 at x=1. */
    private static float ramp(float floor, float x) {
        float shaped = (float) (0.5 - 0.5 * Math.cos(Math.PI * Math.max(0, Math.min(1, x))));
        return floor + (1 - floor) * shaped;
    }

    /** 5 ms look-ahead peak limiter with 80 ms release; leaves material under {@code ceiling} untouched. */
    static void limit(float[] x, float ceiling) {
        int n = x.length;
        int look = (int) (ProceduralSoundGenerator.SAMPLE_RATE * 0.005);
        float release = (float) (1 - Math.exp(-1.0 / (ProceduralSoundGenerator.SAMPLE_RATE * 0.08)));
        float[] need = new float[n];
        boolean any = false;
        for (int i = 0; i < n; i++) {
            float a = Math.abs(x[i]);
            need[i] = a > ceiling ? ceiling / a : 1f;
            any |= a > ceiling;
        }
        if (!any) return;
        ArrayDeque<Integer> window = new ArrayDeque<>();
        float gain = 1f;
        for (int i = 0; i < n + look; i++) {
            if (i < n) {
                while (!window.isEmpty() && need[window.peekLast()] >= need[i]) window.pollLast();
                window.addLast(i);
            }
            int out = i - look;
            if (out < 0) continue;
            while (!window.isEmpty() && window.peekFirst() < out) window.pollFirst();
            float target = window.isEmpty() ? 1f : need[window.peekFirst()];
            gain = target < gain ? target : gain + (target - gain) * release;
            x[out] *= gain;
        }
    }

    private void overlayScaled(float[] mix, byte[] pcm, int startSample, double volume) {
        ByteBuffer buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int i = 0;
        while (buf.remaining() >= 2) {
            short s = buf.getShort();
            int idx = startSample + i;
            if (idx >= 0 && idx < mix.length) {
                mix[idx] += (s / 32768f) * volume;
            }
            i++;
        }
    }

    private double asDouble(Object o, double def) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s) {
            try { return Double.parseDouble(s); } catch (Exception ignored) {}
        }
        return def;
    }

    public List<String> listSoundTypes() {
        List<String> list = new ArrayList<>();
        for (SoundType t : SoundType.values()) {
            if (t == SoundType.KIDS_BGM) continue;
            list.add(t.name());
        }
        return list;
    }
}
