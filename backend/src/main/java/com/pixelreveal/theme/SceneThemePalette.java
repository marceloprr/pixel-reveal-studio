package com.pixelreveal.theme;

import java.awt.Color;

/**
 * Color tokens for a seasonal scene. Layout geometry stays in {@link com.pixelreveal.rendering.VideoSceneTheme}.
 */
public record SceneThemePalette(
        Color skyTop,
        Color skyMid,
        Color skyBottom,
        Color accentA,
        Color accentB,
        Color accentGold,
        Color boardFrame,
        Color boardInner,
        Color boardBg,
        Color boardShadow,
        Color progressA,
        Color progressB,
        Color clueCardTop,
        Color clueCardBottom,
        Color clueCardBorder,
        Color clueLabelPill,
        Color bannerStart,
        Color bannerEnd,
        Color countdownFill,
        Color countdownGlow,
        Color[] celebrationColors
) {
}
