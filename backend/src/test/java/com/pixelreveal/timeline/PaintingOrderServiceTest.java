package com.pixelreveal.timeline;

import com.pixelreveal.project.model.ProjectModels.AnimationSettings;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.ColorPalette;
import com.pixelreveal.project.model.ProjectModels.PaintSequence;
import com.pixelreveal.project.model.ProjectModels.PaletteColor;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.PixelGrid;
import com.pixelreveal.project.model.ProjectModels.RecognitionRegion;
import com.pixelreveal.project.model.ProjectModels.RecognitionSettings;
import com.pixelreveal.project.model.ProjectModels.RevealBias;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
    void waveOrderIsDeterministicAndPaintsEveryCellOnce() {
        Challenge c = featureGrid();
        c.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        c.revealBias = RevealBias.FEATURES_LATE;
        PaintingOrderService svc = new PaintingOrderService();
        List<PixelCell> a = svc.orderCells(c);
        List<PixelCell> b = svc.orderCells(c);
        assertEquals(a.stream().map(x -> x.id).toList(), b.stream().map(x -> x.id).toList());
        assertEquals(c.grid.cells.stream().filter(x -> x.paintable).count(), a.size());
        Set<String> seen = new HashSet<>();
        for (PixelCell cell : a) {
            assertTrue(seen.add(cell.id), "duplicate paint " + cell.id);
        }
    }

    @Test
    void waveOrderAvoidsNeighborClumps() {
        Challenge c = featureGrid();
        c.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        c.revealBias = RevealBias.BALANCED;
        List<PixelCell> order = new PaintingOrderService().orderCells(c);
        int adjacentSteps = 0;
        for (int i = 1; i < order.size(); i++) {
            PixelCell a = order.get(i - 1);
            PixelCell b = order.get(i);
            if (Math.abs(a.row - b.row) + Math.abs(a.col - b.col) == 1) adjacentSteps++;
        }
        double frac = adjacentSteps / (double) Math.max(1, order.size() - 1);
        // Speckled paint should rarely walk cell-to-neighbor (avoids filling awkward rectangles).
        assertTrue(frac < 0.28, "adjacent step fraction=" + frac);
    }

    @Test
    void featuresLateDelaysHighRecognitionCellsVersusFeaturesEarly() {
        Challenge late = featureGrid();
        late.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        late.revealBias = RevealBias.FEATURES_LATE;
        Challenge early = featureGrid();
        early.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        early.revealBias = RevealBias.FEATURES_EARLY;

        PaintingOrderService svc = new PaintingOrderService();
        List<PixelCell> lateOrder = svc.orderCells(late);
        List<PixelCell> earlyOrder = svc.orderCells(early);
        // Dark eye pixels are the sharpest identity cue; Hard should place them later on average.
        java.util.function.Predicate<PixelCell> eyes = c -> (c.row == 5 || c.row == 6) && (c.col == 5 || c.col == 6);
        double lateEyes = averageIndex(lateOrder, eyes);
        double earlyEyes = averageIndex(earlyOrder, eyes);
        assertTrue(lateEyes > earlyEyes,
                "hard should paint eye cells later: late=" + lateEyes + " early=" + earlyEyes);
        // Both difficulties should still hold most of the face past the opening fifth.
        assertTrue(fractionMatchingByProgress(earlyOrder, 0.20, eyes) < 0.75);
        assertTrue(fractionMatchingByProgress(lateOrder, 0.20, eyes) < 0.5);
    }

    @Test
    void highImportanceRegionSpecklesBeforeHalfPaint() {
        Challenge c = featureGrid();
        c.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        c.revealBias = RevealBias.FEATURES_EARLY;
        c.recognition = new RecognitionSettings();
        RecognitionRegion face = new RecognitionRegion();
        face.name = "face";
        face.importance = 100;
        face.x = 4 / 12.0;
        face.y = 4 / 12.0;
        face.w = 4 / 12.0;
        face.h = 4 / 12.0;
        c.recognition.regions.add(face);
        List<PixelCell> order = new PaintingOrderService().orderCells(c);
        java.util.function.Predicate<PixelCell> faceCells =
                cell -> cell.row >= 4 && cell.row <= 7 && cell.col >= 4 && cell.col <= 7;
        // Mid-top identity boxes must not stay fully blank until late — some speckles earlier.
        assertTrue(fractionMatchingByProgress(order, 0.45, faceCells) >= 0.12,
                "expected some face cells before 45% paint");
        assertTrue(fractionMatchingByProgress(order, 0.20, faceCells) < 0.85,
                "should still avoid dumping the whole face in the opening fifth");
    }

    @Test
    void semanticRegionsRaiseImportanceInsideAnnotatedBoxes() {
        Challenge c = featureGrid();
        c.recognition = new RecognitionSettings();
        c.recognition.subject = "test";
        RecognitionRegion face = new RecognitionRegion();
        face.name = "face";
        face.importance = 100;
        face.x = 4 / 12.0;
        face.y = 4 / 12.0;
        face.w = 4 / 12.0;
        face.h = 4 / 12.0;
        c.recognition.regions.add(face);
        PaintingOrderService svc = new PaintingOrderService();
        float[] imp = svc.computeImportance(c);
        float faceAvg = 0;
        float edgeAvg = 0;
        int fn = 0, en = 0;
        for (int r = 0; r < 12; r++) for (int col = 0; col < 12; col++) {
            float v = imp[r * 12 + col];
            if (r >= 4 && r <= 7 && col >= 4 && col <= 7) {
                faceAvg += v;
                fn++;
            } else if (r == 0 || col == 0) {
                edgeAvg += v;
                en++;
            }
        }
        assertTrue(fn > 0 && en > 0);
        assertTrue(faceAvg / fn > edgeAvg / en,
                "face=" + (faceAvg / fn) + " edge=" + (edgeAvg / en));
    }

    @Test
    void recognitionWindowsAreOrderedByDifficulty() {
        double[] easy = PaintingOrderService.recognitionWindow(RevealBias.FEATURES_EARLY);
        double[] medium = PaintingOrderService.recognitionWindow(RevealBias.BALANCED);
        double[] hard = PaintingOrderService.recognitionWindow(RevealBias.FEATURES_LATE);
        assertTrue(easy[0] < medium[0] && medium[0] < hard[0]);
        assertTrue(easy[1] < medium[1] && medium[1] < hard[1]);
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

    @Test
    void nullPaletteAndGridReturnEmpty() {
        PaintingOrderService svc = new PaintingOrderService();
        Challenge empty = new Challenge();
        empty.animation = new AnimationSettings();
        assertTrue(svc.orderedColors(empty).isEmpty());
        assertTrue(svc.orderCells(empty).isEmpty());
        empty.palette = null;
        empty.grid = null;
        assertTrue(svc.orderedColors(empty).isEmpty());
        assertTrue(svc.orderCells(empty).isEmpty());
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

    /** 12×12 grid: large edge scenery + small dark center cluster (synthetic subject). */
    private Challenge featureGrid() {
        Challenge c = new Challenge();
        c.animation = new AnimationSettings();
        c.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        c.animation.randomSeed = 42L;
        c.palette = new ColorPalette();
        PaletteColor sky = new PaletteColor(); sky.id = "sky"; sky.number = 1; sky.hex = "#87CEEB"; sky.cellCount = 0;
        PaletteColor body = new PaletteColor(); body.id = "body"; body.number = 2; body.hex = "#C4A574"; body.cellCount = 0;
        PaletteColor eye = new PaletteColor(); eye.id = "eye"; eye.number = 3; eye.hex = "#1A1A1A"; eye.cellCount = 0;
        c.palette.colors.add(sky); c.palette.colors.add(body); c.palette.colors.add(eye);
        c.grid = new PixelGrid();
        c.grid.width = 12;
        c.grid.height = 12;
        c.grid.cells = new ArrayList<>();
        int n = 0;
        for (int r = 0; r < 12; r++) {
            for (int col = 0; col < 12; col++) {
                PixelCell cell = new PixelCell();
                cell.id = "p" + n++;
                cell.row = r;
                cell.col = col;
                cell.paintable = true;
                boolean face = r >= 4 && r <= 7 && col >= 4 && col <= 7;
                boolean eyePix = (r == 5 || r == 6) && (col == 5 || col == 6);
                if (eyePix) {
                    cell.colorId = "eye";
                    cell.colorNumber = 3;
                    cell.finalColor = "#1A1A1A";
                    eye.cellCount++;
                } else if (face) {
                    cell.colorId = "body";
                    cell.colorNumber = 2;
                    cell.finalColor = "#C4A574";
                    body.cellCount++;
                } else {
                    cell.colorId = "sky";
                    cell.colorNumber = 1;
                    cell.finalColor = "#87CEEB";
                    sky.cellCount++;
                }
                c.grid.cells.add(cell);
            }
        }
        return c;
    }

    private static double averageIndex(List<PixelCell> order, java.util.function.Predicate<PixelCell> match) {
        double sum = 0;
        int n = 0;
        for (int i = 0; i < order.size(); i++) {
            if (match.test(order.get(i))) {
                sum += i;
                n++;
            }
        }
        assertTrue(n > 0);
        return sum / n;
    }

    /** Share of matching cells that appear in the first {@code progress} fraction of the paint order. */
    private static double fractionMatchingByProgress(List<PixelCell> order, double progress,
                                                     java.util.function.Predicate<PixelCell> match) {
        int cutoff = Math.max(1, (int) Math.round(order.size() * progress));
        int matchTotal = 0;
        int matchEarly = 0;
        for (int i = 0; i < order.size(); i++) {
            if (!match.test(order.get(i))) continue;
            matchTotal++;
            if (i < cutoff) matchEarly++;
        }
        assertTrue(matchTotal > 0);
        return matchEarly / (double) matchTotal;
    }
}
