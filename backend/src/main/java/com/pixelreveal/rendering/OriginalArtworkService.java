package com.pixelreveal.rendering;

import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.project.model.ProjectModels.ArtworkPlacement;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.Project;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads the original illustration of a challenge for the final reveal, cropped exactly like the pixel art was
 * (see {@link ArtworkPlacement}). The source file is only read; results are cached per project asset.
 */
@Service
public class OriginalArtworkService {
    private static final Logger log = LoggerFactory.getLogger(OriginalArtworkService.class);

    /** Cropped original plus where it lands on the grid (cell units). */
    public record Artwork(BufferedImage image, ArtworkPlacement placement) {}

    private final ProjectService projects;
    private final ImageProcessingService images;
    private final Map<String, Optional<Artwork>> cache = new ConcurrentHashMap<>();

    public OriginalArtworkService(ProjectService projects, ImageProcessingService images) {
        this.projects = projects;
        this.images = images;
    }

    public Optional<Artwork> forChallenge(Project project, Challenge challenge) {
        if (project == null || challenge == null || challenge.imageAssetId == null) return Optional.empty();
        String key = project.id + "|" + challenge.imageAssetId;
        return cache.computeIfAbsent(key, k -> load(project, challenge));
    }

    /** Drop cached images of a project (after re-import). */
    public void evict(String projectId) {
        cache.keySet().removeIf(k -> k.startsWith(projectId + "|"));
    }

    private Optional<Artwork> load(Project project, Challenge challenge) {
        Optional<Path> file = projects.findOriginalImage(project.id, challenge.imageAssetId);
        if (file.isEmpty()) {
            log.warn("Original artwork {} of project {} not found; final reveal falls back to pixel art",
                    challenge.imageAssetId, project.id);
            return Optional.empty();
        }
        try {
            BufferedImage src = ImageIO.read(file.get().toFile());
            if (src == null) throw new IllegalStateException("unsupported image format");
            return Optional.of(crop(images.toRgb(src), challenge, project));
        } catch (Exception e) {
            log.warn("Original artwork {} unreadable ({}); final reveal falls back to pixel art", file.get(), e.getMessage());
            return Optional.empty();
        }
    }

    Artwork crop(BufferedImage rgb, Challenge challenge, Project project) {
        ArtworkPlacement p = challenge.artPlacement;
        if (p == null || p.cropW <= 0 || p.cropH <= 0
                || p.sourceWidth != rgb.getWidth() || p.sourceHeight != rgb.getHeight()) {
            p = derivePlacement(rgb, challenge, project);
        }
        int x = Math.max(0, Math.min(rgb.getWidth() - 1, p.cropX));
        int y = Math.max(0, Math.min(rgb.getHeight() - 1, p.cropY));
        int w = Math.max(1, Math.min(rgb.getWidth() - x, p.cropW));
        int h = Math.max(1, Math.min(rgb.getHeight() - y, p.cropH));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(rgb, 0, 0, w, h, x, y, x + w, y + h, null);
        g.dispose();
        return new Artwork(out, p);
    }

    /** Placement for projects imported before it was recorded: re-run the same crop/fit math. */
    private ArtworkPlacement derivePlacement(BufferedImage rgb, Challenge challenge, Project project) {
        Color paper = Color.WHITE;
        try {
            String hex = project.video.uncoloredBackground;
            if (hex != null && hex.length() >= 7) paper = Color.decode(hex.substring(0, 7));
        } catch (Exception ignored) {
        }
        int margin = challenge.contentMarginCells != null ? challenge.contentMarginCells : ImageProcessingService.CONTENT_MARGIN_CELLS;
        int gw = challenge.grid.width;
        int gh = challenge.grid.height;
        margin = Math.min(Math.max(0, margin), Math.max(0, Math.min(gw, gh) / 2 - 1));
        int[] crop = images.contentBounds(rgb, paper);
        ArtworkPlacement p = new ArtworkPlacement();
        p.sourceWidth = rgb.getWidth();
        p.sourceHeight = rgb.getHeight();
        p.cropX = crop[0];
        p.cropY = crop[1];
        p.cropW = crop[2];
        p.cropH = crop[3];
        int f = 16;
        int innerW = Math.max(1, gw - margin * 2) * f;
        int innerH = Math.max(1, gh - margin * 2) * f;
        double s = Math.min((double) innerW / crop[2], (double) innerH / crop[3]);
        int fw = Math.max(1, (int) Math.round(crop[2] * s));
        int fh = Math.max(1, (int) Math.round(crop[3] * s));
        p.x = ((gw * f - innerW) / 2 + (innerW - fw) / 2) / (double) f;
        p.y = ((gh * f - innerH) / 2 + (innerH - fh) / 2) / (double) f;
        p.w = fw / (double) f;
        p.h = fh / (double) f;
        return p;
    }
}
