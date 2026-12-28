package com.pixelreveal.theme;

import com.pixelreveal.rendering.VideoSceneTheme;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.util.Random;

/**
 * Cheerful Christmas look: red / green / gold / white accents, soft snow, fairy lights, and festive
 * frame flourishes — kept outside the artwork so painting stays the focus.
 */
public final class ChristmasSceneTheme implements SeasonalTheme {
    public static final ChristmasSceneTheme INSTANCE = new ChristmasSceneTheme();

    private static final Color RED = new Color(0xC4, 0x1E, 0x3A);
    private static final Color RED_DEEP = new Color(0x8B, 0x14, 0x28);
    private static final Color GREEN = new Color(0x1B, 0x7A, 0x3D);
    private static final Color GREEN_LIME = new Color(0x3D, 0xA3, 0x5A);
    private static final Color GOLD = new Color(0xF0, 0xC8, 0x3C);
    private static final Color GOLD_SOFT = new Color(0xFF, 0xE0, 0x8A);
    private static final Color CREAM = new Color(0xFF, 0xFB, 0xF2);
    private static final Color NIGHT_TOP = new Color(0x1A, 0x2F, 0x5A);
    private static final Color NIGHT_MID = new Color(0x2E, 0x4A, 0x7A);
    private static final Color NIGHT_BOTTOM = new Color(0x4A, 0x2C, 0x4A);

    private static final SceneThemePalette PALETTE = new SceneThemePalette(
            NIGHT_TOP, NIGHT_MID, NIGHT_BOTTOM,
            RED, GREEN, GOLD,
            CREAM, RED, CREAM,
            new Color(20, 30, 50, 80),
            GREEN_LIME, RED,
            new Color(0xFF, 0xFB, 0xEB), new Color(0xFE, 0xF3, 0xC7),
            GOLD, RED,
            RED, GREEN,
            new Color(0xFF, 0xF7, 0xE0, 230),
            new Color(0xF0, 0xC8, 0x3C, 90),
            new Color[]{RED, GREEN, GOLD, GOLD_SOFT, Color.WHITE, GREEN_LIME, new Color(0xE8, 0xF0, 0xFF)}
    );

    private static final ThemeAudioHints AUDIO = new ThemeAudioHints(
            "audio/music/christmas-cheer.wav",
            "audio/sfx/christmas/quiz-clue.wav",
            "audio/sfx/christmas/color-completion.wav",
            "audio/sfx/christmas/countdown.wav",
            // Same distinct reveal / cheer pair as the animals (kids-favorites) playlist.
            "audio/sfx/celebration.mp3",
            "audio/sfx/final-reveal.mp3",
            // Confetti SFX overlay disabled — visual confetti stays; animals confetti.mp3 unused here.
            null
    );

    /** Deterministic flake seeds (xFrac, speed, size, phase). */
    private static final float[][] FLAKES = buildFlakes(36);

    private ChristmasSceneTheme() {}

    @Override
    public SeasonalThemeId id() {
        return SeasonalThemeId.CHRISTMAS;
    }

    @Override
    public SceneThemePalette palette() {
        return PALETTE;
    }

    @Override
    public void paintBackground(Graphics2D g, VideoSceneTheme.Layout layout, long timeMs) {
        int w = layout.width();
        int h = layout.height();
        g.setPaint(new GradientPaint(0, 0, PALETTE.skyTop(), 0, h * 0.5f, PALETTE.skyMid()));
        g.fillRect(0, 0, w, h);
        g.setPaint(new GradientPaint(0, h * 0.5f, PALETTE.skyMid(), 0, h, PALETTE.skyBottom()));
        g.fillRect(0, (int) (h * 0.5f), w, h);

        // Soft aurora wash — very low alpha so artwork stays primary.
        g.setPaint(new GradientPaint(0, h * 0.15f, new Color(0x1B, 0x7A, 0x3D, 40),
                w, h * 0.35f, new Color(0xC4, 0x1E, 0x3A, 35)));
        g.fillRect(0, 0, w, (int) (h * 0.45f));

        Random stars = new Random(77);
        for (int i = 0; i < 22; i++) {
            int x = stars.nextInt(w);
            int y = stars.nextInt(Math.max(1, h / 3));
            float pulse = 0.7f + 0.3f * (float) Math.sin(timeMs / 480.0 + i * 0.7);
            drawStar(g, x, y, layout.s(8 + stars.nextInt(8)) * pulse, i % 3 == 0 ? GOLD : GOLD_SOFT);
        }

        // Distant soft clouds.
        double drift = (timeMs % 50_000) / 50_000.0;
        g.setColor(new Color(255, 255, 255, 55));
        fillCloud(g, (int) (w * (0.1 + drift * 0.03)), layout.s(160), layout.s(100), layout.s(40));
        fillCloud(g, (int) (w * (0.62 - drift * 0.02)), layout.s(240), layout.s(120), layout.s(44));

        // Side garlands (margins only).
        drawGarland(g, layout.safeSide() / 2, layout.header().y + layout.header().height,
                layout.message().y, true, timeMs, layout);
        drawGarland(g, w - layout.safeSide() / 2, layout.header().y + layout.header().height,
                layout.message().y, false, timeMs, layout);
    }

