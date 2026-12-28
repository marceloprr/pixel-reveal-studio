package com.pixelreveal.theme;

import com.pixelreveal.rendering.VideoSceneTheme;

import java.awt.Graphics2D;
import java.awt.Rectangle;

/**
 * Pluggable seasonal look + default audio hints. Implementations must stay deterministic for a given
 * {@code timeMs} and avoid allocating heavy per-frame structures when possible.
 */
public interface SeasonalTheme {
    SeasonalThemeId id();

    SceneThemePalette palette();

    /** Full-frame sky / scenery behind chrome and artwork. */
    void paintBackground(Graphics2D g, VideoSceneTheme.Layout layout, long timeMs);

    /**
     * Light overlays that must never cover the artwork board (snow outside the board, fairy lights
     * along the header edge, tiny sparkles in margins).
     */
    void paintAmbientOverlays(Graphics2D g, VideoSceneTheme.Layout layout, Rectangle artworkBounds, long timeMs);

    /** Extra board-frame flourishes (candy cane corners, holly) drawn on the frame ring only. */
    void decorateBoardFrame(Graphics2D g, int x, int y, int w, int h, int pad, long timeMs);

    /** Optional countdown accent drawn behind the digit glyph (caller still draws the digit). */
    void decorateCountdown(Graphics2D g, VideoSceneTheme.Layout layout, int digit, double beatP, long timeMs);

    /** Procedural soundtrack asset id when the manifest enables music but omits {@code filePath}. */
    String proceduralSoundtrackAssetId();

    /** Preferred painting SFX pack name when the manifest does not set one (may be null). */
    String preferredPaintingSfxPack();

    /** Relative resource paths for optional Christmas (or future) one-shot SFX; missing → warning + procedural. */
    ThemeAudioHints audioHints();
}
