package com.pixelreveal.image;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MedianCutQuantizerTest {
    @Test
    void quantizesToRequestedPaletteSize() {
        MedianCutQuantizer q = new MedianCutQuantizer();
        List<int[]> samples = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            samples.add(new int[]{i, 20, 30});
            samples.add(new int[]{200, i, 10});
            samples.add(new int[]{10, 200, i});
        }
        List<int[]> palette = q.quantize(samples, 6);
        assertFalse(palette.isEmpty());
        assertTrue(palette.size() <= 6);
    }
}
