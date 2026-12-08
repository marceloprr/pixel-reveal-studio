package com.pixelreveal.image;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Component
public class MedianCutQuantizer {

    public List<int[]> quantize(List<int[]> samples, int maxColors) {
        if (samples.isEmpty()) {
            return List.of(new int[]{128, 128, 128});
        }
        List<Bucket> buckets = new ArrayList<>();
        buckets.add(new Bucket(new ArrayList<>(samples)));
        while (buckets.size() < maxColors) {
            Bucket largest = buckets.stream().max(Comparator.comparingInt(b -> b.range())).orElse(null);
            if (largest == null || largest.pixels.size() < 2) break;
            buckets.remove(largest);
            buckets.addAll(largest.split());
        }
        List<int[]> palette = new ArrayList<>();
        for (Bucket b : buckets) {
            palette.add(b.average());
        }
        mergeSimilar(palette, 18);
        return palette;
    }

    private void mergeSimilar(List<int[]> palette, int threshold) {
        boolean changed = true;
        while (changed && palette.size() > 1) {
            changed = false;
            outer:
            for (int i = 0; i < palette.size(); i++) {
                for (int j = i + 1; j < palette.size(); j++) {
                    int[] a = palette.get(i);
                    int[] b = palette.get(j);
                    int dist = Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]) + Math.abs(a[2] - b[2]);
                    if (dist <= threshold) {
                        a[0] = (a[0] + b[0]) / 2;
                        a[1] = (a[1] + b[1]) / 2;
                        a[2] = (a[2] + b[2]) / 2;
                        palette.remove(j);
                        changed = true;
                        break outer;
                    }
                }
            }
        }
    }

    private static class Bucket {
        final List<int[]> pixels;
        Bucket(List<int[]> pixels) { this.pixels = pixels; }
        int range() {
            int[] min = {255, 255, 255};
            int[] max = {0, 0, 0};
            for (int[] p : pixels) {
                for (int i = 0; i < 3; i++) {
                    min[i] = Math.min(min[i], p[i]);
                    max[i] = Math.max(max[i], p[i]);
                }
            }
            return Math.max(max[0] - min[0], Math.max(max[1] - min[1], max[2] - min[2]));
        }
        List<Bucket> split() {
            int channel = dominantChannel();
            pixels.sort(Comparator.comparingInt(p -> p[channel]));
            int mid = pixels.size() / 2;
            return List.of(
                    new Bucket(new ArrayList<>(pixels.subList(0, mid))),
                    new Bucket(new ArrayList<>(pixels.subList(mid, pixels.size())))
            );
        }
        int dominantChannel() {
            int[] min = {255, 255, 255};
            int[] max = {0, 0, 0};
            for (int[] p : pixels) {
                for (int i = 0; i < 3; i++) {
                    min[i] = Math.min(min[i], p[i]);
                    max[i] = Math.max(max[i], p[i]);
                }
            }
            int r = max[0] - min[0], g = max[1] - min[1], b = max[2] - min[2];
            if (r >= g && r >= b) return 0;
            if (g >= r && g >= b) return 1;
            return 2;
        }
        int[] average() {
            long r = 0, g = 0, b = 0;
            for (int[] p : pixels) {
                r += p[0]; g += p[1]; b += p[2];
            }
            int n = Math.max(1, pixels.size());
            return new int[]{(int) (r / n), (int) (g / n), (int) (b / n)};
        }
    }
}
