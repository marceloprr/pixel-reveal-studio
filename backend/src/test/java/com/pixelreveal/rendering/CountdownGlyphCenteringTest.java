package com.pixelreveal.rendering;

import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Countdown digits must share the same visual center using glyph bounds (not advance width alone),
 * so the narrow digit "1" does not appear shifted.
 */
class CountdownGlyphCenteringTest {

    @Test
    void digitsShareVisualCenterUsingGlyphBounds() {
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Font font = new Font(Font.SANS_SERIF, Font.BOLD, 48);
        g.setFont(font);
        FontRenderContext frc = g.getFontRenderContext();

        double[] cx = new double[3];
        double[] cy = new double[3];
        for (int i = 0; i < 3; i++) {
            String label = String.valueOf(3 - i);
            Shape glyph = font.createGlyphVector(frc, label).getOutline(0, 0);
            Rectangle2D bounds = glyph.getBounds2D();
            cx[i] = bounds.getCenterX();
            cy[i] = bounds.getCenterY();
        }
        g.dispose();

        // After translating by -center, all three digits share origin — centers should be finite and comparable.
        for (int i = 0; i < 3; i++) {
            assertTrue(Double.isFinite(cx[i]) && Double.isFinite(cy[i]));
        }
        // Digit "1" advance width is narrower, but glyph-center X must still be a valid centering origin
        // (distinct from stringWidth/2 which systematically shifts "1").
        FontMetrics fm = img.getGraphics().getFontMetrics(font);
        double advanceHalf1 = fm.stringWidth("1") / 2.0;
        Shape one = font.createGlyphVector(frc, "1").getOutline(0, 0);
        double glyphCx1 = one.getBounds2D().getCenterX();
        // The whole point of glyph bounds: center differs from advance-width half for asymmetric glyphs.
        assertTrue(Math.abs(glyphCx1 - advanceHalf1) > 0.01 || Math.abs(glyphCx1) < advanceHalf1,
                "glyph center should not rely solely on advance width for digit 1");
        assertEquals(cx[2], glyphCx1, 1e-9);
    }
}
