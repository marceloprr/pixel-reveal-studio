package com.pixelreveal.theme;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Registry of built-in seasonal themes. Future seasons register here without touching FrameRenderer loops.
 */
public final class SeasonalThemes {
    /** Matches {@link com.pixelreveal.audio.AudioMixService#PROCEDURAL_KIDS_BGM}. */
    public static final String PROCEDURAL_KIDS_BGM = "procedural-kids";
    /** Built-in cheerful Christmas instrumental bed (no copyrighted recordings). */
    public static final String PROCEDURAL_CHRISTMAS_BGM = "procedural-christmas";

    private static final Map<SeasonalThemeId, SeasonalTheme> BY_ID = new LinkedHashMap<>();

    static {
        register(DefaultSceneTheme.INSTANCE);
        register(ChristmasSceneTheme.INSTANCE);
        register(WinterSceneTheme.INSTANCE);
        register(SummerSceneTheme.INSTANCE);
    }

    private SeasonalThemes() {}

    public static void register(SeasonalTheme theme) {
        BY_ID.put(theme.id(), theme);
    }

    public static SeasonalTheme of(SeasonalThemeId id) {
        if (id == null) return DefaultSceneTheme.INSTANCE;
        return BY_ID.getOrDefault(id, DefaultSceneTheme.INSTANCE);
    }

    public static SeasonalTheme resolve(String raw) {
        return of(parseOrDefault(raw));
    }

    public static SeasonalThemeId parseOrDefault(String raw) {
        SeasonalThemeId parsed = SeasonalThemeId.parse(raw);
        return parsed == null ? SeasonalThemeId.DEFAULT : parsed;
    }

    /**
     * @return empty when {@code raw} is blank/null (DEFAULT implied, no warning);
     *         unrecognized non-blank values also map to DEFAULT but callers should warn.
     */
    public static Optional<String> unrecognizedThemeWarning(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        if (SeasonalThemeId.parse(raw) != null) return Optional.empty();
        return Optional.of("theme \"" + raw.trim() + "\" is not recognized; using DEFAULT"
                + " (supported: default, christmas, winter, summer)");
    }

    public static boolean isChristmas(String raw) {
        return parseOrDefault(raw) == SeasonalThemeId.CHRISTMAS;
    }

    public static String normalizeWire(String raw) {
        return parseOrDefault(raw).wireName();
    }

    public static Map<String, String> supported() {
        Map<String, String> out = new LinkedHashMap<>();
        for (SeasonalThemeId id : SeasonalThemeId.values()) {
            out.put(id.wireName(), id.name().toLowerCase(Locale.ROOT));
        }
        return out;
    }
}
