package com.pixelreveal.narration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Verified mapping between narration clip files and the exact phrase spoken in them, for one locale.
 *
 * <p>Read from {@code <library>/<locale>/phrase-map.json} (hand-curated: text, optional manual boundaries) or,
 * when that file is absent, from the {@code transcript} fields of {@code extraction-report.json}. A clip without
 * a phrase entry is never treated as verified.
 */
public record NarrationPhraseMap(String locale, String origin, String master, String masterSha256,
                                 Map<String, Phrase> phrases) {
    public static final String PHRASE_MAP_FILE = "phrase-map.json";
    public static final String REPORT_FILE = "extraction-report.json";

    /** @param startSec/endSec manual cut boundaries in the master (null = detect) */
    public record Phrase(String file, String text, Double startSec, Double endSec, String source) {
        public boolean fromMaster() {
            return source == null || source.isBlank() || "master".equalsIgnoreCase(source);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    public static Optional<NarrationPhraseMap> load(Path localeDir) {
        Path map = localeDir.resolve(PHRASE_MAP_FILE);
        Path report = localeDir.resolve(REPORT_FILE);
        try {
            if (Files.isRegularFile(map)) return Optional.of(parse(JSON.readTree(map.toFile()), PHRASE_MAP_FILE, "phrases", "text"));
            if (Files.isRegularFile(report)) return Optional.of(parse(JSON.readTree(report.toFile()), REPORT_FILE, "clips", "transcript"));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static NarrationPhraseMap parse(JsonNode root, String origin, String listKey, String textKey) {
        Map<String, Phrase> phrases = new LinkedHashMap<>();
        for (JsonNode n : root.path(listKey)) {
            String file = n.path("file").asText(null);
            if (file == null || file.isBlank()) continue;
            String text = n.hasNonNull(textKey) ? n.get(textKey).asText() : null;
            Double start = n.hasNonNull("startSec") ? n.get("startSec").asDouble() : null;
            Double end = n.hasNonNull("endSec") ? n.get("endSec").asDouble() : null;
            phrases.put(file, new Phrase(file, text, start, end, n.path("source").asText(null)));
        }
        return new NarrationPhraseMap(root.path("locale").asText(null), origin, root.path("master").asText(null),
                root.path("masterSha256").asText(null), phrases);
    }

    public Optional<String> textOf(String clip) {
        Phrase p = phrases.get(clip);
        return p == null || p.text() == null || p.text().isBlank() ? Optional.empty() : Optional.of(p.text());
    }

    /** Phrases cut from the master, in master order (the order of the map file). */
    public List<Phrase> masterPhrases() {
        List<Phrase> out = new ArrayList<>();
        for (Phrase p : phrases.values()) if (p.fromMaster()) out.add(p);
        return out;
    }

    /** Case-, accent-spacing- and punctuation-insensitive comparison of on-screen text and the recorded phrase. */
    public static boolean sameWords(String displayed, String spoken) {
        if (displayed == null || spoken == null) return false;
        String a = normalize(displayed);
        return !a.isEmpty() && a.equals(normalize(spoken));
    }

    static String normalize(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replace('’', '\'');
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '\'') sb.append(c);
            else sb.append(' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }
}
