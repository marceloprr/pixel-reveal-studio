package com.pixelreveal.theme;

/**
 * Optional local asset paths (relative to the trusted resource root) preferred by a seasonal theme.
 * Null fields mean “keep the non-seasonal / manifest value”.
 */
public record ThemeAudioHints(
        String soundtrackFile,
        String quizClueSfx,
        String colorCompletionSfx,
        String countdownSfx,
        String celebrationSfx,
        String finalRevealSfx,
        String confettiSfx
) {
    public static final ThemeAudioHints NONE = new ThemeAudioHints(null, null, null, null, null, null, null);
}
