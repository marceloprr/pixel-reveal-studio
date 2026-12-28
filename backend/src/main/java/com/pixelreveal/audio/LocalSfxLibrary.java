package com.pixelreveal.audio;

import com.pixelreveal.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Local SFX under {@code <resources>/audio/sfx/}: one-shot files and painting packs
 * ({@code painting/bubble-pop-01.mp3} …). Decoded via FFmpeg to mono PCM16 at the mix rate.
 *
 * <p>Supports approved-only variation filtering, multi-pack variation pooling, and deterministic
 * non-consecutive sound selection so repeated painting hits stay pleasant.
 */
@Service
public class LocalSfxLibrary {
    private static final Logger log = LoggerFactory.getLogger(LocalSfxLibrary.class);
    private static final Pattern SAFE_PACK = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    /**
     * Painting catalog numbers to skip when sampling (files stay on disk for reference).
     * Catalog order is alphabetical under {@code audio/sfx/painting/}:
     * 2=bubble-pop-02, 8=jelly-pop-04, 10=magical-pop-02, 16=paint-drop-04.
     */
    public static final Set<String> EXCLUDED_PAINTING_STEMS = Set.of(
            "bubble-pop-02",
            "jelly-pop-04",
            "magical-pop-02",
            "paint-drop-04"
    );

    public record SampledHit(byte[] pcm, Path sourceFile) {}

    private final Path resRoot;
    private final Path paintingRoot;
    private final String ffmpeg;
    private final Map<String, List<Path>> packs = new ConcurrentHashMap<>();
    private final Map<Path, byte[]> decoded = new ConcurrentHashMap<>();
    private volatile Predicate<Path> approvalFilter = path -> true;

    public LocalSfxLibrary(AppProperties props) {
        this.resRoot = Path.of(props.resources() == null || props.resources().root() == null || props.resources().root().isBlank()
                ? "../res" : props.resources().root()).toAbsolutePath().normalize();
        this.paintingRoot = resRoot.resolve("audio").resolve("sfx").resolve("painting");
        this.ffmpeg = props.ffmpeg() == null || props.ffmpeg().path() == null || props.ffmpeg().path().isBlank()
                ? "ffmpeg" : props.ffmpeg().path();
    }

    public LocalSfxLibrary(Path resRoot, String ffmpeg) {
        this.resRoot = resRoot.toAbsolutePath().normalize();
        this.paintingRoot = this.resRoot.resolve("audio").resolve("sfx").resolve("painting");
        this.ffmpeg = ffmpeg == null || ffmpeg.isBlank() ? "ffmpeg" : ffmpeg;
    }

    /** Optional hook so rejected generated variations are excluded automatically during rendering. */
    public void setApprovalFilter(Predicate<Path> filter) {
        this.approvalFilter = filter == null ? path -> true : filter;
        this.packs.clear();
    }

    public void invalidateCache() {
        this.packs.clear();
        this.decoded.clear();
    }

    public Path resRoot() {
        return resRoot;
    }

    public Path paintingRoot() {
        return paintingRoot;
    }

    public boolean hasPack(String pack) {
        if ("all".equalsIgnoreCase(pack)) return !allApprovedPaintingFiles().isEmpty();
        return !packFiles(pack).isEmpty();
    }

    public List<Path> approvedFilesForPacks(List<String> requestedPacks) {
        if (requestedPacks == null || requestedPacks.isEmpty()) return List.of();
        LinkedHashSet<Path> pool = new LinkedHashSet<>();
        for (String p : requestedPacks) {
            if (p == null || p.isBlank()) continue;
            if ("all".equalsIgnoreCase(p.trim())) {
                pool.addAll(allApprovedPaintingFiles());
            } else {
                pool.addAll(packFiles(p));
            }
        }
        return List.copyOf(pool);
    }

    public List<Path> allApprovedPaintingFiles() {
        return packs.computeIfAbsent("__all__", k -> scanAll());
    }

    public Optional<byte[]> samplePack(String pack, double pitch, double volume, long seed) {
        return samplePacksAvoiding(List.of(pack), null, pitch, volume, seed, false).map(SampledHit::pcm);
    }

    /**
     * Deterministically sample a painting sound variation across one or more approved packs,
     * avoiding {@code lastFile} when {@code avoidConsecutive} is true and more than one variation exists.
     */
    public Optional<SampledHit> samplePacksAvoiding(List<String> requestedPacks, Path lastFile,
                                                    double pitch, double volume, long seed,
                                                    boolean avoidConsecutive) {
        List<Path> files = approvedFilesForPacks(requestedPacks);
        if (files.isEmpty()) return Optional.empty();
        Random rnd = new Random(seed);
        int idx = Math.floorMod(rnd.nextInt(), files.size());
        Path chosen = files.get(idx);
        if (avoidConsecutive && lastFile != null && files.size() > 1 && chosen.equals(lastFile)) {
            int offset = 1 + Math.floorMod(rnd.nextInt(), files.size() - 1);
            chosen = files.get((idx + offset) % files.size());
        }
        Path selected = chosen;
        return sampleFile(selected, pitch, volume).map(pcm -> new SampledHit(pcm, selected));
    }

