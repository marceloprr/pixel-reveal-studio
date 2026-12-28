package com.pixelreveal.rendering;

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;

import static org.junit.jupiter.api.Assertions.*;

class VideoSceneThemeTest {

    @Test
    void studioLayoutUsesFormerPaletteStripForCluesWithoutPalette() {
        VideoSceneTheme.Layout l = VideoSceneTheme.studioLayout(1080, 1920);
        assertEquals(76, l.header().height);
        assertEquals(0, l.palette().height);
        assertEquals(80, l.clue().height);
        assertTrue(l.hasClueArea());
        assertTrue(l.board().height > 1450, "board height=" + l.board().height);
        assertEquals(56, l.progress().height);
        assertEquals(156, l.message().height);
        assertEquals(l.header().y + l.header().height, l.clue().y);
        assertEquals(l.clue().y + l.clue().height, l.board().y);
        assertFalse(rectsOverlap(l.clue(), l.board()));
        assertTrue(l.safeSide() >= 20 && l.safeSide() <= 40, "safeSide=" + l.safeSide());
        assertTrue(l.board().width >= Math.round(1080 * 0.90));
    }

    @Test
    void clueAndBoardDoNotOverlapAcrossAspectRatios() {
        for (int[] size : new int[][]{{1080, 1920}, {720, 1280}, {540, 960}}) {
            VideoSceneTheme.Layout l = VideoSceneTheme.studioLayout(size[0], size[1]);
            assertEquals(l.palette().y + l.palette().height, l.clue().y);
            assertEquals(l.clue().y + l.clue().height, l.board().y);
            assertEquals(l.board().y + l.board().height, l.progress().y);
            assertFalse(rectsOverlap(l.clue(), l.board()), size[0] + "x" + size[1]);
        }
    }

    @Test
    void artworkFitPreservesAspectRatioInsideBoard() {
        VideoSceneTheme.Layout l = VideoSceneTheme.studioLayout(1080, 1920);
        int cols = 64, rows = 112;
        int pad = l.s(8);
        int maxW = l.board().width - pad * 2;
        int maxH = l.board().height - pad * 2 - pad / 2;
        int cell = Math.max(1, Math.min(maxW / cols, maxH / rows));
        int artW = cell * cols;
        int artH = cell * rows;
        assertEquals(cols / (double) rows, artW / (double) artH, 1e-9);
        assertTrue(artW <= l.board().width);
        assertTrue(artH <= l.board().height);
        // Compact chrome with slightly taller progress/CTA still keeps a large painting.
        assertTrue(cell >= 12, "cell=" + cell);
        assertTrue(artW / 1080.0 >= 0.70, "art width ratio=" + (artW / 1080.0));
    }

    @Test
    void revealBoardSpansClueThroughProgress() {
        VideoSceneTheme.Layout l = VideoSceneTheme.studioLayout(1080, 1920);
        Rectangle reveal = VideoSceneTheme.revealBoard(l);
        assertEquals(l.clue().y, reveal.y);
        assertEquals(l.message().y, reveal.y + reveal.height);
        assertTrue(reveal.height > l.board().height);
    }

    @Test
    void classicLayoutAlsoExposesClueZone() {
        VideoSceneTheme.Layout l = VideoSceneTheme.layout(1080, 1920, true, true);
        assertNotNull(l.clue());
        assertTrue(l.clue().height > 0);
        assertEquals(l.clue().y + l.clue().height, l.board().y);
    }

    private static boolean rectsOverlap(Rectangle a, Rectangle b) {
        return a.x < b.x + b.width && a.x + a.width > b.x && a.y < b.y + b.height && a.y + a.height > b.y;
    }
}
