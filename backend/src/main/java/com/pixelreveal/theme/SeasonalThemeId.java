package com.pixelreveal.theme;

import java.util.Locale;

/**
 * Built-in seasonal video scene themes. Unknown manifest values fall back to {@link #DEFAULT}.
 * New seasons should add an enum constant and a matching {@link SeasonalTheme} implementation —
 * core render/audio loops should not need season-specific branches.
 */
public enum SeasonalThemeId {
    DEFAULT,
    CHRISTMAS,
    WINTER,
    SUMMER;

    public static SeasonalThemeId parse(String raw) {
        if (raw == null || raw.isBlank()) return DEFAULT;
        String n = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (n) {
            case "default", "classic", "standard" -> DEFAULT;
            case "christmas", "xmas", "natal" -> CHRISTMAS;
            case "winter", "inverno" -> WINTER;
            case "summer", "verao", "verão" -> SUMMER;
            default -> null; // caller reports unrecognized → DEFAULT
        };
    }

    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
