package com.pixelreveal.rendering;

import java.awt.*;

/**
 * Shared visual tokens for the kids coloring-game video composition (1080×1920 reference).
 */
public final class VideoSceneTheme {
    private VideoSceneTheme() {}

    public static final Color SKY_TOP = new Color(0x4D, 0xD4, 0xFF);
    public static final Color SKY_MID = new Color(0x28, 0xC7, 0xFA);
    public static final Color SKY_BOTTOM = new Color(0x7E, 0xE0, 0xFF);
    public static final Color LEAF_GREEN = new Color(0x4C, 0xAF, 0x50);
    public static final Color LEAF_DARK = new Color(0x2E, 0x7D, 0x32);
    public static final Color LEAF_LIME = new Color(0x82, 0xC9, 0x1E);
    public static final Color CLOUD = new Color(255, 255, 255, 230);
    public static final Color STAR = new Color(0xFF, 0xD4, 0x3B);
    public static final Color SPARKLE = new Color(255, 255, 255, 220);
    public static final Color BOARD_BG = new Color(0xFF, 0xFF, 0xFF);
    public static final Color BOARD_FRAME = new Color(0xFF, 0xFF, 0xFF);
    public static final Color BOARD_INNER = new Color(0x25, 0x63, 0xEB);
    public static final Color BOARD_SHADOW = new Color(24, 49, 83, 70);
    public static final Color OUTLINE = new Color(0x18, 0x31, 0x53);
    public static final Color GOLD = new Color(0xFF, 0xD4, 0x3B);
    public static final Color GOLD_GLOW = new Color(255, 212, 59, 140);
    public static final Color PROGRESS_TRACK = new Color(0xF3, 0xE8, 0xFF);
    public static final Color PROGRESS_BORDER = new Color(255, 255, 255);
    public static final Color PROGRESS_A = new Color(0x84, 0x5E, 0xF7);
    public static final Color PROGRESS_B = new Color(0x22, 0xD3, 0xEE);
    public static final Color BUBBLE = new Color(255, 255, 255, 242);
    public static final Color BUBBLE_BORDER = new Color(0x25, 0x63, 0xEB);
    /** Legacy over-board clue fill (kept for classic layouts). Prefer {@link #CLUE_CARD}. */
    public static final Color CLUE_BUBBLE = new Color(0xE1, 0x1D, 0x48, 242);
    public static final Color CLUE_BUBBLE_BORDER = new Color(0x9F, 0x12, 0x39);
    /** Cheerful game-show clue card (sky → soft gold). */
    public static final Color CLUE_CARD_TOP = new Color(0xFF, 0xFB, 0xEB);
    public static final Color CLUE_CARD_BOTTOM = new Color(0xFE, 0xF3, 0xC7);
    public static final Color CLUE_CARD_BORDER = new Color(0xF5, 0x9E, 0x0B);
    public static final Color CLUE_LABEL_PILL = new Color(0xF5, 0x9E, 0x0B);
    public static final Color CLUE_TEXT = new Color(0x18, 0x31, 0x53);
    public static final Color BANNER_WOOD = new Color(0xC2, 0x7A, 0x3A);
    public static final Color BANNER_WOOD_DARK = new Color(0x8B, 0x5A, 0x2B);
    public static final Color PINK = new Color(0xFF, 0x69, 0xB4);
    public static final Color ORANGE = new Color(0xFF, 0x92, 0x2B);
    public static final Color PURPLE = new Color(0x84, 0x5E, 0xF7);

    /** Vertical section weights inside the social safe area (classic non-studio path). */
    public static final double HEADER_PCT = 0.11;
    public static final double PALETTE_PCT = 0.11;
    public static final double CLUE_PCT = 0.08;
    public static final double BOARD_PCT = 0.52;
    public static final double PROGRESS_PCT = 0.07;
    public static final double MESSAGE_PCT = 0.11;

    /** Tighter safe margins reclaim vertical space for the artwork (P0-C). */
    public static final double SAFE_TOP_PCT = 0.018;
    /** Extra bottom margin so the subscribe banner shadow/pill is not clipped. */
    public static final double SAFE_BOTTOM_PCT = 0.024;
    public static final double SAFE_SIDE_PCT = 0.024;
    public static final double BOARD_WIDTH_PCT = 0.93;

