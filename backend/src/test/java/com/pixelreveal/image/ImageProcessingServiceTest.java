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
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096)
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
    }
}
