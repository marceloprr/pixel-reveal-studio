package com.pixelreveal.rendering;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.*;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads playful kids-game fonts bundled under {@code /fonts} for export parity with the browser preview.
 */
public final class FontRegistry {
    private static final Logger log = LoggerFactory.getLogger(FontRegistry.class);
    private static final Map<String, Font> BASE = new ConcurrentHashMap<>();
    private static final Font FALLBACK = new Font("SansSerif", Font.BOLD, 24);

    private FontRegistry() {}

    public static Font display(float size) {
        return sized("Fredoka-Bold.ttf", size);
    }

    public static Font displaySemi(float size) {
        return sized("Fredoka-SemiBold.ttf", size);
    }

    public static Font title(float size) {
        return sized("LilitaOne-Regular.ttf", size);
    }

    public static Font body(float size) {
        return sized("Nunito-ExtraBold.ttf", size);
    }

    public static Font bodyBold(float size) {
        return sized("Nunito-Bold.ttf", size);
    }

    public static Font round(float size) {
        return sized("Baloo2-Bold.ttf", size);
    }

    public static Font forText(Font preferred, String text) {
        if (text == null || text.isEmpty()) return preferred;
        if (preferred.canDisplayUpTo(text) == -1) return preferred;
        Font fallback = FALLBACK.deriveFont(preferred.getStyle(), preferred.getSize2D());
        if (fallback.canDisplayUpTo(text) == -1) return fallback;
        return preferred;
    }

    private static Font sized(String resource, float size) {
        Font base = BASE.computeIfAbsent(resource, FontRegistry::load);
        return base.deriveFont(size);
    }

    private static Font load(String resource) {
        String path = "/fonts/" + resource;
        try (InputStream in = FontRegistry.class.getResourceAsStream(path)) {
            if (in == null) {
                log.warn("Missing font resource {}, using SansSerif", path);
                return FALLBACK;
            }
            Font font = Font.createFont(Font.TRUETYPE_FONT, in);
            GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(font);
            return font;
        } catch (Exception e) {
            log.warn("Failed to load font {}: {}", resource, e.toString());
            return FALLBACK;
        }
    }
}
