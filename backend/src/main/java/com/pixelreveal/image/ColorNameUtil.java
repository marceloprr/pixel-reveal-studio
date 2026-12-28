package com.pixelreveal.image;

import java.util.List;

public final class ColorNameUtil {
    private ColorNameUtil() {}

    private record NamedColor(String name, int r, int g, int b) {}

    private static final List<NamedColor> KIDS_COLORS = List.of(
            new NamedColor("Yellow", 250, 204, 21),
            new NamedColor("Light Brown", 217, 169, 130),
            new NamedColor("Brown", 146, 94, 58),
            new NamedColor("Light Green", 134, 239, 172),
            new NamedColor("Green", 34, 197, 94),
            new NamedColor("Pink", 244, 114, 182),
            new NamedColor("Red", 239, 68, 68),
            new NamedColor("Orange", 249, 115, 22),
            new NamedColor("Light Blue", 125, 211, 252),
            new NamedColor("Blue", 59, 130, 246),
            new NamedColor("Beige", 245, 230, 200),
            new NamedColor("Cream", 255, 247, 237),
            new NamedColor("Purple", 168, 85, 247),
            new NamedColor("White", 248, 250, 252),
            new NamedColor("Black", 30, 41, 59),
            new NamedColor("Gray", 148, 163, 184)
    );

    public static String nameForHex(String hex) {
        int[] rgb = parseHex(hex);
        if (rgb == null) return "Color";
        NamedColor best = KIDS_COLORS.get(0);
        double bestDist = Double.MAX_VALUE;
        for (NamedColor nc : KIDS_COLORS) {
            double d = dist(rgb[0], rgb[1], rgb[2], nc.r, nc.g, nc.b);
            if (d < bestDist) {
                bestDist = d;
                best = nc;
            }
        }
        return best.name;
    }

    private static double dist(int r1, int g1, int b1, int r2, int g2, int b2) {
        int dr = r1 - r2;
        int dg = g1 - g2;
        int db = b1 - b2;
        return dr * dr + dg * dg + db * db;
    }

    private static int[] parseHex(String hex) {
        try {
            if (hex == null || hex.isBlank()) return null;
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            if (h.length() >= 6) {
                return new int[]{
                        Integer.parseInt(h.substring(0, 2), 16),
                        Integer.parseInt(h.substring(2, 4), 16),
                        Integer.parseInt(h.substring(4, 6), 16)
                };
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
