package com.pixelreveal.timeline;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.RecognitionRegion;
import com.pixelreveal.project.model.ProjectModels.RecognitionSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Filesystem + memory cache for recognition importance maps. Keyed by grid content hash, recognition
 * metadata, grid size, and {@link PaintingOrderService#ANALYSIS_VERSION}.
 */
@Service
public class RecognitionAnalysisCache {
    private static final Logger log = LoggerFactory.getLogger(RecognitionAnalysisCache.class);

    private final Path cacheDir;
    private final ObjectMapper mapper;
    private final ConcurrentHashMap<String, float[]> memory = new ConcurrentHashMap<>();

    public RecognitionAnalysisCache(AppProperties props, ObjectMapper mapper) {
        Path root = Path.of(props.storage() == null || props.storage().root() == null || props.storage().root().isBlank()
                ? "./data" : props.storage().root()).toAbsolutePath().normalize();
        this.cacheDir = root.resolve("cache").resolve("recognition");
        this.mapper = mapper;
    }

    /** Test / offline constructor. */
    public RecognitionAnalysisCache(Path cacheDir, ObjectMapper mapper) {
        this.cacheDir = cacheDir;
        this.mapper = mapper;
    }

    public float[] getOrCompute(Challenge challenge, ImportanceComputer computer) {
        String key = cacheKey(challenge);
        float[] hit = memory.get(key);
        if (hit != null) return hit;
        Path file = cacheDir.resolve(key + ".bin");
        try {
            if (Files.isRegularFile(file)) {
                byte[] raw = Files.readAllBytes(file);
                float[] loaded = bytesToFloats(raw);
                if (loaded.length == challenge.grid.width * challenge.grid.height) {
                    memory.put(key, loaded);
                    return loaded;
                }
            }
        } catch (Exception e) {
            log.debug("Recognition cache read failed for {}: {}", key, e.toString());
        }
        float[] computed = computer.compute();
        memory.put(key, computed);
        try {
            Files.createDirectories(cacheDir);
            Files.write(file, floatsToBytes(computed));
        } catch (Exception e) {
            log.debug("Recognition cache write failed for {}: {}", key, e.toString());
        }
        return computed;
    }

    public void invalidateAll() {
        memory.clear();
    }

    public String cacheKey(Challenge challenge) {
        StringBuilder sb = new StringBuilder();
        sb.append(PaintingOrderService.ANALYSIS_VERSION).append('|');
        sb.append(challenge.grid.width).append('x').append(challenge.grid.height).append('|');
        RecognitionSettings rec = challenge.recognition;
        if (rec != null) {
            sb.append(nullToEmpty(rec.subject)).append('|');
            sb.append(nullToEmpty(rec.analysisFile)).append('|');
            if (rec.regions != null) {
                for (RecognitionRegion r : rec.regions) {
                    if (r == null) continue;
                    sb.append(nullToEmpty(r.name)).append(':').append(r.importance).append(':')
                            .append(r.x).append(',').append(r.y).append(',').append(r.w).append(',').append(r.h)
                            .append(';');
                }
            }
        }
        sb.append('|');
        // Content fingerprint from paintable cell colors (stable, independent of language/difficulty).
        for (PixelCell c : challenge.grid.cells) {
            if (!c.paintable) continue;
            sb.append(c.row).append(',').append(c.col).append(':').append(c.colorId).append(';');
        }
        return sha256(sb.toString());
    }

    @FunctionalInterface
    public interface ImportanceComputer {
        float[] compute();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String sha256(String s) {
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig);
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static byte[] floatsToBytes(float[] data) {
        byte[] out = new byte[data.length * 4];
        for (int i = 0; i < data.length; i++) {
            int bits = Float.floatToIntBits(data[i]);
            int o = i * 4;
            out[o] = (byte) (bits >>> 24);
            out[o + 1] = (byte) (bits >>> 16);
            out[o + 2] = (byte) (bits >>> 8);
            out[o + 3] = (byte) bits;
        }
        return out;
    }

    private static float[] bytesToFloats(byte[] raw) {
        float[] out = new float[raw.length / 4];
        for (int i = 0; i < out.length; i++) {
            int o = i * 4;
            int bits = ((raw[o] & 0xFF) << 24) | ((raw[o + 1] & 0xFF) << 16)
                    | ((raw[o + 2] & 0xFF) << 8) | (raw[o + 3] & 0xFF);
            out[i] = Float.intBitsToFloat(bits);
        }
        return out;
    }

    /** Debug helper used by tests. */
    Map<String, Object> debugMeta(Challenge challenge) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", cacheKey(challenge));
        m.put("version", PaintingOrderService.ANALYSIS_VERSION);
        return m;
    }
}
