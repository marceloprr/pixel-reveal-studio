package com.pixelreveal.timeline;

import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.PaintSequence;
import com.pixelreveal.project.model.ProjectModels.PaletteColor;
import com.pixelreveal.project.model.ProjectModels.PixelCell;
import com.pixelreveal.project.model.ProjectModels.RecognitionRegion;
import com.pixelreveal.project.model.ProjectModels.RecognitionSettings;
import com.pixelreveal.project.model.ProjectModels.RevealBias;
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

    /** Bump when importance heuristics or cache payload shape change. */
    public static final String ANALYSIS_VERSION = "p0c-5";

    static final int WAVES = 8;
    static final int CANDIDATE_COUNT = 5;
    /** Soft band size inside a wave before a seeded shuffle (keeps mystery pacing, avoids big color slabs). */
    static final int SPECKLE_BAND = 6;
    /** Cap consecutive same-color cells when a different color is still available nearby. */
    static final int MAX_SAME_COLOR_RUN = 5;
    /** Look-ahead window when scattering so we avoid painting neighbor clumps into rectangles. */
    static final int SCATTER_LOOKAHEAD = 28;

    private final RecognitionAnalysisCache cache;

    public PaintingOrderService(RecognitionAnalysisCache cache) {
        this.cache = cache;
    }

    /** Offline / unit-test constructor (no disk cache). */
    public PaintingOrderService() {
        this.cache = null;
    }

    public List<PaletteColor> orderedColors(Challenge challenge) {
        if (challenge == null || challenge.palette == null || challenge.palette.colors == null) {
            return List.of();
        }
        List<PaletteColor> colors = new ArrayList<>(challenge.palette.colors);
        colors.sort(Comparator.comparingInt((PaletteColor c) -> c.priority).thenComparingInt(c -> c.number));
        if (challenge.customColorOrder != null && !challenge.customColorOrder.isEmpty()) {
            Map<Integer, Integer> order = new HashMap<>();
            for (int i = 0; i < challenge.customColorOrder.size(); i++) {
                order.put(challenge.customColorOrder.get(i), i);
            }
            colors.sort(Comparator.comparingInt(c -> order.getOrDefault(c.number, 999)));
        } else {
            switch (challenge.animation.sequence) {
                case LARGEST_FIRST -> colors.sort(Comparator.comparingInt((PaletteColor c) -> -c.cellCount));
                case SMALLEST_FIRST -> colors.sort(Comparator.comparingInt(c -> c.cellCount));
                case ENGAGEMENT_REVEAL -> colors.sort(Comparator.comparingInt((PaletteColor c) -> c.priority)
                        .thenComparingInt(c -> -c.cellCount));
                default -> {}
            }
        }
        return colors;
    }

    /** Difficulty-aware engagement order: spatial waves instead of one color at a time. */
    public boolean usesWaves(Challenge challenge) {
        return challenge != null && challenge.revealBias != null && challenge.animation != null
                && challenge.animation.sequence == PaintSequence.ENGAGEMENT_REVEAL
                && (challenge.customColorOrder == null || challenge.customColorOrder.isEmpty());
    }

    public List<PixelCell> orderCells(Challenge challenge) {
        if (challenge == null || challenge.grid == null || challenge.grid.cells == null) {
            return List.of();
        }
        if (usesWaves(challenge)) {
            return waveOrder(challenge);
        }
        List<PaletteColor> colors = orderedColors(challenge);
        Map<String, List<PixelCell>> byColor = challenge.grid.cells.stream()
                .filter(c -> c.paintable)
                .collect(Collectors.groupingBy(c -> c.colorId));
        long seed = challenge.animation != null ? challenge.animation.randomSeed : 42L;
        Random random = new Random(seed);
        List<PixelCell> result = new ArrayList<>();

        PaintSequence seq = challenge.animation != null ? challenge.animation.sequence : PaintSequence.COLOR_BY_COLOR;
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
            if (challenge.animation != null && challenge.animation.randomWithinColorGroup) {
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

    /**
     * Orders cells by recognition importance with difficulty-specific pacing. Generates a few deterministic
     * candidate sequences, simulates paint progress, and picks the one that best matches recognition targets
     * without dumping the silhouette early.
     */
    List<PixelCell> waveOrder(Challenge challenge) {
        float[] importance = importanceMap(challenge);
        long baseSeed = challenge.animation != null ? challenge.animation.randomSeed : 42L;
        List<PixelCell> best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int cand = 0; cand < CANDIDATE_COUNT; cand++) {
            List<PixelCell> order = buildWaveCandidate(challenge, importance, baseSeed + cand * 9973L, cand);
            double score = evaluateCandidate(order, importance, challenge);
            if (score < bestScore) {
                bestScore = score;
                best = order;
            }
        }
        return best == null ? List.of() : best;
    }

    /** 0..100 recognition importance per grid index (row * width + col). */
    float[] importanceMap(Challenge challenge) {
        int n = challenge.grid.width * challenge.grid.height;
        if (cache != null) {
            return cache.getOrCompute(challenge, () -> computeImportance(challenge));
        }
        return computeImportance(challenge);
    }

    float[] computeImportance(Challenge challenge) {
        int w = challenge.grid.width;
        int h = challenge.grid.height;
        Map<Integer, Double> feature = featureScores(challenge);
        Map<Integer, Double> bg = backgroundLikelihood(challenge);
        float[] out = new float[w * h];
        for (PixelCell c : challenge.grid.cells) {
            if (!c.paintable || c.row < 0 || c.row >= h || c.col < 0 || c.col >= w) continue;
            int idx = c.row * w + c.col;
            double f = feature.getOrDefault(idx, 0.0);
            double b = bg.getOrDefault(idx, 0.5);
            // Heuristic 0..100: background low, distinctive edges/subject high.
            double score = (1.0 - b) * 35.0 + f * 45.0 + (1.0 - b) * f * 20.0;
            out[idx] = (float) clamp(score, 0, 100);
        }
        applySemanticRegions(challenge, out);
        return out;
    }

    private void applySemanticRegions(Challenge challenge, float[] importance) {
        RecognitionSettings rec = challenge.recognition;
        if (rec == null || rec.regions == null || rec.regions.isEmpty()) return;
        int w = challenge.grid.width;
        int h = challenge.grid.height;
        for (RecognitionRegion region : rec.regions) {
            if (region == null || region.x == null || region.y == null || region.w == null || region.h == null) continue;
            int x0 = (int) Math.floor(clamp(region.x, 0, 1) * w);
            int y0 = (int) Math.floor(clamp(region.y, 0, 1) * h);
            int x1 = (int) Math.ceil(clamp(region.x + region.w, 0, 1) * w);
            int y1 = (int) Math.ceil(clamp(region.y + region.h, 0, 1) * h);
            float target = (float) clamp(region.importance, 0, 100);
            double cx = (x0 + x1 - 1) / 2.0;
            double cy = (y0 + y1 - 1) / 2.0;
            double rx = Math.max(1.0, (x1 - x0) / 2.0);
            double ry = Math.max(1.0, (y1 - y0) / 2.0);
            for (int r = y0; r < y1; r++) {
                for (int c = x0; c < x1; c++) {
                    int idx = r * w + c;
                    if (idx < 0 || idx >= importance.length) continue;
                    if (importance[idx] <= 0 && !isPaintable(challenge, r, c)) continue;
                    // Elliptical falloff: peak at region center, soft edges — avoids a hard blank rectangle.
                    double nx = (c - cx) / rx;
                    double ny = (r - cy) / ry;
                    double radial = Math.sqrt(nx * nx + ny * ny);
                    if (radial > 1.05) continue;
                    double falloff = Math.max(0, 1.0 - radial * radial);
                    float localTarget = (float) (target * (0.50 + 0.50 * falloff));
                    float blend = (float) ((target >= 70 ? 0.52f : 0.32f) * falloff);
                    importance[idx] = importance[idx] * (1 - blend) + localTarget * blend;
                }
            }
        }
    }

    private static boolean isPaintable(Challenge challenge, int row, int col) {
        for (PixelCell c : challenge.grid.cells) {
            if (c.row == row && c.col == col) return c.paintable;
        }
        return false;
    }

    private List<PixelCell> buildWaveCandidate(Challenge challenge, float[] importance, long seed, int variant) {
        int w = challenge.grid.width;
        int h = challenge.grid.height;
        List<PixelCell> cells = challenge.grid.cells.stream().filter(c -> c.paintable).toList();
        if (cells.isEmpty()) return List.of();
        Map<Integer, Double> bgLikely = backgroundLikelihood(challenge);
        double[] center = importanceCenter(cells, importance, w, h);
        double maxDist = Math.hypot(Math.max(center[0], w - 1 - center[0]), Math.max(center[1], h - 1 - center[1]));
        double[][] noise = valueNoise(w, h, seed);
        // Peak-only hold: absolute thresholds on large annotated boxes created a blank mid-top rectangle.
        float[] holdCuts = identityHoldCutoffs(importance, cells, w);

        // Variant tweaks: delay distinctive clusters / prefer periphery / scramble mid-band.
        double delayHi = 0.85 + 0.08 * variant;
        double bgBoost = 0.90 + 0.05 * (variant % 3);
        // Noise speckles equal-importance cells; keep it below recognition weights so Hard still delays features.
        double noiseW = 0.26 + 0.04 * (variant % 3);

        Map<PixelCell, Double> key = new HashMap<>();
        for (PixelCell c : cells) {
            int idx = c.row * w + c.col;
            double imp = importance[idx] / 100.0;
            double bg = bgLikely.getOrDefault(idx, 0.5);
            double d = maxDist <= 0 ? 0 : Math.hypot(c.col - center[0], c.row - center[1]) / maxDist;
            double n = noise[c.row][c.col];
            double recognition = imp;
            // Higher key ⇒ painted later. Only true peaks get a hard hold; the rest of a "face box" can speck in.
            double identityHold = importance[idx] >= holdCuts[1] ? 1.0
                    : importance[idx] >= holdCuts[0] ? 0.45 : 0.0;
            // Dampen noise on peak identity cells so scatter does not erase difficulty timing.
            double localNoise = noiseW * n * (1.0 - 0.55 * identityHold);
            // High-noise pockets inside mid/high regions paint earlier → fills the blank hole with speckles.
            double earlySpeck = (recognition >= 0.45 && n > 0.68) ? (0.16 + 0.08 * (n - 0.68)) : 0.0;
            double k = switch (challenge.revealBias) {
                case FEATURES_EARLY -> 0.20 * bg * bgBoost + localNoise + 0.10 * d
                        + 0.16 * recognition + 0.12 * identityHold * delayHi
                        - 0.08 * (1.0 - recognition) - earlySpeck * 1.35;
                case BALANCED -> localNoise + 0.10 * (c.row / (double) Math.max(1, h - 1))
                        + 0.18 * bg * bgBoost + 0.26 * recognition * delayHi + 0.08 * d
                        + 0.20 * identityHold - earlySpeck;
                case FEATURES_LATE -> 0.16 * bg * bgBoost + localNoise * 0.65 + 0.38 * recognition * delayHi
                        + 0.04 * (1.0 - d) + 0.34 * identityHold - earlySpeck * 0.65;
            };
            key.put(c, k);
        }
        List<PixelCell> sorted = new ArrayList<>(cells);
        sorted.sort(Comparator.comparingDouble((PixelCell c) -> key.get(c)).thenComparingInt(c -> c.row).thenComparingInt(c -> c.col));

        List<List<PixelCell>> waves = new ArrayList<>();
        int per = (int) Math.ceil(sorted.size() / (double) WAVES);
        for (int i = 0; i < sorted.size(); i += per) {
            waves.add(new ArrayList<>(sorted.subList(i, Math.min(sorted.size(), i + per))));
        }

        Random rnd = new Random(seed ^ 0xC0FFEE);
        // Pull some late high-importance cells into earlier waves so mid-top never stays a blank square.
        sprinkleIdentityEarlier(waves, importance, w, challenge.revealBias, rnd);

        List<PixelCell> out = new ArrayList<>(sorted.size());
        for (List<PixelCell> wave : waves) {
            out.addAll(speckleWave(wave, rnd));
        }
        return out;
    }

    /**
     * Importance cutoffs at roughly the 82nd / 93rd percentile among paintable cells.
     * Returns {@code [softHold, hardHold]} in importance units (0..100).
     */
    static float[] identityHoldCutoffs(float[] importance, List<PixelCell> cells, int w) {
        float[] vals = new float[cells.size()];
        int n = 0;
        for (PixelCell c : cells) {
            vals[n++] = importance[c.row * w + c.col];
        }
        java.util.Arrays.sort(vals);
        if (n == 0) return new float[]{70f, 85f};
        float soft = vals[Math.min(n - 1, (int) Math.floor(n * 0.82))];
        float hard = vals[Math.min(n - 1, (int) Math.floor(n * 0.93))];
        return new float[]{soft, Math.max(soft + 1f, hard)};
    }

    /**
     * Moves a difficulty-scaled fraction of high-importance cells from late waves into earlier ones.
     * Keeps average feature timing late, but prevents a coherent blank rectangle in the subject area.
     */
    static void sprinkleIdentityEarlier(List<List<PixelCell>> waves, float[] importance, int w,
                                        RevealBias bias, Random rnd) {
        if (waves.size() < 3) return;
        double leakFrac = switch (bias == null ? RevealBias.BALANCED : bias) {
            case FEATURES_EARLY -> 0.32;
            case BALANCED -> 0.22;
            case FEATURES_LATE -> 0.12;
        };
        int mid = waves.size() / 2;
        List<int[]> lateHi = new ArrayList<>(); // [waveIndex, cellIndex]
        for (int wi = mid; wi < waves.size(); wi++) {
            List<PixelCell> wave = waves.get(wi);
            for (int ci = 0; ci < wave.size(); ci++) {
                PixelCell c = wave.get(ci);
                if (importance[c.row * w + c.col] >= 55) lateHi.add(new int[]{wi, ci});
            }
        }
        if (lateHi.isEmpty()) return;
        shuffleInts(lateHi, rnd);
        int move = Math.max(1, (int) Math.round(lateHi.size() * leakFrac));
        // Remove from the end of each wave first so indices stay valid while deleting.
        lateHi.subList(0, move).sort((a, b) -> {
            int wc = Integer.compare(b[0], a[0]);
            return wc != 0 ? wc : Integer.compare(b[1], a[1]);
        });
        List<PixelCell> moved = new ArrayList<>(move);
        for (int i = 0; i < move; i++) {
            int[] ref = lateHi.get(i);
            List<PixelCell> wave = waves.get(ref[0]);
            if (ref[1] >= wave.size()) continue;
            moved.add(wave.remove(ref[1]));
        }
        for (PixelCell c : moved) {
            int targetWave = rnd.nextInt(Math.max(1, mid));
            List<PixelCell> dest = waves.get(targetWave);
            int at = dest.isEmpty() ? 0 : rnd.nextInt(dest.size() + 1);
            dest.add(at, c);
        }
    }

    private static void shuffleInts(List<int[]> list, Random rnd) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            int[] tmp = list.get(i);
            list.set(i, list.get(j));
            list.set(j, tmp);
        }
    }

    /**
     * Keeps coarse wave order (mystery) but shuffles small bands and scatters so paint does not fill
     * contiguous rectangles of the same color.
     */
    static List<PixelCell> speckleWave(List<PixelCell> wave, Random rnd) {
        if (wave.isEmpty()) return List.of();
        List<PixelCell> speckled = new ArrayList<>(wave.size());
        int band = Math.max(4, Math.min(SPECKLE_BAND, wave.size() / 4 + 1));
        for (int i = 0; i < wave.size(); i += band) {
            List<PixelCell> slice = new ArrayList<>(wave.subList(i, Math.min(wave.size(), i + band)));
            shuffle(slice, rnd);
            speckled.addAll(slice);
        }
        return scatterAwayFromNeighbors(speckled, rnd);
    }

    /**
     * Reorders with a short look-ahead so consecutive paints are less often 4-neighbors (the “big square”
     * look). Prefers earlier cells to preserve wave/mystery pacing; only hops when the front of the pool
     * would keep filling a clump.
     */
    static List<PixelCell> scatterAwayFromNeighbors(List<PixelCell> cells, Random rnd) {
        if (cells.size() <= 2) return cells;
        List<PixelCell> pool = new ArrayList<>(cells);
        List<PixelCell> out = new ArrayList<>(cells.size());
        while (!pool.isEmpty()) {
            int limit = Math.min(pool.size(), SCATTER_LOOKAHEAD);
            int pick = 0;
            int bestScore = Integer.MAX_VALUE;
            for (int i = 0; i < limit; i++) {
                PixelCell c = pool.get(i);
                int adj = 0;
                int look = Math.min(out.size(), 6);
                for (int j = out.size() - look; j < out.size(); j++) {
                    if (isOrthoNeighbor(c, out.get(j))) adj++;
                }
                // Prefer non-adjacent; small i bias keeps coarse wave/mystery order (no color-pulling).
                int score = adj * 14 + i;
                if (rnd.nextDouble() < 0.10) score -= rnd.nextInt(5); // occasional extra hop
                if (score < bestScore) {
                    bestScore = score;
                    pick = i;
                }
            }
            out.add(pool.remove(pick));
        }
        return out;
    }

    static boolean isOrthoNeighbor(PixelCell a, PixelCell b) {
        return Math.abs(a.row - b.row) + Math.abs(a.col - b.col) == 1;
    }

    /**
     * Lower is better. Targets (heuristic, not lab-measured): Easy ~32–48% paint, Medium ~43–60%, Hard ~57–74%
     * before high-importance exposure crosses the recognition threshold.
     */
    double evaluateCandidate(List<PixelCell> order, float[] importance, Challenge challenge) {
        if (order.isEmpty()) return 1e9;
        int w = challenge.grid.width;
        double[] target = recognitionWindow(challenge.revealBias);
        double score = 0;
        boolean[] painted = new boolean[importance.length];
        int n = order.size();
        double highMass = 0;
        double paintedHigh = 0;
        for (float v : importance) if (v >= 70) highMass += v;
        if (highMass <= 0) highMass = 1;

        double firstRiskAt = 1.0;
        for (int i = 0; i < n; i++) {
            PixelCell c = order.get(i);
            int idx = c.row * w + c.col;
            painted[idx] = true;
            if (importance[idx] >= 70) paintedHigh += importance[idx];
            double progress = (i + 1) / (double) n;
            if ((i + 1) % Math.max(1, n / 10) == 0 || i == n - 1) {
                double highFrac = paintedHigh / highMass;
                double silhouette = silhouetteExposure(painted, importance, w, challenge.grid.height);
                double risk = 0.55 * highFrac + 0.45 * silhouette;
                if (risk >= 0.42 && firstRiskAt >= 1.0) firstRiskAt = progress;
                // Early risk is expensive; late-only risk is also mildly penalized (boring open).
                if (progress < target[0]) {
                    // Heavy penalty for early identity/silhouette exposure (especially Easy face dumps).
                    score += risk * risk * 22.0 * (1.0 + (target[0] - progress) * 3.5);
                    if (highFrac > 0.35 && progress < target[0] * 0.85) score += 8.0;
                } else if (progress <= target[1]) {
                    score += Math.abs(risk - 0.50) * 2.5;
                } else {
                    score += Math.max(0, 0.55 - risk) * 2.0;
                }
            }
        }
        // Prefer recognition window mid-point.
        double mid = (target[0] + target[1]) / 2.0;
        score += Math.abs(firstRiskAt - mid) * 6.0;
        // Mild continuity term only — heavy jumpiness penalty was rewarding big color slabs.
        score += jumpiness(order) * 0.2;
        score += neighborClumpPenalty(order) * 3.0;
        score += sameColorClumpPenalty(order) * 1.4;
        return score;
    }

    /** Penalize painting many orthogonal neighbors in a short window (fills awkward rectangles). */
    static double neighborClumpPenalty(List<PixelCell> order) {
        if (order.size() < 2) return 0;
        int hits = 0;
        for (int i = 1; i < order.size(); i++) {
            if (isOrthoNeighbor(order.get(i), order.get(i - 1))) hits++;
            if (i >= 2 && isOrthoNeighbor(order.get(i), order.get(i - 2))) hits++;
        }
        return hits / (double) Math.max(1, order.size());
    }

    /** Penalize long consecutive same-color runs when alternatives exist in the sequence. */
    static double sameColorClumpPenalty(List<PixelCell> order) {
        if (order.size() < 2) return 0;
        double penalty = 0;
        int run = 1;
        for (int i = 1; i < order.size(); i++) {
            String a = order.get(i - 1).colorId;
            String b = order.get(i).colorId;
            if (a != null && a.equals(b)) {
                run++;
                if (run > MAX_SAME_COLOR_RUN) penalty += (run - MAX_SAME_COLOR_RUN) * 0.12;
            } else {
                run = 1;
            }
        }
        return penalty / Math.max(1, order.size() / 40.0);
    }

    /** Paint-progress window where the animal should become reasonably recognizable. */
    static double[] recognitionWindow(RevealBias bias) {
        if (bias == null) return new double[]{0.40, 0.55};
        return switch (bias) {
            case FEATURES_EARLY -> new double[]{0.32, 0.48}; // Easy ~8–12s of 25s
            case BALANCED -> new double[]{0.43, 0.60};       // Medium ~13–18s of 30s
            case FEATURES_LATE -> new double[]{0.57, 0.74};  // Hard ~20–26s of 35s
        };
    }

    /** Fraction of high-importance cells that form a connected painted silhouette. */
    private static double silhouetteExposure(boolean[] painted, float[] importance, int w, int h) {
        int subject = 0;
        int paintedSubject = 0;
        boolean[] seen = new boolean[painted.length];
        int largest = 0;
        for (int i = 0; i < painted.length; i++) {
            if (importance[i] < 55) continue;
            subject++;
            if (!painted[i]) continue;
            paintedSubject++;
            if (seen[i]) continue;
            int size = 0;
            int[] stack = new int[painted.length];
            int top = 0;
            stack[top++] = i;
            seen[i] = true;
            while (top > 0) {
                int cur = stack[--top];
                size++;
                int r = cur / w, c = cur % w;
                for (int dr = -1; dr <= 1; dr++) for (int dc = -1; dc <= 1; dc++) {
                    if (Math.abs(dr) + Math.abs(dc) != 1) continue;
                    int rr = r + dr, cc = c + dc;
                    if (rr < 0 || rr >= h || cc < 0 || cc >= w) continue;
                    int ni = rr * w + cc;
                    if (seen[ni] || !painted[ni] || importance[ni] < 55) continue;
                    seen[ni] = true;
                    stack[top++] = ni;
                }
            }
            largest = Math.max(largest, size);
        }
        if (subject == 0) return 0;
        double coverage = paintedSubject / (double) subject;
        double connectivity = largest / (double) Math.max(1, paintedSubject);
        return coverage * (0.4 + 0.6 * connectivity);
    }

    private static double jumpiness(List<PixelCell> order) {
        if (order.size() < 2) return 0;
        double sum = 0;
        int samples = Math.min(order.size() - 1, 400);
        int step = Math.max(1, (order.size() - 1) / samples);
        int n = 0;
        for (int i = 0; i + step < order.size(); i += step) {
            PixelCell a = order.get(i);
            PixelCell b = order.get(i + step);
            sum += Math.hypot(a.col - b.col, a.row - b.row);
            n++;
        }
        return n == 0 ? 0 : sum / n / 40.0;
    }

    private static double[] importanceCenter(List<PixelCell> cells, float[] importance, int w, int h) {
        double cx = (w - 1) / 2.0, cy = (h - 1) / 2.0, half = Math.hypot(cx, cy);
        double sx = 0, sy = 0, sw = 0;
        for (PixelCell c : cells) {
            float imp = importance[c.row * w + c.col];
            if (imp < 60) continue;
            double central = 1 - Math.hypot(c.col - cx, c.row - cy) / half;
            double weight = (imp / 100.0) * central * central;
            sx += c.col * weight;
            sy += c.row * weight;
            sw += weight;
        }
        return sw <= 0 ? new double[]{cx, cy} : new double[]{sx / sw, sy / sw};
    }

    /**
     * 0..1 recognition importance per cell: edge density, color rarity, darkness and local contrast.
     * Same hue can score high on an outline and low on flat scenery — color alone is not enough.
     */
    Map<Integer, Double> featureScores(Challenge challenge) {
        int w = challenge.grid.width;
        int h = challenge.grid.height;
        String[] color = new String[w * h];
        double[] dark = new double[w * h];
        double[] lum = new double[w * h];
        for (PixelCell c : challenge.grid.cells) {
            if (c.row < 0 || c.row >= h || c.col < 0 || c.col >= w) continue;
            color[c.row * w + c.col] = c.paintable ? c.colorId : null;
            double L = luminance(c.finalColor);
            lum[c.row * w + c.col] = c.paintable ? L : 0;
            dark[c.row * w + c.col] = c.paintable ? 1 - L : 0;
        }
        Map<String, Integer> counts = new HashMap<>();
        for (String id : color) if (id != null) counts.merge(id, 1, Integer::sum);
        int maxCount = counts.values().stream().mapToInt(Integer::intValue).max().orElse(1);

        double[] edge = new double[w * h];
        double[] contrast = new double[w * h];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                String self = color[r * w + c];
                if (self == null) continue;
                int diff = 0, n = 0;
                double contrastSum = 0;
                for (int dr = -1; dr <= 1; dr++) for (int dc = -1; dc <= 1; dc++) {
                    if (dr == 0 && dc == 0) continue;
                    int rr = r + dr, cc = c + dc;
                    if (rr < 0 || rr >= h || cc < 0 || cc >= w) continue;
                    n++;
                    if (!self.equals(color[rr * w + cc])) diff++;
                    if (color[rr * w + cc] != null) {
                        contrastSum += Math.abs(lum[r * w + c] - lum[rr * w + cc]);
                    }
                }
                edge[r * w + c] = n == 0 ? 0 : diff / (double) n;
                contrast[r * w + c] = n == 0 ? 0 : contrastSum / n;
            }
        }
        double[] smooth = boxBlur(edge, w, h, 2);
        double[] smoothContrast = boxBlur(contrast, w, h, 1);
        double[] raw = new double[w * h];
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (int i = 0; i < raw.length; i++) {
            if (color[i] == null) continue;
            double rarity = 1 - Math.sqrt(counts.get(color[i]) / (double) maxCount);
            raw[i] = 0.40 * smooth[i] + 0.25 * smoothContrast[i] + 0.20 * rarity + 0.15 * dark[i];
            lo = Math.min(lo, raw[i]);
            hi = Math.max(hi, raw[i]);
        }
        Map<Integer, Double> out = new HashMap<>();
        for (int i = 0; i < raw.length; i++) {
            if (color[i] == null) continue;
            out.put(i, hi > lo ? (raw[i] - lo) / (hi - lo) : 0);
        }
        return out;
    }

    /**
     * 0..1 likelihood a cell is background/scenery: large connected components and cells near the frame edge
     * score higher. Does not assume sky is blue or that the subject is centered.
     */
    Map<Integer, Double> backgroundLikelihood(Challenge challenge) {
        int w = challenge.grid.width;
        int h = challenge.grid.height;
        String[] color = new String[w * h];
        boolean[] paint = new boolean[w * h];
        for (PixelCell c : challenge.grid.cells) {
            if (c.row < 0 || c.row >= h || c.col < 0 || c.col >= w) continue;
            int i = c.row * w + c.col;
            paint[i] = c.paintable;
            color[i] = c.paintable ? c.colorId : null;
        }
        int[] component = new int[w * h];
        java.util.Arrays.fill(component, -1);
        Map<Integer, Integer> sizes = new HashMap<>();
        int nextId = 0;
        int[] stack = new int[w * h];
        for (int i = 0; i < paint.length; i++) {
            if (!paint[i] || component[i] >= 0) continue;
            int id = nextId++;
            int top = 0;
            stack[top++] = i;
            component[i] = id;
            int size = 0;
            while (top > 0) {
                int cur = stack[--top];
                size++;
                int r = cur / w, c = cur % w;
                for (int dr = -1; dr <= 1; dr++) for (int dc = -1; dc <= 1; dc++) {
                    if (Math.abs(dr) + Math.abs(dc) != 1) continue;
                    int rr = r + dr, cc = c + dc;
                    if (rr < 0 || rr >= h || cc < 0 || cc >= w) continue;
                    int ni = rr * w + cc;
                    if (!paint[ni] || component[ni] >= 0) continue;
                    if (color[ni] == null || !color[ni].equals(color[cur])) continue;
                    component[ni] = id;
                    stack[top++] = ni;
                }
            }
            sizes.put(id, size);
        }
        int maxSize = sizes.values().stream().mapToInt(Integer::intValue).max().orElse(1);
        double cx = (w - 1) / 2.0, cy = (h - 1) / 2.0;
        double half = Math.hypot(cx, cy);
        Map<Integer, Double> out = new HashMap<>();
        for (int i = 0; i < paint.length; i++) {
            if (!paint[i]) continue;
            int r = i / w, c = i % w;
            double edgeDist = Math.min(Math.min(r, h - 1 - r), Math.min(c, w - 1 - c))
                    / (double) Math.max(1, Math.min(w, h) / 2);
            double periphery = 1.0 - Math.hypot(c - cx, r - cy) / half;
            double large = sizes.getOrDefault(component[i], 1) / (double) maxSize;
            double bg = 0.45 * large + 0.30 * (1.0 - clamp01(edgeDist * 1.4)) + 0.25 * (1.0 - periphery * periphery);
            out.put(i, clamp01(bg));
        }
        return out;
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Seeded bilinear value noise in 0..1 with blobs roughly 10 cells across. */
    static double[][] valueNoise(int w, int h, long seed) {
        int gx = Math.max(2, w / 10 + 2), gy = Math.max(2, h / 10 + 2);
        Random rnd = new Random(seed * 31 + 7);
        double[][] grid = new double[gy][gx];
        for (double[] row : grid) for (int i = 0; i < gx; i++) row[i] = rnd.nextDouble();
        double[][] out = new double[h][w];
        for (int r = 0; r < h; r++) {
            double fy = r / (double) Math.max(1, h - 1) * (gy - 1);
            int y0 = Math.min(gy - 2, (int) fy);
            double ty = smoothstep(fy - y0);
            for (int c = 0; c < w; c++) {
                double fx = c / (double) Math.max(1, w - 1) * (gx - 1);
                int x0 = Math.min(gx - 2, (int) fx);
                double tx = smoothstep(fx - x0);
                double top = grid[y0][x0] * (1 - tx) + grid[y0][x0 + 1] * tx;
                double bottom = grid[y0 + 1][x0] * (1 - tx) + grid[y0 + 1][x0 + 1] * tx;
                out[r][c] = top * (1 - ty) + bottom * ty;
            }
        }
        return out;
    }

    private static double smoothstep(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double[] boxBlur(double[] src, int w, int h, int radius) {
        double[] out = new double[src.length];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                double sum = 0;
                int n = 0;
                for (int rr = Math.max(0, r - radius); rr <= Math.min(h - 1, r + radius); rr++) {
                    for (int cc = Math.max(0, c - radius); cc <= Math.min(w - 1, c + radius); cc++) {
                        sum += src[rr * w + cc];
                        n++;
                    }
                }
                out[r * w + c] = sum / n;
            }
        }
        return out;
    }

    private static double luminance(String hex) {
        if (hex == null || hex.length() < 7) return 1;
        try {
            int rgb = Integer.parseInt(hex.substring(1, 7), 16);
            return (0.2126 * (rgb >> 16 & 0xFF) + 0.7152 * (rgb >> 8 & 0xFF) + 0.0722 * (rgb & 0xFF)) / 255.0;
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static void shuffle(List<PixelCell> cells, Random random) {
        for (int i = cells.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            PixelCell tmp = cells.get(i);
            cells.set(i, cells.get(j));
            cells.set(j, tmp);
        }
    }
}
