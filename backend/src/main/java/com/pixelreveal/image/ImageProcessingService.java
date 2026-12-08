package com.pixelreveal.image;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.config.AppProperties;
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
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(background);
        g.fillRect(0, 0, size, size);
        double scale = Math.min((double) size / src.getWidth(), (double) size / src.getHeight());
        int w = (int) Math.round(src.getWidth() * scale);
        int h = (int) Math.round(src.getHeight() * scale);
        int x = (size - w) / 2;
        int y = (size - h) / 2;
        g.drawImage(src, x, y, w, h, null);
        g.dispose();
        return out;
    }

    public PixelArtResult generatePixelArt(BufferedImage source, int gridW, int gridH, int maxColors, Color background) {
        validateGrid(gridW, gridH, maxColors);
        BufferedImage fitted = fitToSquare(toRgb(source), Math.max(gridW, gridH) * 8, background);
        BufferedImage lowRes = new BufferedImage(gridW, gridH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = lowRes.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(fitted, 0, 0, gridW, gridH, null);
        g.dispose();

        int[][] pixels = new int[gridH][gridW];
        boolean[][] opaque = new boolean[gridH][gridW];
        List<int[]> samples = new ArrayList<>();
        for (int r = 0; r < gridH; r++) {
            for (int c = 0; c < gridW; c++) {
                int argb = lowRes.getRGB(c, r);
                int a = (argb >>> 24) & 0xFF;
                opaque[r][c] = a >= 32;
                pixels[r][c] = argb;
                if (opaque[r][c]) {
                    samples.add(new int[]{(argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF});
                }
            }
        }

        List<int[]> paletteRgb = quantizer.quantize(samples, Math.max(1, Math.min(maxColors, props.limits().maxColors())));
        ColorPalette palette = new ColorPalette();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < paletteRgb.size(); i++) {
            int[] rgb = paletteRgb.get(i);
            PaletteColor pc = new PaletteColor();
            pc.id = "c" + (i + 1);
            pc.number = i + 1;
            pc.hex = String.format("#%02X%02X%02X", rgb[0], rgb[1], rgb[2]);
            pc.priority = i;
            palette.colors.add(pc);
            counts.put(pc.id, 0);
        }

        PixelGrid grid = new PixelGrid();
        grid.width = gridW;
        grid.height = gridH;
        int seq = 0;
        for (int r = 0; r < gridH; r++) {
            for (int c = 0; c < gridW; c++) {
                PixelCell cell = new PixelCell();
                cell.id = "p-" + r + "-" + c;
                cell.row = r;
                cell.col = c;
                if (!opaque[r][c]) {
                    cell.paintable = false;
                    cell.colorId = null;
                    cell.colorNumber = 0;
                    cell.finalColor = "#00000000";
                } else {
                    int argb = pixels[r][c];
                    int[] rgb = new int[]{(argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF};
                    int idx = nearest(paletteRgb, rgb);
                    PaletteColor pc = palette.colors.get(idx);
                    cell.paintable = true;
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
        renumber(palette, grid);
        return new PixelArtResult(grid, palette);
    }

    public void renumber(ColorPalette palette, PixelGrid grid) {
        palette.colors.sort(Comparator.comparingInt(c -> c.number));
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < palette.colors.size(); i++) {
            PaletteColor pc = palette.colors.get(i);
            pc.number = i + 1;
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
        g.setColor(new Color(30, 41, 59));
        g.fillRect(0, 0, w, h);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(8, cellSize / 2)));
        FontMetrics fm = g.getFontMetrics();
        for (PixelCell cell : grid.cells) {
            int x = cell.col * cellSize;
            int y = cell.row * cellSize;
            if (!cell.paintable) {
                continue;
            }
            if (colored) {
                g.setColor(Color.decode(cell.finalColor));
                g.fillRect(x, y, cellSize, cellSize);
            } else {
                g.setColor(new Color(51, 65, 85));
                g.fillRect(x, y, cellSize, cellSize);
                if (numbers) {
                    g.setColor(new Color(148, 163, 184));
                    String n = String.valueOf(cell.colorNumber);
                    int tx = x + (cellSize - fm.stringWidth(n)) / 2;
                    int ty = y + (cellSize + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(n, tx, ty);
                }
            }
            g.setColor(new Color(51, 65, 85));
            g.drawRect(x, y, cellSize - 1, cellSize - 1);
        }
        g.dispose();
        return img;
    }

    public void savePng(BufferedImage image, Path path) throws IOException {
        Files.createDirectories(path.getParent());
        ImageIO.write(image, "PNG", path.toFile());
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

    public record PixelArtResult(PixelGrid grid, ColorPalette palette) {}
}
