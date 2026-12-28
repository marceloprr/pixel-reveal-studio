package com.pixelreveal.rendering;

import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.ColorPalette;
import com.pixelreveal.project.model.ProjectModels.PaletteColor;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FrameRendererSwatchTest {
    private Challenge challenge(int colors, int max) {
        Challenge c = new Challenge();
        c.palette = new ColorPalette();
        for (int i = 1; i <= colors; i++) {
            PaletteColor pc = new PaletteColor();
            pc.id = "c" + i;
            pc.number = i;
            pc.hex = "#112233";
            pc.cellCount = 10;
            c.palette.colors.add(pc);
        }
        c.maxVisibleSwatches = max;
        return c;
    }

    private static List<String> ids(List<PaletteColor> colors) {
        return colors.stream().map(c -> c.id).toList();
    }

    private static Map<String, Integer> painted(String... doneIds) {
        Map<String, Integer> m = new HashMap<>();
        for (String id : doneIds) m.put(id, 10);
        return m;
    }

    @Test
    void zeroMeansShowAll() {
        Challenge c = challenge(12, 0);
        assertSame(c.palette.colors, FrameRenderer.visibleSwatches(c, Map.of(), null));
    }

    @Test
    void smallPalettesAreUntouched() {
        Challenge c = challenge(5, 6);
        assertEquals(5, FrameRenderer.visibleSwatches(c, Map.of(), "c1").size());
    }

    @Test
    void startsWithTheFirstIncompleteColors() {
        Challenge c = challenge(12, 6);
        assertEquals(List.of("c1", "c2", "c3", "c4", "c5", "c6"),
                ids(FrameRenderer.visibleSwatches(c, Map.of(), "c1")));
    }

    @Test
    void completedColorsAreDroppedFirstSoTheWindowSlides() {
        Challenge c = challenge(12, 6);
        Map<String, Integer> p = painted("c1", "c2", "c3");
        assertEquals(List.of("c4", "c5", "c6", "c7", "c8", "c9"),
                ids(FrameRenderer.visibleSwatches(c, p, "c4")));
    }

    @Test
    void activeColorIsAlwaysVisibleEvenIfLateInThePalette() {
        Challenge c = challenge(12, 4);
        assertEquals(List.of("c1", "c2", "c3", "c10"),
                ids(FrameRenderer.visibleSwatches(c, Map.of(), "c10")));
    }

    @Test
    void lastColorsFillRemainingSlotsWithMostRecentlyCompleted() {
        Challenge c = challenge(8, 6);
        Map<String, Integer> p = painted("c1", "c2", "c3", "c4", "c5", "c6");
        List<PaletteColor> v = FrameRenderer.visibleSwatches(c, p, "c7");
        assertEquals(6, v.size());
        assertTrue(ids(v).containsAll(List.of("c7", "c8")), ids(v).toString());
        assertEquals(List.of("c3", "c4", "c5", "c6", "c7", "c8"), ids(v), "palette order preserved");
    }

    @Test
    void partiallyPaintedColorStaysVisible() {
        Challenge c = challenge(10, 3);
        Map<String, Integer> p = new HashMap<>(painted("c1"));
        p.put("c2", 4);
        assertEquals(List.of("c2", "c3", "c4"), ids(FrameRenderer.visibleSwatches(c, p, "c2")));
    }
}
