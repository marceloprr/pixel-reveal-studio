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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Recorded painting one-shots under {@code <resources>/audio/sfx/painting/}, e.g.
 * {@code magical-pop-01.mp3} … {@code magical-pop-04.mp3}. Decoded once via FFmpeg to mono PCM16 at the mix rate.
 */
@Service
public class PaintingSfxLibrary {
    private static final Logger log = LoggerFactory.getLogger(PaintingSfxLibrary.class);
    private static final Pattern SAFE_PACK = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    /** Same exclusions as {@link LocalSfxLibrary} painting catalog #2, #8, #10, #16. */
    private static final Set<String> EXCLUDED_STEMS = Set.of(
            "bubble-pop-02",
            "jelly-pop-04",
            "magical-pop-02",
            "paint-drop-04"
    );

    private final Path root;
    private final String ffmpeg;
    private final Map<String, List<Path>> packs = new ConcurrentHashMap<>();
    private final Map<Path, byte[]> decoded = new ConcurrentHashMap<>();

    public PaintingSfxLibrary(AppProperties props) {
        Path res = Path.of(props.resources() == null || props.resources().root() == null || props.resources().root().isBlank()
                ? "../res" : props.resources().root()).toAbsolutePath().normalize();
        this.root = res.resolve("audio").resolve("sfx").resolve("painting");
        this.ffmpeg = props.ffmpeg() == null || props.ffmpeg().path() == null || props.ffmpeg().path().isBlank()
                ? "ffmpeg" : props.ffmpeg().path();
    }

    public PaintingSfxLibrary(Path paintingRoot, String ffmpeg) {
        this.root = paintingRoot.toAbsolutePath().normalize();
        this.ffmpeg = ffmpeg == null || ffmpeg.isBlank() ? "ffmpeg" : ffmpeg;
    }

    /** True when {@code pack} has at least one {@code <pack>-NN.mp3|.wav} file. */
    public boolean hasPack(String pack) {
        return !files(pack).isEmpty();
    }

    /**
     * One paint hit from {@code pack}, volume/pitch applied. Empty when the pack is missing or unreadable
     * (caller should fall back to procedural SFX).
     */
    public Optional<byte[]> sample(String pack, double pitch, double volume, long seed) {
        List<Path> files = files(pack);
        if (files.isEmpty()) return Optional.empty();
        Path file = files.get(Math.floorMod((int) seed, files.size()));
        try {
            byte[] pcm = decoded.computeIfAbsent(file, this::decode);
            return Optional.of(shaped(pcm, pitch, volume));
        } catch (RuntimeException e) {
            log.warn("Painting SFX {} unusable: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    private List<Path> files(String pack) {
        String key = normalize(pack);
        if (key == null) return List.of();
        return packs.computeIfAbsent(key, this::scan);
    }

    private List<Path> scan(String pack) {
        if (!Files.isDirectory(root)) return List.of();
        String prefix = pack + "-";
        List<Path> out = new ArrayList<>();
        try (var stream = Files.list(root)) {
            for (Path f : stream.filter(Files::isRegularFile).toList()) {
                String name = f.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.startsWith(prefix)) continue;
                if (!(name.endsWith(".mp3") || name.endsWith(".wav") || name.endsWith(".m4a"))) continue;
                String stem = name.substring(0, name.lastIndexOf('.'));
                if (EXCLUDED_STEMS.contains(stem)) continue;
                out.add(f);
            }
        } catch (IOException e) {
            log.warn("Cannot list painting SFX in {}: {}", root, e.getMessage());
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

    /** Volume scale + light pitch via nearest-neighbour resample (paint hits are short). */
    static byte[] shaped(byte[] pcm, double pitch, double volume) {
        double p = Math.max(0.7, Math.min(1.4, pitch));
        double v = Math.max(0, Math.min(1.5, volume));
        int frames = pcm.length / 2;
        int outFrames = Math.max(1, (int) Math.round(frames / p));
        byte[] out = new byte[outFrames * 2];
        for (int i = 0; i < outFrames; i++) {
            int src = Math.min(frames - 1, (int) Math.round(i * p));
            int s = (short) ((pcm[src * 2] & 0xFF) | (pcm[src * 2 + 1] << 8));
            s = (int) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(s * v)));
            out[i * 2] = (byte) (s & 0xFF);
            out[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        return out;
    }

    public static String normalize(String pack) {
        if (pack == null || pack.isBlank()) return null;
        String key = pack.trim().toLowerCase(Locale.ROOT).replace('_', '-').replace(' ', '-');
        return SAFE_PACK.matcher(key).matches() ? key : null;
    }
}
