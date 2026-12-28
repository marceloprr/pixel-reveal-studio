package com.pixelreveal.theme;

import com.pixelreveal.rendering.VideoSceneTheme;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.util.Random;

/**
 * Classic kids sky / leaf playground look (unchanged appearance for existing projects).
 */
public final class DefaultSceneTheme implements SeasonalTheme {
    public static final DefaultSceneTheme INSTANCE = new DefaultSceneTheme();

    private static final SceneThemePalette PALETTE = new SceneThemePalette(
            VideoSceneTheme.SKY_TOP,
            VideoSceneTheme.SKY_MID,
            VideoSceneTheme.SKY_BOTTOM,
            VideoSceneTheme.ORANGE,
            VideoSceneTheme.PINK,
            VideoSceneTheme.GOLD,
            VideoSceneTheme.BOARD_FRAME,
            VideoSceneTheme.BOARD_INNER,
            VideoSceneTheme.BOARD_BG,
            VideoSceneTheme.BOARD_SHADOW,
            VideoSceneTheme.PROGRESS_A,
            VideoSceneTheme.PROGRESS_B,
            VideoSceneTheme.CLUE_CARD_TOP,
            VideoSceneTheme.CLUE_CARD_BOTTOM,
            VideoSceneTheme.CLUE_CARD_BORDER,
            VideoSceneTheme.CLUE_LABEL_PILL,
            new Color(0xFF, 0x9F, 0x43),
            new Color(0xFF, 0x6B, 0x9D),
            new Color(255, 255, 255, 200),
            new Color(255, 255, 255, 70),
            new Color[]{
                    VideoSceneTheme.PINK, VideoSceneTheme.GOLD, VideoSceneTheme.ORANGE,
                    VideoSceneTheme.PURPLE, VideoSceneTheme.LEAF_LIME, new Color(0x28, 0xC7, 0xFA)
            }
    );

    private DefaultSceneTheme() {}

    @Override
    public SeasonalThemeId id() {
        return SeasonalThemeId.DEFAULT;
    }

    @Override
    public SceneThemePalette palette() {
        return PALETTE;
    }

    @Override
    public void paintBackground(Graphics2D g, VideoSceneTheme.Layout layout, long timeMs) {
        int w = layout.width();
        int h = layout.height();
        g.setPaint(new GradientPaint(0, 0, PALETTE.skyTop(), 0, h * 0.55f, PALETTE.skyMid()));
        g.fillRect(0, 0, w, h);
        g.setPaint(new GradientPaint(0, h * 0.55f, PALETTE.skyMid(), 0, h, PALETTE.skyBottom()));
        g.fillRect(0, (int) (h * 0.55f), w, h);

        double drift = (timeMs % 40_000) / 40_000.0;
        drawCloud(g, (int) (w * (0.08 + drift * 0.04)), layout.s(120), layout.s(90), layout.s(42));
        drawCloud(g, (int) (w * (0.55 - drift * 0.03)), layout.s(210), layout.s(110), layout.s(48));
        drawCloud(g, (int) (w * (0.78 + drift * 0.02)), layout.s(340), layout.s(80), layout.s(36));

        Random stars = new Random(42);
        for (int i = 0; i < 18; i++) {
            int x = stars.nextInt(w);
            int y = stars.nextInt(Math.max(1, h / 3));
            float pulse = 0.75f + 0.25f * (float) Math.sin((timeMs / 400.0) + i);
            drawStar(g, x, y, layout.s(10 + stars.nextInt(10)) * pulse, VideoSceneTheme.STAR);
        }
        for (int i = 0; i < 12; i++) {
            int x = (int) (stars.nextDouble() * w);
            int y = (int) (h * 0.15 + stars.nextDouble() * h * 0.55);
            g.setColor(VideoSceneTheme.SPARKLE);
            int s = layout.s(3 + stars.nextInt(4));
            g.fillOval(x, y, s, s);
        }

        drawLeafCluster(g, -layout.s(20), h / 2, layout.s(140), true, timeMs);
        drawLeafCluster(g, w - layout.s(120), h / 2 + layout.s(40), layout.s(140), false, timeMs);
        drawLeafCluster(g, layout.s(10), h - layout.s(220), layout.s(120), true, timeMs);
        drawLeafCluster(g, w - layout.s(130), h - layout.s(260), layout.s(130), false, timeMs);
    }

    @Override
    public void paintAmbientOverlays(Graphics2D g, VideoSceneTheme.Layout layout, Rectangle artworkBounds, long timeMs) {
        // Classic theme: all scenery is in the background layer.
    }

    @Override
    public void decorateBoardFrame(Graphics2D g, int x, int y, int w, int h, int pad, long timeMs) {
        // Classic frame is painted by FrameRenderer using palette tokens.
    }

    @Override
    public void decorateCountdown(Graphics2D g, VideoSceneTheme.Layout layout, int digit, double beatP, long timeMs) {
        // Classic countdown uses soft white glow only.
    }

    @Override
    public String proceduralSoundtrackAssetId() {
        return SeasonalThemes.PROCEDURAL_KIDS_BGM;
    }

    @Override
    public String preferredPaintingSfxPack() {
        return null;
    }

    @Override
    public ThemeAudioHints audioHints() {
        return ThemeAudioHints.NONE;
    }

    private static void drawCloud(Graphics2D g, int x, int y, int w, int h) {
        g.setColor(VideoSceneTheme.CLOUD);
        g.fillOval(x, y + h / 4, w / 2, h / 2);
        g.fillOval(x + w / 4, y, (int) (w * 0.55), (int) (h * 0.7));
        g.fillOval(x + w / 2, y + h / 5, w / 2, h / 2);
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

    private static void drawLeafCluster(Graphics2D g, int x, int y, int size, boolean left, long timeMs) {
        double sway = Math.sin(timeMs / 900.0 + (left ? 0 : 1.7)) * 6;
        AffineTransform old = g.getTransform();
        g.translate(x + size / 2.0, y);
        g.rotate(Math.toRadians(sway));
        for (int i = 0; i < 6; i++) {
            double angle = Math.toRadians((left ? -70 : 70) + i * (left ? 18 : -18));
            AffineTransform leafTx = g.getTransform();
            g.rotate(angle);
            Path2D leaf = new Path2D.Double();
            leaf.moveTo(0, 0);
            leaf.curveTo(size * 0.28, -size * 0.2, size * 0.22, -size * 0.7, 0, -size * 0.95);
            leaf.curveTo(-size * 0.22, -size * 0.7, -size * 0.28, -size * 0.2, 0, 0);
            leaf.closePath();
            g.setColor(i % 2 == 0 ? VideoSceneTheme.LEAF_GREEN : VideoSceneTheme.LEAF_LIME);
            g.fill(leaf);
            g.setColor(VideoSceneTheme.LEAF_DARK);
            g.setStroke(new BasicStroke(Math.max(2f, size * 0.025f)));
            g.draw(leaf);
            g.setTransform(leafTx);
        }
        g.setColor(VideoSceneTheme.LEAF_DARK);
        g.fillOval(-size / 12, -size / 12, size / 6, size / 6);
        g.setTransform(old);
    }
}
