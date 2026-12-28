package com.pixelreveal.narration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps a locale's clip library in sync with its recorded narration master.
 *
 * <p>Clips are reused while the master's SHA-256 equals the one in {@code extraction-report.json}. Missing clips are
 * re-cut from the recorded boundaries; a changed master is re-extracted (manual boundaries from
 * {@code phrase-map.json} when they were made for that exact master, otherwise silence detection with the phrase
 * count from the map). The master itself is only read.
 */
@Service
public class NarrationAssetService {
    private static final Logger log = LoggerFactory.getLogger(NarrationAssetService.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    public record Status(String locale, Path master, String masterSha256, boolean clipsCurrent,
                         List<String> missingMasterClips, String phraseOrigin, List<String> problems) {
        public boolean ok() {
            return problems.isEmpty();
        }
    }

    private final AppProperties props;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public NarrationAssetService(AppProperties props) {
        this.props = props;
    }

    /** Validation only (no writes): is the master readable and are the clips cut from this exact master? */
    public Status check(Path master, Path libraryRoot, String locale) {
        List<String> problems = new ArrayList<>();
        if (!NarrationCatalog.isValidLocale(locale)) {
            return new Status(locale, master, null, false, List.of(), null, List.of("Invalid narration locale " + locale));
        }
        if (master == null || !Files.isRegularFile(master) || !Files.isReadable(master)) {
            problems.add("Narration master not found or unreadable: " + master);
            return new Status(locale, master, null, false, List.of(), null, problems);
        }
        String sha;
        try {
            sha = NarrationExtractor.sha256(master);
        } catch (IOException e) {
            problems.add("Cannot read narration master " + master + ": " + e.getMessage());
            return new Status(locale, master, null, false, List.of(), null, problems);
        }
        Path dir = libraryRoot.resolve(locale);
        var map = NarrationPhraseMap.load(dir);
        if (map.isEmpty()) problems.add("No phrase map for " + locale + " in " + dir
                + " (need " + NarrationPhraseMap.PHRASE_MAP_FILE + " or " + NarrationPhraseMap.REPORT_FILE + ")");
        String reportSha = reportSha(dir);
        List<String> missing = new ArrayList<>();
        map.ifPresent(m -> {
            for (var p : m.masterPhrases()) if (!Files.isRegularFile(dir.resolve(p.file()))) missing.add(p.file());
        });
        boolean current = sha.equals(reportSha) && missing.isEmpty();
        return new Status(locale, master, sha, current, missing, map.map(NarrationPhraseMap::origin).orElse(null), problems);
    }

    /**
     * Make the clip library match {@code master}: no-op when current, re-cut missing clips, or re-extract when the
     * master changed. Returns the post-state; problems explain anything that could not be fixed.
     */
    public Status prepare(Path master, Path libraryRoot, String locale) {
        Status before = check(master, libraryRoot, locale);
        if (!before.ok() || before.clipsCurrent()) return before;
        synchronized (locks.computeIfAbsent(libraryRoot.resolve(locale).toString(), k -> new Object())) {
            Status again = check(master, libraryRoot, locale);
            if (!again.ok() || again.clipsCurrent()) return again;
            Path dir = libraryRoot.resolve(locale);
            NarrationPhraseMap map = NarrationPhraseMap.load(dir).orElseThrow();
            List<NarrationPhraseMap.Phrase> phrases = map.masterPhrases();
            try {
                NarrationExtractor ex = new NarrationExtractor(props.ffmpeg().path(), props.ffmpeg().ffprobePath(), null);
                boolean sameMaster = again.masterSha256().equals(reportSha(dir));
                boolean manualFits = again.masterSha256().equals(map.masterSha256())
                        && phrases.stream().allMatch(p -> p.startSec() != null && p.endSec() != null);
                if (manualFits) {
                    log.info("Narration {}: cutting {} clips at phrase-map boundaries", locale, phrases.size());
                    ex.extractManual(locale, master, dir, phrases, null);
                } else if (sameMaster) {
                    log.info("Narration {}: re-cutting missing clips {}", locale, again.missingMasterClips());
                    ex.extractManual(locale, master, dir, reportBoundaries(dir, phrases), null);
                } else {
                    log.warn("Narration {}: master changed ({}), re-detecting {} phrases", locale, master.getFileName(), phrases.size());
                    ex.extract(locale, master, dir, null, -40, 0.8, phrases.stream().map(NarrationPhraseMap.Phrase::file).toList());
                }
            } catch (IOException | RuntimeException e) {
                List<String> problems = new ArrayList<>(again.problems());
                problems.add("Narration extraction failed for " + locale + ": " + e.getMessage()
                        + " — fix the boundaries in " + NarrationPhraseMap.PHRASE_MAP_FILE);
                return new Status(locale, master, again.masterSha256(), false, again.missingMasterClips(), again.phraseOrigin(), problems);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return again;
            }
            return check(master, libraryRoot, locale);
        }
    }

    private static String reportSha(Path localeDir) {
        Path report = localeDir.resolve(NarrationPhraseMap.REPORT_FILE);
        if (!Files.isRegularFile(report)) return null;
        try {
            return JSON.readTree(report.toFile()).path("masterSha256").asText(null);
        } catch (IOException e) {
            return null;
        }
    }

    /** Phrase list with each boundary taken from the previous extraction of the same master. */
    private static List<NarrationPhraseMap.Phrase> reportBoundaries(Path localeDir, List<NarrationPhraseMap.Phrase> phrases)
            throws IOException {
        JsonNode clips = JSON.readTree(localeDir.resolve(NarrationPhraseMap.REPORT_FILE).toFile()).path("clips");
        List<NarrationPhraseMap.Phrase> out = new ArrayList<>();
        for (var p : phrases) {
            JsonNode hit = null;
            for (JsonNode c : clips) if (p.file().equals(c.path("file").asText())) hit = c;
            if (hit == null) throw new IOException("No recorded boundaries for " + p.file());
            out.add(new NarrationPhraseMap.Phrase(p.file(), p.text(), hit.path("startSec").asDouble(), hit.path("endSec").asDouble(), p.source()));
        }
        return out;
    }
}
