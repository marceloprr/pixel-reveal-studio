package com.pixelreveal.timeline;

import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.PaintSequence;
import com.pixelreveal.project.model.ProjectModels.PaletteColor;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

@Service
public class PaintingOrderService {

    public List<PaletteColor> orderedColors(Challenge challenge) {
        List<PaletteColor> colors = new ArrayList<>(challenge.palette.colors);
        // Higher priority paints later (mystery)
        colors.sort(Comparator.comparingInt((PaletteColor c) -> c.priority).thenComparingInt(c -> c.number));
        if (!challenge.customColorOrder.isEmpty()) {
            Map<Integer, Integer> order = new HashMap<>();
            for (int i = 0; i < challenge.customColorOrder.size(); i++) {
                order.put(challenge.customColorOrder.get(i), i);
            }
            colors.sort(Comparator.comparingInt(c -> order.getOrDefault(c.number, 999)));
        } else {
            switch (challenge.animation.sequence) {
                case LARGEST_FIRST -> colors.sort(Comparator.comparingInt((PaletteColor c) -> -c.cellCount));
                case SMALLEST_FIRST -> colors.sort(Comparator.comparingInt(c -> c.cellCount));
                default -> {}
            }
        }
        return colors;
    }

    public List<PixelCell> orderCells(Challenge challenge) {
        List<PaletteColor> colors = orderedColors(challenge);
        Map<String, List<PixelCell>> byColor = challenge.grid.cells.stream()
                .filter(c -> c.paintable)
                .collect(Collectors.groupingBy(c -> c.colorId));
        Random random = new Random(challenge.animation.randomSeed);
        List<PixelCell> result = new ArrayList<>();

        PaintSequence seq = challenge.animation.sequence;
        if (seq == PaintSequence.RANDOM_CELL) {
            List<PixelCell> all = new ArrayList<>(challenge.grid.cells.stream().filter(c -> c.paintable).toList());
            shuffle(all, random);
            return all;
        }

        if (seq == PaintSequence.LEFT_TO_RIGHT || seq == PaintSequence.RIGHT_TO_LEFT
                || seq == PaintSequence.TOP_TO_BOTTOM || seq == PaintSequence.BOTTOM_TO_TOP
                || seq == PaintSequence.SPIRAL || seq == PaintSequence.CENTER_OUT || seq == PaintSequence.OUTSIDE_IN) {
            List<PixelCell> all = new ArrayList<>(challenge.grid.cells.stream().filter(c -> c.paintable).toList());
            return sortSpatially(all, challenge.grid.width, challenge.grid.height, seq);
        }

        for (PaletteColor color : colors) {
            List<PixelCell> cells = new ArrayList<>(byColor.getOrDefault(color.id, List.of()));
            if (challenge.animation.randomWithinColorGroup) {
                shuffle(cells, random);
            } else {
                cells.sort(Comparator.comparingInt((PixelCell c) -> c.row).thenComparingInt(c -> c.col));
            }
            result.addAll(cells);
        }
        return result;
    }

    private List<PixelCell> sortSpatially(List<PixelCell> cells, int w, int h, PaintSequence seq) {
        return switch (seq) {
            case LEFT_TO_RIGHT -> cells.stream().sorted(Comparator.comparingInt((PixelCell c) -> c.col).thenComparingInt(c -> c.row)).toList();
            case RIGHT_TO_LEFT -> cells.stream().sorted(Comparator.comparingInt((PixelCell c) -> -c.col).thenComparingInt(c -> c.row)).toList();
            case TOP_TO_BOTTOM -> cells.stream().sorted(Comparator.comparingInt((PixelCell c) -> c.row).thenComparingInt(c -> c.col)).toList();
            case BOTTOM_TO_TOP -> cells.stream().sorted(Comparator.comparingInt((PixelCell c) -> -c.row).thenComparingInt(c -> c.col)).toList();
            case CENTER_OUT -> cells.stream().sorted(Comparator.comparingDouble(c -> dist(c, w, h))).toList();
            case OUTSIDE_IN -> cells.stream().sorted(Comparator.comparingDouble(c -> -dist(c, w, h))).toList();
            case SPIRAL -> spiral(cells, w, h);
            default -> cells;
        };
    }

    private double dist(PixelCell c, int w, int h) {
        double cx = (w - 1) / 2.0;
        double cy = (h - 1) / 2.0;
        return Math.hypot(c.col - cx, c.row - cy);
    }

    private List<PixelCell> spiral(List<PixelCell> cells, int w, int h) {
        Map<String, PixelCell> map = new HashMap<>();
        for (PixelCell c : cells) map.put(c.row + ":" + c.col, c);
        List<PixelCell> out = new ArrayList<>();
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        while (top <= bottom && left <= right) {
            for (int c = left; c <= right; c++) addIf(map, out, top, c);
            top++;
            for (int r = top; r <= bottom; r++) addIf(map, out, r, right);
            right--;
            if (top <= bottom) {
                for (int c = right; c >= left; c--) addIf(map, out, bottom, c);
                bottom--;
            }
            if (left <= right) {
                for (int r = bottom; r >= top; r--) addIf(map, out, r, left);
                left++;
            }
        }
        return out;
    }

    private void addIf(Map<String, PixelCell> map, List<PixelCell> out, int r, int c) {
        PixelCell cell = map.get(r + ":" + c);
        if (cell != null) out.add(cell);
    }

    private void shuffle(List<PixelCell> cells, Random random) {
        for (int i = cells.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            PixelCell tmp = cells.get(i);
            cells.set(i, cells.get(j));
            cells.set(j, tmp);
        }
    }
}
