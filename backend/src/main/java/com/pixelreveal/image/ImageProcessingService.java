package com.pixelreveal.image;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.project.model.ProjectModels.ArtworkPlacement;
import com.pixelreveal.project.model.ProjectModels.ColorPalette;
import com.pixelreveal.project.model.ProjectModels.PaletteColor;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.PixelGrid;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ImageProcessingService {
    /** Invisible paper margin (in grid cells) kept around fitted artwork. */
    public static final int CONTENT_MARGIN_CELLS = 3;

    private final AppProperties props;
    private final MedianCutQuantizer quantizer;

    public ImageProcessingService(AppProperties props, MedianCutQuantizer quantizer) {
        this.props = props;
        this.quantizer = quantizer;
    }

    public BufferedImage readImage(InputStream in) throws IOException {
        BufferedImage img = ImageIO.read(in);
        if (img == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported or corrupt image");
        }
        if (img.getWidth() > props.limits().maxImageDimension() || img.getHeight() > props.limits().maxImageDimension()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Image dimensions exceed limit");
        }
        return img;
    }

    public BufferedImage toRgb(BufferedImage src) {
        BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = rgb.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return rgb;
    }

    public BufferedImage fitToSquare(BufferedImage src, int size, Color background) {
        return fitContain(src, size, size, background);
    }

    /**
     * Scale {@code src} into {@code destW}×{@code destH} preserving aspect ratio (contain).
     * The result touches at least one pair of edges: top/bottom or left/right.
     */
    public BufferedImage fitContain(BufferedImage src, int destW, int destH, Color background) {
        BufferedImage out = new BufferedImage(destW, destH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(background);
        g.fillRect(0, 0, destW, destH);
        double scale = Math.min((double) destW / src.getWidth(), (double) destH / src.getHeight());
        int w = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(src.getHeight() * scale));
        int x = (destW - w) / 2;
        int y = (destH - h) / 2;
        g.drawImage(src, x, y, w, h, null);
        g.dispose();
        return out;
    }

    /**
     * Crop transparent / paper margins so the subject can fill the board.
     * Keeps a 1px safety ring when possible so outlines are not clipped.
     */
    public BufferedImage cropToContent(BufferedImage src, Color background) {
        int minX = src.getWidth();
        int minY = src.getHeight();
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                if (!isForeground(src.getRGB(x, y), background)) continue;
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }
        if (maxX < minX || maxY < minY) {
            return src;
        }
        int pad = 1;
        minX = Math.max(0, minX - pad);
        minY = Math.max(0, minY - pad);
        maxX = Math.min(src.getWidth() - 1, maxX + pad);
        maxY = Math.min(src.getHeight() - 1, maxY + pad);
        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(src, 0, 0, w, h, minX, minY, maxX + 1, maxY + 1, null);
        g.dispose();
        return out;
    }

    public PixelArtResult generatePixelArt(BufferedImage source, int gridW, int gridH, int maxColors, Color background) {
        return generatePixelArt(source, gridW, gridH, maxColors, background, CONTENT_MARGIN_CELLS);
    }

    /**
     * @param marginCells paper border around the subject; 0 lets full-bleed illustrations fill the whole board
     */
    public PixelArtResult generatePixelArt(BufferedImage source, int gridW, int gridH, int maxColors, Color background,
                                           int marginCells) {
        validateGrid(gridW, gridH, maxColors);
        // Crop empty margins, then contain-fit inside an invisible paper margin.
        int margin = Math.min(Math.max(0, marginCells), Math.max(0, Math.min(gridW, gridH) / 2 - 1));
        int innerW = Math.max(1, gridW - margin * 2);
        int innerH = Math.max(1, gridH - margin * 2);
        int scaleFactor = 16;
        int hiInnerW = innerW * scaleFactor;
        int hiInnerH = innerH * scaleFactor;
        int hiW = gridW * scaleFactor;
        int hiH = gridH * scaleFactor;
        BufferedImage sourceRgb = toRgb(source);
        int[] crop = contentBounds(sourceRgb, background);
        BufferedImage cropped = cropToContent(sourceRgb, background);
        ArtworkPlacement placement = new ArtworkPlacement();
        placement.sourceWidth = sourceRgb.getWidth();
        placement.sourceHeight = sourceRgb.getHeight();
        placement.cropX = crop[0];
        placement.cropY = crop[1];
        placement.cropW = crop[2];
        placement.cropH = crop[3];
        double fitScale = Math.min((double) hiInnerW / cropped.getWidth(), (double) hiInnerH / cropped.getHeight());
        int fitW = Math.max(1, (int) Math.round(cropped.getWidth() * fitScale));
        int fitH = Math.max(1, (int) Math.round(cropped.getHeight() * fitScale));
        placement.x = ((hiW - hiInnerW) / 2 + (hiInnerW - fitW) / 2) / (double) scaleFactor;
        placement.y = ((hiH - hiInnerH) / 2 + (hiInnerH - fitH) / 2) / (double) scaleFactor;
        placement.w = fitW / (double) scaleFactor;
        placement.h = fitH / (double) scaleFactor;
        // Contain-fit into the true inner rectangle so non-square grids (e.g. 64×112) keep aspect ratio.
        BufferedImage innerFit = fitContain(cropped, hiInnerW, hiInnerH, background);
        BufferedImage fitted = new BufferedImage(hiW, hiH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D fg = fitted.createGraphics();
        fg.setColor(background);
        fg.fillRect(0, 0, hiW, hiH);
        int ox = (hiW - hiInnerW) / 2;
        int oy = (hiH - hiInnerH) / 2;
        fg.drawImage(innerFit, ox, oy, null);
        fg.dispose();
        fitted = boostCartoonContrast(fitted, background);
        BufferedImage mid = new BufferedImage(gridW * 2, gridH * 2, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gm = mid.createGraphics();
        gm.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        gm.drawImage(fitted, 0, 0, mid.getWidth(), mid.getHeight(), null);
        gm.dispose();
        BufferedImage lowRes = new BufferedImage(gridW, gridH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = lowRes.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(mid, 0, 0, gridW, gridH, null);
        g.dispose();

        int[][] pixels = new int[gridH][gridW];
        boolean[][] opaque = new boolean[gridH][gridW];
        List<int[]> samples = new ArrayList<>();
        for (int r = 0; r < gridH; r++) {
            for (int c = 0; c < gridW; c++) {
                int argb = lowRes.getRGB(c, r);
                pixels[r][c] = argb;
                opaque[r][c] = isForeground(argb, background);
                if (opaque[r][c]) {
                    samples.add(new int[]{(argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF});
                }
            }
        }

        int colorBudget = Math.max(2, Math.min(maxColors, props.limits().maxColors()));
        List<int[]> paletteRgb = quantizer.quantize(samples, colorBudget);
        ColorPalette palette = new ColorPalette();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < paletteRgb.size(); i++) {
            int[] rgb = paletteRgb.get(i);
            PaletteColor pc = new PaletteColor();
            pc.id = "c" + (i + 1);
            pc.number = i + 1;
            pc.hex = String.format("#%02X%02X%02X", rgb[0], rgb[1], rgb[2]);
            pc.name = ColorNameUtil.nameForHex(pc.hex);
            pc.priority = i;
            palette.colors.add(pc);
            counts.put(pc.id, 0);
        }

        PixelGrid grid = new PixelGrid();
        grid.width = gridW;
        grid.height = gridH;
        grid.backgroundColor = String.format("#%02X%02X%02X",
                background.getRed(), background.getGreen(), background.getBlue());
        int seq = 0;
        for (int r = 0; r < gridH; r++) {
            for (int c = 0; c < gridW; c++) {
                PixelCell cell = new PixelCell();
                cell.id = "p-" + r + "-" + c;
                cell.row = r;
                cell.col = c;
                if (!opaque[r][c]) {
                    // Clean worksheet: empty paper is not painted cell-by-cell.
                    cell.paintable = false;
                    cell.colorId = null;
                    cell.colorNumber = 0;
                    cell.finalColor = grid.backgroundColor;
                } else {
                    cell.paintable = true;
                    int argb = pixels[r][c];
                    int[] rgb = new int[]{(argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF};
                    int idx = nearest(paletteRgb, rgb);
                    PaletteColor pc = palette.colors.get(idx);
                    cell.colorId = pc.id;
                    cell.colorNumber = pc.number;
                    cell.finalColor = pc.hex;
                    counts.merge(pc.id, 1, Integer::sum);
                }
                cell.sequenceIndex = seq++;
                grid.cells.add(cell);
            }
        }
        for (PaletteColor pc : palette.colors) {
            pc.cellCount = counts.getOrDefault(pc.id, 0);
        }
        palette.colors.removeIf(pc -> pc.cellCount == 0);
        assignEngagementPriorities(palette, grid);
        renumber(palette, grid);
        return new PixelArtResult(grid, palette, placement);
    }

    /** {x, y, w, h} that {@link #cropToContent} keeps (whole image when nothing is foreground). */
    public int[] contentBounds(BufferedImage src, Color background) {
        int minX = src.getWidth(), minY = src.getHeight(), maxX = -1, maxY = -1;
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                if (!isForeground(src.getRGB(x, y), background)) continue;
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }
        if (maxX < minX || maxY < minY) return new int[]{0, 0, src.getWidth(), src.getHeight()};
        minX = Math.max(0, minX - 1);
        minY = Math.max(0, minY - 1);
        maxX = Math.min(src.getWidth() - 1, maxX + 1);
        maxY = Math.min(src.getHeight() - 1, maxY + 1);
        return new int[]{minX, minY, maxX - minX + 1, maxY - minY + 1};
    }

    /** Lower priority paints earlier. Face/detail colors get higher priority (mystery). */
    private void assignEngagementPriorities(ColorPalette palette, PixelGrid grid) {
        if (palette.colors.isEmpty()) return;
        double sumR = 0, sumC = 0;
        int n = 0;
        for (PixelCell cell : grid.cells) {
            if (!cell.paintable) continue;
            sumR += cell.row;
            sumC += cell.col;
            n++;
        }
        double cy = n == 0 ? grid.height / 2.0 : sumR / n;
        double cx = n == 0 ? grid.width / 2.0 : sumC / n;
        Map<String, double[]> stats = new HashMap<>();
        for (PixelCell cell : grid.cells) {
            if (!cell.paintable || cell.colorId == null) continue;
            double[] s = stats.computeIfAbsent(cell.colorId, id -> new double[4]); // count, faceHits, avgLum, -
            s[0] += 1;
            double faceBias = (cell.row < cy - grid.height * 0.05 && Math.abs(cell.col - cx) < grid.width * 0.28) ? 1 : 0;
            s[1] += faceBias;
            Color col = Color.decode(cell.finalColor.startsWith("#") ? cell.finalColor : "#" + cell.finalColor);
            s[2] += (0.299 * col.getRed() + 0.587 * col.getGreen() + 0.114 * col.getBlue()) / 255.0;
        }
        List<PaletteColor> sorted = new ArrayList<>(palette.colors);
        sorted.sort((a, b) -> {
            double[] sa = stats.getOrDefault(a.id, new double[]{1, 0, 0.5, 0});
            double[] sb = stats.getOrDefault(b.id, new double[]{1, 0, 0.5, 0});
            double faceA = sa[1] / Math.max(1, sa[0]);
            double faceB = sb[1] / Math.max(1, sb[0]);
            double scoreA = sa[0] * 0.45 - faceA * 80 - (sa[2] < 0.25 ? 40 : 0);
            double scoreB = sb[0] * 0.45 - faceB * 80 - (sb[2] < 0.25 ? 40 : 0);
            return Double.compare(scoreB, scoreA); // higher score earlier
        });
        for (int i = 0; i < sorted.size(); i++) {
            sorted.get(i).priority = i;
        }
    }

    private BufferedImage boostCartoonContrast(BufferedImage src, Color background) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                int argb = src.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                if (!isForeground(argb, background)) {
                    out.setRGB(x, y, (a << 24) | (background.getRGB() & 0x00FFFFFF));
                    continue;
                }
                r = clampByte((int) ((r - 128) * 1.18 + 128));
                g = clampByte((int) ((g - 128) * 1.18 + 128));
                b = clampByte((int) ((b - 128) * 1.18 + 128));
                out.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
            }
        }
        return out;
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }

    public void renumber(ColorPalette palette, PixelGrid grid) {
        palette.colors.sort(Comparator.comparingInt(c -> c.number));
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < palette.colors.size(); i++) {
            PaletteColor pc = palette.colors.get(i);
            pc.number = i + 1;
            if (pc.name == null || pc.name.isBlank()) {
                pc.name = ColorNameUtil.nameForHex(pc.hex);
            }
            map.put(pc.id, pc.number);
        }
        for (PixelCell cell : grid.cells) {
            if (cell.paintable && cell.colorId != null) {
                cell.colorNumber = map.getOrDefault(cell.colorId, cell.colorNumber);
            }
        }
    }

    public BufferedImage renderGridPreview(PixelGrid grid, ColorPalette palette, boolean colored, boolean numbers, int cellSize) {
        int w = grid.width * cellSize;
        int h = grid.height * cellSize;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        Color paper = Color.WHITE;
        if (grid.backgroundColor != null && !grid.backgroundColor.isBlank()) {
            try {
                paper = Color.decode(grid.backgroundColor.startsWith("#") ? grid.backgroundColor : "#" + grid.backgroundColor);
            } catch (Exception ignored) {
                paper = Color.WHITE;
            }
        }
        g.setColor(paper);
        g.fillRect(0, 0, w, h);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(8, cellSize / 2)));
        FontMetrics fm = g.getFontMetrics();
        for (PixelCell cell : grid.cells) {
            int x = cell.col * cellSize;
            int y = cell.row * cellSize;
            if (!cell.paintable) {
                g.setColor(paper);
                g.fillRect(x, y, cellSize, cellSize);
                continue;
            }
            if (colored) {
                g.setColor(Color.decode(cell.finalColor));
                g.fillRect(x, y, cellSize, cellSize);
            } else {
                g.setColor(new Color(248, 250, 252));
                g.fillRect(x, y, cellSize, cellSize);
                if (numbers) {
                    g.setColor(new Color(71, 85, 105));
                    String n = String.valueOf(cell.colorNumber);
                    int tx = x + (cellSize - fm.stringWidth(n)) / 2;
                    int ty = y + (cellSize + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(n, tx, ty);
                }
            }
            g.setColor(new Color(203, 213, 225));
            g.drawRect(x, y, cellSize - 1, cellSize - 1);
        }
        g.dispose();
        return img;
    }

    public void savePng(BufferedImage image, Path path) throws IOException {
        Files.createDirectories(path.getParent());
        ImageIO.write(image, "PNG", path.toFile());
    }

    private boolean isForeground(int argb, Color background) {
        int a = (argb >>> 24) & 0xFF;
        if (a < 32) return false;
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        int dr = r - background.getRed();
        int dg = g - background.getGreen();
        int db = b - background.getBlue();
        // Treat near-white / cream worksheet paper as background.
        boolean nearPaper = r > 228 && g > 222 && b > 200;
        return !(nearPaper || dr * dr + dg * dg + db * db < 40 * 40);
    }

    private int nearest(List<int[]> palette, int[] rgb) {
        int best = 0;
        long bestDist = Long.MAX_VALUE;
        for (int i = 0; i < palette.size(); i++) {
            int[] p = palette.get(i);
            long dr = rgb[0] - p[0];
            long dg = rgb[1] - p[1];
            long db = rgb[2] - p[2];
            long d = dr * dr + dg * dg + db * db;
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    private void validateGrid(int w, int h, int colors) {
        if (w < props.limits().minGridSize() || h < props.limits().minGridSize()
                || w > props.limits().maxGridSize() || h > props.limits().maxGridSize()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Grid size out of allowed range");
        }
        if (colors < 2 || colors > props.limits().maxColors()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Color count out of allowed range");
        }
    }

    public record PixelArtResult(PixelGrid grid, ColorPalette palette, ArtworkPlacement placement) {
        public PixelArtResult(PixelGrid grid, ColorPalette palette) {
            this(grid, palette, null);
        }
    }
}