    public static Layout layout(int width, int height, boolean showPalette, boolean showProgress) {
        int safeTop = (int) Math.round(height * SAFE_TOP_PCT);
        int safeBottom = (int) Math.round(height * SAFE_BOTTOM_PCT);
        int safeSide = (int) Math.round(width * SAFE_SIDE_PCT);
        int contentTop = safeTop;
        int contentBottom = height - safeBottom;
        int contentH = Math.max(1, contentBottom - contentTop);

        double headerW = HEADER_PCT;
        double paletteW = showPalette ? PALETTE_PCT : 0;
        double clueW = CLUE_PCT;
        double progressW = showProgress ? PROGRESS_PCT : 0;
        double messageW = MESSAGE_PCT;
        double boardW = 1.0 - headerW - paletteW - clueW - progressW - messageW;
        if (boardW < 0.40) {
            boardW = 0.48;
            double rest = 1.0 - boardW;
            double other = headerW + paletteW + clueW + progressW + messageW;
            if (other > 0) {
                headerW *= rest / other;
                paletteW *= rest / other;
                clueW *= rest / other;
                progressW *= rest / other;
                messageW *= rest / other;
            }
        }

        int headerH = (int) Math.round(contentH * headerW);
        int paletteH = (int) Math.round(contentH * paletteW);
        int clueH = (int) Math.round(contentH * clueW);
        int progressH = (int) Math.round(contentH * progressW);
        int messageH = (int) Math.round(contentH * messageW);
        int boardH = contentH - headerH - paletteH - clueH - progressH - messageH;

        int y = contentTop;
        Rectangle header = new Rectangle(safeSide, y, width - safeSide * 2, headerH);
        y += headerH;
        Rectangle palette = new Rectangle(safeSide, y, width - safeSide * 2, Math.max(0, paletteH));
        y += paletteH;
        Rectangle clue = new Rectangle(safeSide, y, width - safeSide * 2, Math.max(0, clueH));
        y += clueH;
        Rectangle board = new Rectangle(safeSide, y, width - safeSide * 2, Math.max(1, boardH));
        y += boardH;
        Rectangle progress = new Rectangle(safeSide, y, width - safeSide * 2, Math.max(0, progressH));
        y += progressH;
        Rectangle message = new Rectangle(safeSide, y, width - safeSide * 2, Math.max(1, messageH));

        return new Layout(width, height, safeSide, safeTop, safeBottom, header, palette, clue, board, progress, message);
    }

    /**
     * Studio layout for difficulty-preset challenges: no color palette — that strip is the dedicated clue area
     * (card + text). Heights are 1080×1920 reference pixels scaled by frame height. Compact chrome maximizes
     * the painting while keeping a stable clue band so artwork never moves when clues appear/disappear.
     */
    public static Layout studioLayout(int width, int height) {
        int safeTop = (int) Math.round(height * SAFE_TOP_PCT);
        int safeBottom = (int) Math.round(height * SAFE_BOTTOM_PCT);
        int safeSide = (int) Math.round(width * SAFE_SIDE_PCT);
        double k = height / 1920.0;
        int headerH = (int) Math.round(76 * k);
        // Palette slot unused (height 0); clues use the former palette band.
        int paletteH = 0;
        int clueH = (int) Math.round(80 * k);
        // Slightly taller progress + message; board shrinks a little so the bar reads and the
        // subscribe CTA is not cropped at the bottom edge.
        int progressH = (int) Math.round(56 * k);
        // Taller strip so mid-paint LIKE CTA (copy + button) fits without crushing text onto the border.
        int messageH = (int) Math.round(156 * k);
        int contentH = height - safeTop - safeBottom;
        int boardH = Math.max(1, contentH - headerH - paletteH - clueH - progressH - messageH);
        int innerW = width - safeSide * 2;
        int y = safeTop;
        Rectangle header = new Rectangle(safeSide, y, innerW, headerH);
        y += headerH;
        Rectangle palette = new Rectangle(safeSide, y, innerW, paletteH);
        y += paletteH;
        Rectangle clue = new Rectangle(safeSide, y, innerW, clueH);
        y += clueH;
        Rectangle board = new Rectangle(safeSide, y, innerW, boardH);
        y += boardH;
        Rectangle progress = new Rectangle(safeSide, y, innerW, progressH);
        y += progressH;
        Rectangle message = new Rectangle(safeSide, y, innerW, messageH);
        return new Layout(width, height, safeSide, safeTop, safeBottom, header, palette, clue, board, progress, message);
    }

    /**
     * Board area of the final reveal: everything between the header and the bottom message strip
     * (clue + board + progress), so the artwork can enlarge once chrome slides away.
     */
    public static Rectangle revealBoard(Layout l) {
        int top = l.clue().height > 0 ? l.clue().y : l.palette().y;
        return new Rectangle(l.board().x, top, l.board().width, l.message().y - top);
    }

    public record Layout(
            int width,
            int height,
            int safeSide,
            int safeTop,
            int safeBottom,
            Rectangle header,
            Rectangle palette,
            Rectangle clue,
            Rectangle board,
            Rectangle progress,
            Rectangle message
    ) {
        public int s(double refPx) {
            // Scale from 1080 reference width.
            return Math.max(1, (int) Math.round(refPx * (width / 1080.0)));
        }

        /** True when a dedicated clue strip is large enough for the game-show card. */
        public boolean hasClueArea() {
            return clue != null && clue.height >= s(56);
        }
    }
}