    @Override
    public void paintAmbientOverlays(Graphics2D g, VideoSceneTheme.Layout layout, Rectangle artworkBounds, long timeMs) {
        int w = layout.width();
        int h = layout.height();

        // Fairy lights under the header — never over the board.
        int lightY = layout.header().y + layout.header().height - layout.s(6);
        int bulbs = 14;
        int left = layout.safeSide() + layout.s(20);
        int right = w - layout.safeSide() - layout.s(20);
        g.setStroke(new BasicStroke(Math.max(2f, layout.s(2)), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(40, 30, 20, 160));
        g.drawLine(left, lightY, right, lightY);
        for (int i = 0; i < bulbs; i++) {
            double t = bulbs == 1 ? 0.5 : i / (double) (bulbs - 1);
            int x = (int) Math.round(left + (right - left) * t);
            int bob = (int) Math.round(Math.sin(timeMs / 320.0 + i) * layout.s(3));
            Color c = switch (i % 4) {
                case 0 -> RED;
                case 1 -> GREEN;
                case 2 -> GOLD;
                default -> new Color(0xE8, 0xF0, 0xFF);
            };
            float glow = 0.55f + 0.45f * (float) Math.sin(timeMs / 260.0 + i * 0.9);
            int r = layout.s(7);
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) (70 * glow)));
            g.fillOval(x - r - 3, lightY + bob - r - 2, (r + 3) * 2, (r + 3) * 2);
            g.setColor(c);
            g.fillOval(x - r, lightY + bob - r, r * 2, r * 2);
            g.setColor(new Color(255, 255, 255, 160));
            g.fillOval(x - r / 2, lightY + bob - r / 2, Math.max(2, r), Math.max(2, r / 2));
        }

        // Soft snow — skip flakes whose center sits deep inside the artwork.
        Composite old = g.getComposite();
        for (int i = 0; i < FLAKES.length; i++) {
            float[] f = FLAKES[i];
            double x = (f[0] * w + Math.sin(timeMs / 900.0 + f[3]) * layout.s(18)) % w;
            if (x < 0) x += w;
            double fall = ((timeMs * f[1] / 1000.0) + f[3] * 40) % (h + 40);
            double y = fall - 20;
            int size = Math.max(2, (int) (layout.s(4) * f[2]));
            if (artworkBounds != null && insideInset(artworkBounds, x, y, layout.s(28))) {
                continue;
            }
            float a = 0.35f + 0.35f * (float) Math.sin(timeMs / 500.0 + f[3]);
            g.setComposite(AlphaComposite.SrcOver.derive(Math.max(0.15f, Math.min(0.75f, a))));
            g.setColor(Color.WHITE);
            g.fill(new Ellipse2D.Double(x, y, size, size));
            if (size >= 5) {
                g.setStroke(new BasicStroke(1.2f));
                g.drawLine((int) x + size / 2, (int) y, (int) x + size / 2, (int) y + size);
                g.drawLine((int) x, (int) y + size / 2, (int) x + size, (int) y + size / 2);
            }
        }
        g.setComposite(old);

        // Tiny magical sparkles in the message / progress margins.
        Random rnd = new Random(191);
        for (int i = 0; i < 10; i++) {
            int x = layout.safeSide() + rnd.nextInt(Math.max(1, w - layout.safeSide() * 2));
            int y = layout.progress().y + rnd.nextInt(Math.max(1, layout.message().height + layout.progress().height));
            float pulse = 0.4f + 0.6f * (float) Math.abs(Math.sin(timeMs / 280.0 + i));
            g.setComposite(AlphaComposite.SrcOver.derive(pulse * 0.55f));
            drawStar(g, x, y, layout.s(5 + i % 4), i % 2 == 0 ? GOLD : Color.WHITE);
        }
        g.setComposite(old);
    }

    @Override
    public void decorateBoardFrame(Graphics2D g, int x, int y, int w, int h, int pad, long timeMs) {
        // Thin gold + red candy stripe on the outer rim (does not shrink the board).
        g.setStroke(new BasicStroke(Math.max(3f, pad * 0.16f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(GOLD.getRed(), GOLD.getGreen(), GOLD.getBlue(), 200));
        g.drawRoundRect(x + 1, y + 1, w - 2, h - 2, pad, pad);

        int berry = Math.max(6, pad / 3);
        drawHollyCorner(g, x + pad / 2, y + pad / 2, berry, timeMs, 0);
        drawHollyCorner(g, x + w - pad / 2, y + pad / 2, berry, timeMs, 1);
        drawHollyCorner(g, x + pad / 2, y + h - pad / 2, berry, timeMs, 2);
        drawHollyCorner(g, x + w - pad / 2, y + h - pad / 2, berry, timeMs, 3);
    }

    @Override
    public void decorateCountdown(Graphics2D g, VideoSceneTheme.Layout layout, int digit, double beatP, long timeMs) {
        Rectangle board = layout.board();
        double cx = board.getCenterX();
        double cy = board.getCenterY();
        float ring = (float) (Math.min(board.width, board.height) * (0.42 + 0.08 * beatP));
        float alpha = (float) Math.max(0, 0.28 * (1.0 - beatP));
        if (alpha < 0.02f) return;
        Color ringColor = digit == 2 ? GREEN : (digit == 1 ? GOLD : RED);
        Composite old = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive(alpha));
        g.setStroke(new BasicStroke(layout.s(10), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(ringColor);
        g.draw(new Ellipse2D.Double(cx - ring, cy - ring, ring * 2, ring * 2));
        // Soft gold stars orbiting the digit.
        for (int i = 0; i < 6; i++) {
            double a = timeMs / 700.0 + i * (Math.PI / 3.0);
            double sx = cx + Math.cos(a) * ring * 0.92;
            double sy = cy + Math.sin(a) * ring * 0.92;
            drawStar(g, sx, sy, layout.s(14), GOLD);
        }
        g.setComposite(old);
    }

    @Override
    public String proceduralSoundtrackAssetId() {
        return SeasonalThemes.PROCEDURAL_CHRISTMAS_BGM;
    }

    @Override
    public String preferredPaintingSfxPack() {
        return "soft-drop";
    }

    @Override
    public ThemeAudioHints audioHints() {
        return AUDIO;
    }

    private static float[][] buildFlakes(int n) {
        float[][] out = new float[n][4];
        Random rnd = new Random(20241225L);
        for (int i = 0; i < n; i++) {
            out[i][0] = rnd.nextFloat();           // x frac
            out[i][1] = 28f + rnd.nextFloat() * 55; // px/s
            out[i][2] = 0.7f + rnd.nextFloat() * 1.4f; // size scale
            out[i][3] = rnd.nextFloat() * 6.28f;   // phase
        }
        return out;
    }

    private static boolean insideInset(Rectangle r, double x, double y, int inset) {
        return x > r.x + inset && x < r.x + r.width - inset
                && y > r.y + inset && y < r.y + r.height - inset;
    }

    private static void fillCloud(Graphics2D g, int x, int y, int w, int h) {
        g.fillOval(x, y + h / 4, w / 2, h / 2);
        g.fillOval(x + w / 4, y, (int) (w * 0.55), (int) (h * 0.7));
        g.fillOval(x + w / 2, y + h / 5, w / 2, h / 2);
    }

    private static void drawGarland(Graphics2D g, int x, int y0, int y1, boolean left, long timeMs,
                                    VideoSceneTheme.Layout layout) {
        int bulbs = 8;
        for (int i = 0; i < bulbs; i++) {
            double t = i / (double) (bulbs - 1);
            int y = (int) Math.round(y0 + (y1 - y0) * t);
            int sway = (int) Math.round(Math.sin(timeMs / 700.0 + i) * layout.s(4));
            int bx = x + (left ? sway : -sway);
            Color c = i % 2 == 0 ? RED : GREEN;
            g.setColor(c);
            int r = layout.s(5);
            g.fillOval(bx - r, y - r, r * 2, r * 2);
            if (i % 3 == 0) {
                drawStar(g, bx, y - layout.s(10), layout.s(7), GOLD);
            }
        }
    }

    private static void drawHollyCorner(Graphics2D g, int cx, int cy, int size, long timeMs, int corner) {
        AffineTransform old = g.getTransform();
        g.translate(cx, cy);
        g.rotate(corner * Math.PI / 2 + Math.sin(timeMs / 900.0 + corner) * 0.05);
        g.setColor(GREEN);
        Path2D leaf = new Path2D.Double();
        leaf.moveTo(0, 0);
        leaf.curveTo(size, -size, size * 1.4, -size * 0.2, size * 0.2, size * 0.9);
        leaf.closePath();
        g.fill(leaf);
        AffineTransform mirror = g.getTransform();
        g.scale(-1, 1);
        g.fill(leaf);
        g.setTransform(mirror);
        g.setColor(RED);
        int b = Math.max(3, size / 2);
        g.fillOval(-b / 2, -b / 2, b, b);
        g.setTransform(old);
    }

    private static void drawStar(Graphics2D g, double cx, double cy, double radius, Color color) {
        Path2D star = new Path2D.Double();
        for (int i = 0; i < 10; i++) {
            double r = (i % 2 == 0) ? radius : radius * 0.42;
            double a = Math.toRadians(-90 + i * 36);
            double x = cx + Math.cos(a) * r;
            double y = cy + Math.sin(a) * r;
            if (i == 0) star.moveTo(x, y);
            else star.lineTo(x, y);
        }
        star.closePath();
        g.setColor(color);
        g.fill(star);
    }
}
