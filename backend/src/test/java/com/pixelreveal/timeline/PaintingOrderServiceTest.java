package com.pixelreveal.timeline;

import com.pixelreveal.project.model.ProjectModels.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PaintingOrderServiceTest {
    @Test
    void deterministicWithSameSeed() {
        Challenge c = challenge();
        PaintingOrderService svc = new PaintingOrderService();
        c.animation.sequence = PaintSequence.RANDOM_CELL;
        c.animation.randomSeed = 99L;
        List<PixelCell> a = svc.orderCells(c);
        List<PixelCell> b = svc.orderCells(c);
        assertEquals(a.stream().map(x -> x.id).toList(), b.stream().map(x -> x.id).toList());
    }

    @Test
    void leftToRightOrdersByColumn() {
        Challenge c = challenge();
        c.animation.sequence = PaintSequence.LEFT_TO_RIGHT;
        List<PixelCell> ordered = new PaintingOrderService().orderCells(c);
        for (int i = 1; i < ordered.size(); i++) {
            PixelCell prev = ordered.get(i - 1);
            PixelCell next = ordered.get(i);
            assertTrue(prev.col < next.col || (prev.col == next.col && prev.row <= next.row));
        }
    }

    private Challenge challenge() {
        Challenge c = new Challenge();
        c.animation = new AnimationSettings();
        c.palette = new ColorPalette();
        PaletteColor p1 = new PaletteColor(); p1.id = "c1"; p1.number = 1; p1.hex = "#FF0000"; p1.cellCount = 2;
        PaletteColor p2 = new PaletteColor(); p2.id = "c2"; p2.number = 2; p2.hex = "#00FF00"; p2.cellCount = 2;
        c.palette.colors.add(p1); c.palette.colors.add(p2);
        c.grid = new PixelGrid();
        c.grid.width = 2; c.grid.height = 2;
        c.grid.cells = new ArrayList<>();
        int n = 0;
        for (int r = 0; r < 2; r++) for (int col = 0; col < 2; col++) {
            PixelCell cell = new PixelCell();
            cell.id = "p" + n++;
            cell.row = r; cell.col = col; cell.paintable = true;
            cell.colorId = (r + col) % 2 == 0 ? "c1" : "c2";
            cell.colorNumber = (r + col) % 2 == 0 ? 1 : 2;
            cell.finalColor = cell.colorNumber == 1 ? "#FF0000" : "#00FF00";
            c.grid.cells.add(cell);
        }
        return c;
    }
}
