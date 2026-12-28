package com.pixelreveal.image;

import com.pixelreveal.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class ImageProcessingServiceTest {
    @Test
    void generatesNumberedGrid() {
        AppProperties props = new AppProperties(
                new AppProperties.Storage("./data-test"),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources("../res")
        );
        ImageProcessingService svc = new ImageProcessingService(props, new MedianCutQuantizer());
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED); g.fillRect(0, 0, 32, 64);
        g.setColor(Color.BLUE); g.fillRect(32, 0, 32, 64);
        g.dispose();
        var result = svc.generatePixelArt(img, 16, 16, 4, Color.BLACK);
        assertEquals(16, result.grid().width);
        assertFalse(result.palette().colors.isEmpty());
        assertTrue(result.grid().cells.stream().anyMatch(c -> c.paintable && c.colorNumber > 0));
        // Outer CONTENT_MARGIN_CELLS ring stays empty paper; interior cells are numbered.
        int m = ImageProcessingService.CONTENT_MARGIN_CELLS;
        assertTrue(result.grid().cells.stream()
                .filter(c -> c.row >= m && c.row < 16 - m && c.col >= m && c.col < 16 - m)
                .allMatch(c -> c.paintable && c.colorNumber > 0));
    }

    @Test
    void cropsAndContainFitsSubjectToTouchBoardEdges() {
        AppProperties props = new AppProperties(
                new AppProperties.Storage("./data-test"),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources("../res")
        );
        ImageProcessingService svc = new ImageProcessingService(props, new MedianCutQuantizer());
        // Small subject centered on a large paper canvas (like sample strawberry padding).
        BufferedImage img = new BufferedImage(200, 200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(255, 251, 235));
        g.fillRect(0, 0, 200, 200);
        g.setColor(new Color(239, 68, 68));
        g.fillOval(80, 70, 40, 55);
        g.dispose();

        var result = svc.generatePixelArt(img, 24, 24, 4, new Color(255, 251, 235));
        long paintable = result.grid().cells.stream().filter(c -> c.paintable).count();
        assertTrue(paintable > 24 * 24 * 0.20, "subject should fill a large share of the board after crop+contain");

        int margin = ImageProcessingService.CONTENT_MARGIN_CELLS;
        boolean outerRingClear = result.grid().cells.stream()
                .filter(c -> c.row < margin || c.row >= 24 - margin || c.col < margin || c.col >= 24 - margin)
                .noneMatch(c -> c.paintable);
        assertTrue(outerRingClear, "outer " + margin + "-cell ring should stay empty paper");

        boolean reachesMargin = false;
        for (var cell : result.grid().cells) {
            if (!cell.paintable) continue;
            if (cell.row == margin || cell.row == 23 - margin || cell.col == margin || cell.col == 23 - margin) {
                reachesMargin = true;
                break;
            }
        }
        assertTrue(reachesMargin, "subject should reach the invisible " + margin + "-cell margin");
    }

    @Test
    void nonSquareGridKeepsArtworkAspectRatio() {
        AppProperties props = new AppProperties(
                new AppProperties.Storage("./data-test"),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources("../res")
        );
        ImageProcessingService svc = new ImageProcessingService(props, new MedianCutQuantizer());
        // 2:1 landscape artwork into a tall 32x56 grid: must be letterboxed, not clipped to a square box.
        BufferedImage img = new BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(220, 40, 40));
        g.fillRect(0, 0, 200, 100);
        g.dispose();

        var result = svc.generatePixelArt(img, 32, 56, 4, Color.WHITE);
        int minC = Integer.MAX_VALUE, maxC = -1, minR = Integer.MAX_VALUE, maxR = -1;
        for (var cell : result.grid().cells) {
            if (!cell.paintable) continue;
            minC = Math.min(minC, cell.col);
            maxC = Math.max(maxC, cell.col);
            minR = Math.min(minR, cell.row);
            maxR = Math.max(maxR, cell.row);
        }
        double w = maxC - minC + 1;
        double h = maxR - minR + 1;
        assertEquals(2.0, w / h, 0.35, "artwork should stay ~2:1, was " + w + "x" + h);
        assertTrue(w >= 24 && w <= 26, "inner width should be 32 - 2*margin, was " + w);
        assertTrue(h < 20, "landscape art must not be stretched to fill the tall grid, was " + h);
    }

    @Test
    void keepsPaperBackgroundNonPaintableAroundSubject() {
        AppProperties props = new AppProperties(
                new AppProperties.Storage("./data-test"),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources("../res")
        );
        ImageProcessingService svc = new ImageProcessingService(props, new MedianCutQuantizer());
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(255, 251, 235));
        g.fillRect(0, 0, 64, 64);
        g.setColor(new Color(76, 175, 80));
        g.fillOval(16, 18, 32, 28);
        g.dispose();

        var result = svc.generatePixelArt(img, 16, 16, 6, new Color(255, 251, 235));
        assertEquals(16 * 16, result.grid().cells.size());
        assertTrue(result.grid().cells.stream().anyMatch(c -> c.paintable && c.colorNumber > 0));
        long paper = result.grid().cells.stream().filter(c -> !c.paintable).count();
        assertTrue(paper > 10, "expected clean worksheet paper around the subject");
        assertTrue(result.palette().colors.stream().noneMatch(c -> "bg".equals(c.id)));
    }
}
