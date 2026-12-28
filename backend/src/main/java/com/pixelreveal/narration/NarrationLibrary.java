package com.pixelreveal.narration;

import com.pixelreveal.audio.ProceduralSoundGenerator;
import com.pixelreveal.audio.WavPcm;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.rendering.FfmpegService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Local pre-recorded and cached ElevenLabs narration ({@code <root>/<locale>/common/*.wav},
 * {@code <root>/<locale>/<projectKey>/*.wav}).
 * The timeline, the export mixer and the preview endpoint all resolve clips through this class.
 */
@Service
public class NarrationLibrary {
    public static final String SOURCE_LOCAL = "local";
    public static final String SOURCE_ELEVENLABS = "elevenlabs";
    /** Active-speech RMS the clips are levelled to before {@code narrationVolume} is applied (≈ -18 dBFS). */
    static final double TARGET_SPEECH_RMS = 0.126;
    static final double PEAK_CEILING = 0.89;

    private static final Logger log = LoggerFactory.getLogger(NarrationLibrary.class);

    private final Path defaultRoot;
    private final FfmpegService ffmpeg;
    private final Map<String, ClipInfo> cache = new ConcurrentHashMap<>();
    private final Map<String, Optional<NarrationPhraseMap>> phraseMaps = new ConcurrentHashMap<>();
    private volatile Predicate<Path> approvalFilter = path -> true;

    public record ClipInfo(String clip, Path file, long durationMs, double gain) {}

    @Autowired
    public NarrationLibrary(AppProperties props, FfmpegService ffmpeg) {
        this(Path.of(props.resources() == null || props.resources().root() == null || props.resources().root().isBlank()
                ? "../res" : props.resources().root()).resolve("audio").resolve("narration"), ffmpeg);
    }

    public NarrationLibrary(AppProperties props) {
        this(props, null);
    }

    public NarrationLibrary(Path defaultRoot) {
        this(defaultRoot, null);
    }

    public NarrationLibrary(Path defaultRoot, FfmpegService ffmpeg) {
        this.defaultRoot = defaultRoot.toAbsolutePath().normalize();
        this.ffmpeg = ffmpeg;
    }

    /** Optional hook used by {@code AudioAssetManager} so rejected variations are skipped automatically. */
    public void setApprovalFilter(Predicate<Path> filter) {
        this.approvalFilter = filter == null ? path -> true : filter;
    }

    /** Clear cached phrase maps and clip metadata after audio assets are generated or updated. */
    public void invalidateCache() {
        cache.clear();
        phraseMaps.clear();
    }

    /** True when narration should play local / cached audio files (either recorded local or ElevenLabs-cached). */
    public static boolean usesLocal(AudioSettings audio) {
        if (audio == null || !audio.narrationEnabled || audio.muted) return false;
        return SOURCE_LOCAL.equalsIgnoreCase(audio.narrationSource)
                || SOURCE_ELEVENLABS.equalsIgnoreCase(audio.narrationSource);
    }

    public Path root(AudioSettings audio) {
        if (audio != null && audio.narrationLibraryDir != null && !audio.narrationLibraryDir.isBlank()) {
            return Path.of(audio.narrationLibraryDir).toAbsolutePath().normalize();
        }
        return defaultRoot;
    }

    /** Clip for a timeline cue, or empty when local narration is off or the asset is missing. */
    public Optional<ClipInfo> resolve(AudioSettings audio, String locale, String cue) {
        if (!usesLocal(audio)) return Optional.empty();
        String clip = NarrationCatalog.clipPath(cue, audio.narrationProjectKey);
        return clip == null ? Optional.empty() : resolveClip(root(audio), locale, clip);
    }

    /**
     * Resolve a common cue deterministically across available approved variations
     * (e.g. {@code common/amazing.wav}, {@code common/amazing-01.wav}, {@code common/amazing-02.wav}).
     */
    public Optional<ClipInfo> resolveVariation(AudioSettings audio, String locale, String baseCue, long seed) {
        if (!usesLocal(audio) || !NarrationCatalog.isCommonCue(baseCue)) {
            return resolve(audio, locale, baseCue);
        }
        List<ClipInfo> candidates = listCommonVariations(root(audio), locale, NarrationCatalog.baseCue(baseCue));
        if (candidates.isEmpty()) return resolve(audio, locale, baseCue);
        int idx = Math.floorMod(new Random(seed).nextInt(), candidates.size());
        return Optional.of(candidates.get(idx));
    }

    /**
     * Deterministically pick one available approved clip from a pool of candidate common cues
     * (for example congratulatory phrases: {@code [great-job, amazing, fantastic, congratulations]}).
     */
    public Optional<ClipInfo> resolveFromPool(AudioSettings audio, String locale, List<String> cuePool, long seed) {
        if (!usesLocal(audio) || cuePool == null || cuePool.isEmpty()) return Optional.empty();
        Path r = root(audio);
        List<ClipInfo> available = new ArrayList<>();
        for (String cue : cuePool) {
            if (NarrationCatalog.isCommonCue(cue)) {
                available.addAll(listCommonVariations(r, locale, NarrationCatalog.baseCue(cue)));
            } else {
                resolve(audio, locale, cue).ifPresent(available::add);
            }
        }
        if (available.isEmpty()) return Optional.empty();
        int idx = Math.floorMod(new Random(seed).nextInt(), available.size());
        return Optional.of(available.get(idx));
    }

    /** List all approved files matching {@code common/<baseCue>.wav} or {@code common/<baseCue>-NN.wav}. */
    public List<ClipInfo> listCommonVariations(Path root, String locale, String baseCue) {
        if (!NarrationCatalog.isValidLocale(locale) || !NarrationCatalog.isCommonCue(baseCue)) return List.of();
        Path commonDir = root.resolve(locale).resolve("common").normalize();
        if (!commonDir.startsWith(root) || !Files.isDirectory(commonDir)) return List.of();
        List<String> matchingClips = new ArrayList<>();
        String exactWav = baseCue + ".wav";
        String varPrefix = baseCue + "-";
        try (var stream = Files.list(commonDir)) {
            for (Path f : stream.filter(Files::isRegularFile).toList()) {
                String name = f.getFileName().toString();
                String lower = name.toLowerCase(Locale.ROOT);
                if (!lower.endsWith(".wav")) continue;
                boolean matches = lower.equals(exactWav)
                        || (lower.startsWith(varPrefix) && lower.length() == varPrefix.length() + 6
                        && Character.isDigit(lower.charAt(varPrefix.length()))
                        && Character.isDigit(lower.charAt(varPrefix.length() + 1)));
                if (matches && approvalFilter.test(f.toAbsolutePath().normalize())) {
                    matchingClips.add("common/" + name);
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        matchingClips.sort(Comparator.naturalOrder());
        List<ClipInfo> out = new ArrayList<>();
        for (String clip : matchingClips) {
            resolveClip(root, locale, clip).ifPresent(out::add);
        }
        return out;
    }

    /** Clip by relative catalog path (validated, never escapes the library root). */
    public Optional<ClipInfo> resolveClip(AudioSettings audio, String locale, String clip) {
        return resolveClip(root(audio), locale, clip);
    }

    public Optional<ClipInfo> resolveClip(Path root, String locale, String clip) {
        if (!NarrationCatalog.isValidLocale(locale) || !NarrationCatalog.isCatalogClip(clip)) return Optional.empty();
        Path file = root.resolve(locale).resolve(clip).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) return Optional.empty();
        if (!approvalFilter.test(file.toAbsolutePath().normalize())) return Optional.empty();
        try {
            String key = file + "|" + Files.getLastModifiedTime(file).toMillis() + "|" + Files.size(file);
            ClipInfo cached = cache.get(key);
            if (cached != null) return Optional.of(cached);
            ClipInfo info = analyse(clip, file);
            cache.put(key, info);
            return Optional.of(info);
        } catch (IOException e) {
            log.warn("Narration clip {} unusable: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    /** Verified phrase map of one locale (cached until {@code phrase-map.json} / the report changes). */
    public Optional<NarrationPhraseMap> phraseMap(Path root, String locale) {
        if (!NarrationCatalog.isValidLocale(locale)) return Optional.empty();
        Path dir = root.resolve(locale).normalize();
        if (!dir.startsWith(root) || !Files.isDirectory(dir)) return Optional.empty();
        String key = dir + "|" + stamp(dir.resolve(NarrationPhraseMap.PHRASE_MAP_FILE)) + "|"
                + stamp(dir.resolve(NarrationPhraseMap.REPORT_FILE));
        return phraseMaps.computeIfAbsent(key, k -> NarrationPhraseMap.load(dir));
    }

    /**
     * Why {@code clip} must not accompany {@code displayedText}, or empty when its verified phrase matches.
     * Strips inline ElevenLabs audio tags (e.g. {@code [curious]}) before word comparison.
     */
    public Optional<String> mismatch(Path root, String locale, String clip, String displayedText) {
        var map = phraseMap(root, locale);
        if (map.isEmpty()) return Optional.of("no phrase map for " + locale + " (add " + NarrationPhraseMap.PHRASE_MAP_FILE + ")");
        var spoken = map.get().textOf(clip);
        if (spoken.isEmpty()) return Optional.of(locale + "/" + clip + " has no verified phrase in " + map.get().origin());
        String cleanDisplayed = NarrationTextUtil.stripAudioTags(displayedText);
        if (cleanDisplayed == null || cleanDisplayed.isBlank()) return Optional.empty();
        String cleanSpoken = NarrationTextUtil.stripAudioTags(spoken.get());
        if (!NarrationPhraseMap.sameWords(cleanDisplayed, cleanSpoken)) {
            return Optional.of(locale + "/" + clip + " says \"" + spoken.get() + "\" but the screen shows \"" + cleanDisplayed + "\"");
        }
        return Optional.empty();
    }

    private static long stamp(Path file) {
        try {
            return Files.isRegularFile(file) ? Files.getLastModifiedTime(file).toMillis() ^ Files.size(file) : 0;
        } catch (IOException e) {
            return -1;
        }
    }

    /** Catalog paths for {@code cues} that are not present (or unreadable) for this locale/project. */
    public List<String> missingClips(Path root, String locale, String projectKey, List<String> cues) {
        List<String> missing = new ArrayList<>();
        for (String cue : cues) {
            String clip = NarrationCatalog.clipPath(cue, projectKey);
            if (clip == null || resolveClip(root, locale, clip).isEmpty()) {
                missing.add(locale + "/" + (clip == null ? cue : clip));
            }
        }
        return missing;
    }

    private ClipInfo analyse(String clip, Path file) throws IOException {
        byte[] pcm = WavPcm.readPcm16Mono(file, ProceduralSoundGenerator.SAMPLE_RATE);
        ByteBuffer buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int samples = pcm.length / 2;
        double sum = 0;
        int active = 0;
        float peak = 0;
        for (int i = 0; i < samples; i++) {
            float s = Math.abs(buf.getShort(i * 2) / 32768f);
            peak = Math.max(peak, s);
            if (s > 0.02f) {
                sum += s * s;
                active++;
            }
        }
        double rms = active == 0 ? 0 : Math.sqrt(sum / active);
        double gain = rms <= 0 ? 1.0 : TARGET_SPEECH_RMS / rms;
        gain = Math.max(0.5, Math.min(2.5, gain));
        if (peak > 0) gain = Math.min(gain, PEAK_CEILING / peak);

        // Prefer FFprobe for exact file duration measurement; fall back to PCM sample count when unavailable.
        long probedMs = ffmpeg != null ? ffmpeg.probeDurationMs(file) : -1;
        long durationMs = probedMs > 0
                ? probedMs
                : Math.round(samples * 1000.0 / ProceduralSoundGenerator.SAMPLE_RATE);
        return new ClipInfo(clip, file, durationMs, Math.round(gain * 1000) / 1000.0);
    }
}