    /** Decode a file under the resource root (absolute or relative). */
    public Optional<byte[]> samplePath(String relativeOrAbsolute, double pitch, double volume) {
        if (relativeOrAbsolute == null || relativeOrAbsolute.isBlank()) return Optional.empty();
        Path file = Path.of(relativeOrAbsolute);
        if (!file.isAbsolute()) file = resRoot.resolve(relativeOrAbsolute).normalize();
        if (!file.startsWith(resRoot) || !Files.isRegularFile(file)) {
            log.warn("SFX missing or outside resources: {}", relativeOrAbsolute);
            return Optional.empty();
        }
        if (!approvalFilter.test(file.toAbsolutePath().normalize())) {
            return Optional.empty();
        }
        return sampleFile(file, pitch, volume);
    }

    public Optional<byte[]> sampleFile(Path file, double pitch, double volume) {
        try {
            byte[] pcm = decoded.computeIfAbsent(file.toAbsolutePath().normalize(), this::decode);
            return Optional.of(PaintingSfxLibrary.shaped(pcm, pitch, volume));
        } catch (RuntimeException e) {
            log.warn("SFX {} unusable: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    private List<Path> packFiles(String pack) {
        String key = normalizePack(pack);
        if (key == null) return List.of();
        return packs.computeIfAbsent(key, this::scanPack);
    }

    private List<Path> scanPack(String pack) {
        if (!Files.isDirectory(paintingRoot)) return List.of();
        String prefix = pack + "-";
        List<Path> out = new ArrayList<>();
        try (var stream = Files.list(paintingRoot)) {
            for (Path f : stream.filter(Files::isRegularFile).toList()) {
                String name = f.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.startsWith(prefix)) continue;
                if (!(name.endsWith(".mp3") || name.endsWith(".wav") || name.endsWith(".m4a"))) continue;
                String stem = name.substring(0, name.lastIndexOf('.'));
                if (EXCLUDED_PAINTING_STEMS.contains(stem)) continue;
                Path norm = f.toAbsolutePath().normalize();
                if (!approvalFilter.test(norm)) continue;
                out.add(norm);
            }
        } catch (IOException e) {
            log.warn("Cannot list painting SFX in {}: {}", paintingRoot, e.getMessage());
            return List.of();
        }
        out.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        return List.copyOf(out);
    }

    private List<Path> scanAll() {
        if (!Files.isDirectory(paintingRoot)) return List.of();
        List<Path> out = new ArrayList<>();
        try (var stream = Files.list(paintingRoot)) {
            for (Path f : stream.filter(Files::isRegularFile).toList()) {
                String name = f.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!(name.endsWith(".mp3") || name.endsWith(".wav") || name.endsWith(".m4a"))) continue;
                String stem = name.substring(0, name.lastIndexOf('.'));
                if (EXCLUDED_PAINTING_STEMS.contains(stem)) continue;
                Path norm = f.toAbsolutePath().normalize();
                if (!approvalFilter.test(norm)) continue;
                out.add(norm);
            }
        } catch (IOException e) {
            log.warn("Cannot list painting SFX in {}: {}", paintingRoot, e.getMessage());
            return List.of();
        }
        out.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        return List.copyOf(out);
    }

    private byte[] decode(Path file) {
        try {
            List<String> cmd = List.of(
                    ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                    "-i", file.toAbsolutePath().toString(),
                    "-ac", "1", "-ar", String.valueOf((int) ProceduralSoundGenerator.SAMPLE_RATE),
                    "-f", "s16le", "-");
            Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.PIPE).start();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(buf);
            }
            String err = new String(p.getErrorStream().readAllBytes());
            int code = p.waitFor();
            if (code != 0) throw new IOException("ffmpeg exit " + code + (err.isBlank() ? "" : ": " + err.trim()));
            byte[] pcm = buf.toByteArray();
            if (pcm.length < 4) throw new IOException("empty decode");
            return pcm;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new RuntimeException(e.getMessage(), e);
        }
    }

    public static String normalizePack(String pack) {
        if (pack == null || pack.isBlank()) return null;
        String key = pack.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace(' ', '-');
        return SAFE_PACK.matcher(key).matches() ? key : null;
    }
}
