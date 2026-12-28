package com.pixelreveal.theme;

import com.pixelreveal.rendering.VideoSceneTheme;

import java.awt.Graphics2D;
import java.awt.Rectangle;

/**
 * Summer challenge copy on the classic kids layout. Visuals and audio stay on the default
 * playground so a summer batch does not pick up Christmas soundtrack or SFX replacement.
 */
public final class SummerSceneTheme implements SeasonalTheme {
    public static final SummerSceneTheme INSTANCE = new SummerSceneTheme();

    private SummerSceneTheme() {}

    @Override
    public SeasonalThemeId id() {
        return SeasonalThemeId.SUMMER;
    }

    @Override
    public SceneThemePalette palette() {
        return DefaultSceneTheme.INSTANCE.palette();
    }

    @Override
    public void paintBackground(Graphics2D g, VideoSceneTheme.Layout layout, long timeMs) {
        DefaultSceneTheme.INSTANCE.paintBackground(g, layout, timeMs);
    }

    @Override
    public void paintAmbientOverlays(Graphics2D g, VideoSceneTheme.Layout layout, Rectangle artworkBounds, long timeMs) {
        DefaultSceneTheme.INSTANCE.paintAmbientOverlays(g, layout, artworkBounds, timeMs);
    }

    @Override
    public void decorateBoardFrame(Graphics2D g, int x, int y, int w, int h, int pad, long timeMs) {
        DefaultSceneTheme.INSTANCE.decorateBoardFrame(g, x, y, w, h, pad, timeMs);
    }

    @Override
    public void decorateCountdown(Graphics2D g, VideoSceneTheme.Layout layout, int digit, double beatP, long timeMs) {
        DefaultSceneTheme.INSTANCE.decorateCountdown(g, layout, digit, beatP, timeMs);
    }

    @Override
    public String proceduralSoundtrackAssetId() {
        return DefaultSceneTheme.INSTANCE.proceduralSoundtrackAssetId();
    }

    @Override
    public String preferredPaintingSfxPack() {
        return DefaultSceneTheme.INSTANCE.preferredPaintingSfxPack();
    }

    @Override
    public ThemeAudioHints audioHints() {
        return ThemeAudioHints.NONE;
    }
}
