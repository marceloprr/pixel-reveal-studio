package com.pixelreveal.narration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits a narration master ({@code pixel-reveal-<locale>.mp3}) into the clips listed in
 * {@link NarrationCatalog#MASTER_SEGMENTS} using FFmpeg {@code silencedetect}, and writes
 * 48 kHz mono PCM16 WAVs plus an extraction report. The master file is only read.
 *
 * <p>Detection starts at the requested threshold/min-silence and steps through nearby parameters
 * until exactly the expected number of speech segments is found; if none matches, extraction fails
 * instead of assigning clips to the wrong names.
 *
 * <pre>
 * java -cp backend/target/classes com.pixelreveal.narration.NarrationExtractor \
 *   --library res/audio/narration --locales en-US,pt-BR \
 *   [--ffmpeg ffmpeg] [--ffprobe ffprobe] [--noise-db -40] [--min-silence 0.8] \
 *   [--whisper-model path/to/ggml-base.bin]
 * </pre>
 */
public final class NarrationExtractor {
    static final double LEAD_PAD_SEC = 0.12;
    static final double TAIL_PAD_SEC = 0.25;
    static final double MIN_SPEECH_SEC = 0.25;
    static final double BLIP_SEC = 0.08;
    static final int OUTPUT_RATE = 48_000;

    private static final Pattern SILENCE_START = Pattern.compile("silence_start:\\s*(-?[0-9.]+)");
    private static final Pattern SILENCE_END = Pattern.compile("silence_end:\\s*(-?[0-9.]+)");

    private final String ffmpeg;
    private final String ffprobe;
    private final Path whisperModel;

    public NarrationExtractor(String ffmpeg, String ffprobe, Path whisperModel) {
        this.ffmpeg = requireBinary(ffmpeg);
        this.ffprobe = requireBinary(ffprobe);
        this.whisperModel = whisperModel;
    }

    public record Interval(double start, double end) {
        public double duration() { return end - start; }
    }

    public record Attempt(double noiseDb, double minSilenceSec, int segments) {}

    public record Clip(int index, String file, double start, double end, double speechStart, double speechEnd,
                       String transcript) {
        public double duration() { return end - start; }
    }

    public record Report(String locale, String master, String masterSha256, double masterDurationSec,
                         double noiseDb, double minSilenceSec, List<Attempt> attempts, List<Clip> clips) {}

    /** Parses {@code silencedetect} log output into silence intervals (open-ended silence runs to {@code duration}). */
    static List<Interval> parseSilences(String log, double duration) {
        List<Interval> out = new ArrayList<>();
        Double open = null;
        for (String line : log.split("\\R")) {
            Matcher s = SILENCE_START.matcher(line);
            if (s.find()) {
                open = Math.max(0, Double.parseDouble(s.group(1)));
                continue;
            }
            Matcher e = SILENCE_END.matcher(line);
            if (e.find() && open != null) {
                out.add(new Interval(open, Math.min(duration, Double.parseDouble(e.group(1)))));
                open = null;
            }
        }
        if (open != null && open < duration) out.add(new Interval(open, duration));
        return out;
    }

    /** Speech = complement of silences, ignoring sub-{@link #BLIP_SEC} blips. */
    static List<Interval> speechSegments(List<Interval> silences, double duration) {
        List<Interval> speech = new ArrayList<>();
        double cursor = 0;
        for (Interval s : silences) {
            if (s.start() - cursor > BLIP_SEC) speech.add(new Interval(cursor, s.start()));
            cursor = Math.max(cursor, s.end());
        }
        if (duration - cursor > BLIP_SEC) speech.add(new Interval(cursor, duration));
        return speech;
    }

    /**
     * Cut windows with padding so soft onsets/decays below the threshold are kept, never reaching past
     * the midpoint of the neighbouring pause (so no clip contains a neighbour's words).
     */
    static List<Interval> cutWindows(List<Interval> speech, double duration) {
        List<Interval> cuts = new ArrayList<>();
        for (int i = 0; i < speech.size(); i++) {
            Interval s = speech.get(i);
            double lowBound = i == 0 ? 0 : (speech.get(i - 1).end() + s.start()) / 2;
            double highBound = i == speech.size() - 1 ? duration : (s.end() + speech.get(i + 1).start()) / 2;
            cuts.add(new Interval(Math.max(lowBound, s.start() - LEAD_PAD_SEC),
                    Math.min(highBound, s.end() + TAIL_PAD_SEC)));
        }
        return cuts;
    }

    static List<double[]> candidateParameters(double noiseDb, double minSilence) {
        List<double[]> list = new ArrayList<>();
        double[] durations = {minSilence, minSilence - 0.1, minSilence - 0.2, minSilence - 0.3, minSilence - 0.4,
                minSilence + 0.2, minSilence + 0.4};
        for (double noise : new double[]{noiseDb, noiseDb + 5, noiseDb - 5}) {
            for (double d : durations) {
                if (d >= 0.3) list.add(new double[]{noise, Math.round(d * 100) / 100.0});
            }
        }
        return list;
    }

    public Report extract(String locale, Path master, Path outDir, String whisperLanguage)
            throws IOException, InterruptedException {
        return extract(locale, master, outDir, whisperLanguage, -40, 0.8, NarrationCatalog.MASTER_SEGMENTS);
    }

    public Report extract(String locale, Path master, Path outDir, String whisperLanguage,
                          double noiseDb, double minSilence, List<String> segmentFiles)
            throws IOException, InterruptedException {
        if (!NarrationCatalog.isValidLocale(locale)) throw new IllegalArgumentException("Bad locale " + locale);
        if (!Files.isRegularFile(master)) throw new IOException("Master not found: " + master);
        String shaBefore = sha256(master);
        double duration = probeDuration(master);

        List<Attempt> attempts = new ArrayList<>();
        List<Interval> chosen = null;
        double usedNoise = 0;
        double usedMin = 0;
        for (double[] p : candidateParameters(noiseDb, minSilence)) {
            String log = run(List.of(ffmpeg, "-hide_banner", "-nostats", "-i", master.toAbsolutePath().toString(),
                    "-af", String.format(Locale.ROOT, "silencedetect=noise=%.1fdB:d=%.2f", p[0], p[1]),
                    "-f", "null", "-"), null, 300);
            List<Interval> speech = speechSegments(parseSilences(log, duration), duration);
            attempts.add(new Attempt(p[0], p[1], speech.size()));
            boolean plausible = speech.stream().allMatch(s -> s.duration() >= MIN_SPEECH_SEC);
            if (speech.size() == segmentFiles.size() && plausible) {
                chosen = speech;
                usedNoise = p[0];
                usedMin = p[1];
                break;
            }
        }
        if (chosen == null) {
            throw new IOException("Could not find exactly " + segmentFiles.size() + " narration segments in " + master
                    + "; attempts=" + attempts + ". Inspect the master and pass --noise-db/--min-silence explicitly.");
        }

        List<Interval> cuts = cutWindows(chosen, duration);
        List<Clip> clips = writeClips(master, outDir, cuts, chosen, segmentFiles, whisperLanguage);
        return finish(locale, master, outDir, shaBefore, duration, usedNoise, usedMin, attempts, clips);
    }

    /**
     * Cut clips at hand-corrected boundaries ({@code startSec}/{@code endSec} of each phrase-map entry) instead of
     * detecting silences. Every phrase must carry both boundaries.
     */
    public Report extractManual(String locale, Path master, Path outDir, List<NarrationPhraseMap.Phrase> phrases,
                                String whisperLanguage) throws IOException, InterruptedException {
        if (!NarrationCatalog.isValidLocale(locale)) throw new IllegalArgumentException("Bad locale " + locale);
        if (!Files.isRegularFile(master)) throw new IOException("Master not found: " + master);
        String shaBefore = sha256(master);
        double duration = probeDuration(master);
        List<Interval> cuts = new ArrayList<>();
        List<String> files = new ArrayList<>();
        for (NarrationPhraseMap.Phrase p : phrases) {
            if (p.startSec() == null || p.endSec() == null || p.endSec() <= p.startSec() || p.endSec() > duration + 0.05) {
                throw new IOException("Phrase " + p.file() + " needs valid startSec/endSec inside the master");
            }
            cuts.add(new Interval(p.startSec(), Math.min(duration, p.endSec())));
            files.add(p.file());
        }
        List<Clip> clips = new ArrayList<>();
        List<Clip> written = writeClips(master, outDir, cuts, cuts, files, whisperLanguage);
        for (int i = 0; i < written.size(); i++) {
            Clip c = written.get(i);
            clips.add(c.transcript() != null ? c : new Clip(c.index(), c.file(), c.start(), c.end(),
                    c.speechStart(), c.speechEnd(), phrases.get(i).text()));
        }
        return finish(locale, master, outDir, shaBefore, duration, 0, 0, List.of(), clips);
    }

    private List<Clip> writeClips(Path master, Path outDir, List<Interval> cuts, List<Interval> speech,
                                  List<String> segmentFiles, String whisperLanguage) throws IOException, InterruptedException {
        List<Clip> clips = new ArrayList<>();
        for (int i = 0; i < cuts.size(); i++) {
            Interval cut = cuts.get(i);
            Path out = outDir.resolve(segmentFiles.get(i)).normalize();
            if (!out.startsWith(outDir.normalize())) throw new IOException("Clip escapes output dir: " + out);
            Files.createDirectories(out.getParent());
            double len = cut.duration();
            run(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                    "-i", master.toAbsolutePath().toString(),
                    // Trim inside the graph so the fades run on clip time, not master time.
                    "-af", String.format(Locale.ROOT, "atrim=start=%.3f:duration=%.3f,asetpts=PTS-STARTPTS,"
                                    + "afade=t=in:st=0:d=0.01,afade=t=out:st=%.3f:d=0.03",
                            cut.start(), len, Math.max(0, len - 0.03)),
                    "-ac", "1", "-ar", String.valueOf(OUTPUT_RATE), "-c:a", "pcm_s16le",
                    out.toAbsolutePath().toString()), null, 120);
            String transcript = whisperLanguage == null ? null : transcribe(out, whisperLanguage);
            clips.add(new Clip(i + 1, segmentFiles.get(i), cut.start(), cut.end(),
                    speech.get(i).start(), speech.get(i).end(), transcript));
        }
        return clips;
    }

    private Report finish(String locale, Path master, Path outDir, String shaBefore, double duration, double noise,
                          double minSilence, List<Attempt> attempts, List<Clip> clips) throws IOException {
        String shaAfter = sha256(master);
        if (!shaBefore.equals(shaAfter)) throw new IOException("Master file changed during extraction: " + master);
        Report report = new Report(locale, master.getFileName().toString(), shaBefore, duration,
                noise, minSilence, attempts, clips);
        Files.writeString(outDir.resolve(NarrationPhraseMap.REPORT_FILE), toJson(report), StandardCharsets.UTF_8);
        return report;
    }

    private String transcribe(Path wav, String language) throws IOException, InterruptedException {
        if (whisperModel == null) return null;
        Path dir = whisperModel.toAbsolutePath().getParent();
        String dest = "transcript-" + System.nanoTime() + ".txt";
        // Filter arguments use ':' as a separator, so the model and destination are relative to the working dir.
        String filter = "aresample=16000,whisper=model=" + whisperModel.getFileName() + ":language=" + language
                + ":queue=30:destination=" + dest + ":format=text";
        run(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-i", wav.toAbsolutePath().toString(),
                "-af", filter, "-f", "null", "-"), dir, 300);
        Path file = dir.resolve(dest);
        try {
            return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8).strip().replaceAll("\\s+", " ") : "";
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private double probeDuration(Path media) throws IOException, InterruptedException {
        String out = run(List.of(ffprobe, "-v", "error", "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1", media.toAbsolutePath().toString()), null, 60);
        return Double.parseDouble(out.strip().lines().reduce((a, b) -> b).orElseThrow());
    }

    private static String run(List<String> cmd, Path workDir, int timeoutSec) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        if (workDir != null) pb.directory(workDir.toFile());
        Process p = pb.start();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            in.transferTo(buf);
        }
        if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("Timed out: " + cmd.getFirst());
        }
        String out = buf.toString(StandardCharsets.UTF_8);
        if (p.exitValue() != 0) throw new IOException("Command failed (" + p.exitValue() + "): " + out);
        return out;
    }

    private static String requireBinary(String path) {
        if (path == null || path.isBlank() || path.contains("\n") || path.contains(";") || path.contains("|")
                || path.contains("&")) {
            throw new IllegalArgumentException("Invalid FFmpeg binary path");
        }
        return path;
    }

    public static String sha256(Path file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] chunk = new byte[64 * 1024];
                int n;
                while ((n = in.read(chunk)) > 0) md.update(chunk, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String fmt(double seconds) {
        return String.format(Locale.ROOT, "%.3f", seconds);
    }

    static String toJson(Report r) {
        StringBuilder sb = new StringBuilder("{\n");
        sb.append("  \"locale\": ").append(q(r.locale())).append(",\n");
        sb.append("  \"master\": ").append(q(r.master())).append(",\n");
        sb.append("  \"masterSha256\": ").append(q(r.masterSha256())).append(",\n");
        sb.append("  \"masterDurationSec\": ").append(fmt(r.masterDurationSec())).append(",\n");
        sb.append("  \"output\": { \"format\": \"wav\", \"codec\": \"pcm_s16le\", \"sampleRate\": ")
                .append(OUTPUT_RATE).append(", \"channels\": 1 },\n");
        sb.append("  \"detection\": { \"noiseDb\": ").append(r.noiseDb()).append(", \"minSilenceSec\": ")
                .append(r.minSilenceSec()).append(", \"leadPadSec\": ").append(LEAD_PAD_SEC)
                .append(", \"tailPadSec\": ").append(TAIL_PAD_SEC).append(", \"attempts\": [");
        for (int i = 0; i < r.attempts().size(); i++) {
            Attempt a = r.attempts().get(i);
            sb.append(i == 0 ? "" : ", ").append("{ \"noiseDb\": ").append(a.noiseDb())
                    .append(", \"minSilenceSec\": ").append(a.minSilenceSec())
                    .append(", \"segments\": ").append(a.segments()).append(" }");
        }
        sb.append("] },\n  \"clipCount\": ").append(r.clips().size()).append(",\n  \"clips\": [\n");
        for (int i = 0; i < r.clips().size(); i++) {
            Clip c = r.clips().get(i);
            Map<String, String> f = new LinkedHashMap<>();
            f.put("index", String.valueOf(c.index()));
            f.put("file", q(c.file()));
            f.put("startSec", fmt(c.start()));
            f.put("endSec", fmt(c.end()));
            f.put("durationSec", fmt(c.duration()));
            f.put("speechStartSec", fmt(c.speechStart()));
            f.put("speechEndSec", fmt(c.speechEnd()));
            if (c.transcript() != null) f.put("transcript", q(c.transcript()));
            sb.append("    { ");
            int k = 0;
            for (var e : f.entrySet()) {
                sb.append(k++ == 0 ? "" : ", ").append(q(e.getKey())).append(": ").append(e.getValue());
            }
            sb.append(i == r.clips().size() - 1 ? " }\n" : " },\n");
        }
        return sb.append("  ]\n}\n").toString();
    }

    static String toMarkdown(List<Report> reports) {
        StringBuilder sb = new StringBuilder("# Narration extraction report\n\n");
        sb.append("Generated by `com.pixelreveal.narration.NarrationExtractor`. Times are seconds in the master MP3; "
                + "start/end include the lead/tail padding around the detected speech.\n");
        for (Report r : reports) {
            sb.append("\n## ").append(r.locale()).append("\n\n");
            sb.append(String.format(Locale.ROOT, "- Master: `%s` (%.3f s, SHA-256 `%s`, unchanged)%n",
                    r.master(), r.masterDurationSec(), r.masterSha256()));
            sb.append(String.format(Locale.ROOT, "- Detection: silencedetect noise=%.1f dB, d=%.2f s (attempts: %s)%n",
                    r.noiseDb(), r.minSilenceSec(), r.attempts().stream()
                            .map(a -> String.format(Locale.ROOT, "%.0f dB/%.2f s → %d", a.noiseDb(), a.minSilenceSec(), a.segments()))
                            .toList()));
            sb.append("- Clips: ").append(r.clips().size()).append(" × WAV PCM 16-bit, 48 kHz, mono\n\n");
            boolean transcripts = r.clips().stream().anyMatch(c -> c.transcript() != null);
            sb.append("| # | File | Start | End | Duration |").append(transcripts ? " Transcript (whisper check) |" : "").append('\n');
            sb.append("|---|------|------:|----:|---------:|").append(transcripts ? "---|" : "").append('\n');
            for (Clip c : r.clips()) {
                sb.append(String.format(Locale.ROOT, "| %02d | `%s` | %.3f | %.3f | %.3f |", c.index(), c.file(),
                        c.start(), c.end(), c.duration()));
                if (transcripts) sb.append(' ').append(c.transcript() == null ? "" : c.transcript().replace("|", "/")).append(" |");
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("Unexpected argument " + args[i]);
            opts.put(args[i].substring(2), args[i + 1]);
        }
        Path library = Path.of(opts.getOrDefault("library", "res/audio/narration")).toAbsolutePath().normalize();
        String[] locales = opts.getOrDefault("locales", "en-US,pt-BR").split(",");
        double noise = Double.parseDouble(opts.getOrDefault("noise-db", "-40"));
        double minSilence = Double.parseDouble(opts.getOrDefault("min-silence", "0.8"));
        Path model = opts.containsKey("whisper-model") ? Path.of(opts.get("whisper-model")) : null;
        NarrationExtractor extractor = new NarrationExtractor(
                opts.getOrDefault("ffmpeg", "ffmpeg"), opts.getOrDefault("ffprobe", "ffprobe"), model);

        List<Report> reports = new ArrayList<>();
        for (String raw : locales) {
            String locale = raw.trim();
            Path master = library.resolve(opts.getOrDefault("master", "pixel-reveal-{locale}.mp3").replace("{locale}", locale));
            String lang = model == null ? null : locale.substring(0, 2);
            Report r = extractor.extract(locale, master, library.resolve(locale), lang, noise, minSilence,
                    NarrationCatalog.MASTER_SEGMENTS);
            reports.add(r);
            System.out.printf(Locale.ROOT, "%s: %d clips (noise %.1f dB, d=%.2f s)%n",
                    locale, r.clips().size(), r.noiseDb(), r.minSilenceSec());
            for (Clip c : r.clips()) {
                System.out.printf(Locale.ROOT, "  %02d %-28s %7.3f %7.3f %6.3f %s%n", c.index(), c.file(),
                        c.start(), c.end(), c.duration(), c.transcript() == null ? "" : c.transcript());
            }
        }
        Files.writeString(library.resolve("extraction-report.md"), toMarkdown(reports), StandardCharsets.UTF_8);
    }
}
