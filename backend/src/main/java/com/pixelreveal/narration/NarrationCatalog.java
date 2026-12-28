package com.pixelreveal.narration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Layout of the local narration library ({@code <library>/<locale>/<clip>.wav}).
 * A cue key is the clip file stem: common cues live in {@code common/}, project cues
 * ({@code clue-NN}, {@code answer}, {@code reveal}) in {@code <projectKey>/}.
 *
 * <p>Supports all legacy master cues plus the reusable common phrase library in {@code en-US} and
 * {@code pt-BR}, individual countdown digits ({@code countdown-3}, {@code countdown-2},
 * {@code countdown-1}), and numbered variations ({@code <cue>-01.wav}, {@code <cue>-02.wav}, ...).
 */
public final class NarrationCatalog {
    private NarrationCatalog() {}

    // --- Legacy / master common cues ---
    public static final String QUESTION = "question";
    public static final String START_PAINTING = "start-painting";
    public static final String COLOR_PROGRESS = "color-progress";
    public static final String KEEP_GUESSING = "keep-guessing";
    public static final String CLUE_ANNOUNCEMENT = "clue-announcement";
    public static final String ALMOST_THERE = "almost-there";
    public static final String SUSPENSE = "suspense";
    public static final String COUNTDOWN = "countdown";
    public static final String SURPRISE = "surprise";
    public static final String AMAZING = "amazing";
    public static final String CONGRATULATIONS = "congratulations";
    public static final String OUTRO = "outro";
    public static final String NEXT_CHALLENGE = "next-challenge";
    public static final String LIKE_IF_RIGHT = "like-if-right";
    public static final String SUBSCRIBE = "subscribe";
    /** @deprecated use {@link #SUBSCRIBE} */
    public static final String LIKE_SUBSCRIBE = SUBSCRIBE;
    public static final String DIFFICULTY_EASY = "difficulty-easy";
    public static final String DIFFICULTY_MEDIUM = "difficulty-medium";
    public static final String DIFFICULTY_HARD = "difficulty-hard";

    // --- Reusable common narration library (Requirement 4) ---
    public static final String MYSTERY_QUESTION = "mystery-question";
    public static final String LETS_FIND_OUT = "lets-find-out";
    public static final String FIRST_CLUE = "first-clue";
    public static final String ANOTHER_HINT = "another-hint";
    public static final String FIGURED_IT_OUT = "figured-it-out";
    public static final String FINAL_GUESS = "final-guess";
    public static final String LETS_REVEAL = "lets-reveal";
    public static final String COUNTDOWN_3 = "countdown-3";
    public static final String COUNTDOWN_2 = "countdown-2";
    public static final String COUNTDOWN_1 = "countdown-1";
    public static final String GREAT_JOB = "great-job";
    public static final String FANTASTIC = "fantastic";

    // --- Character-specific cues ---
    public static final String ANSWER = "answer";
    /** Complete localized reveal sentence, e.g. "It's a turtle!" / "É uma tartaruga!". */
    public static final String REVEAL = "reveal";

    /** Congratulatory variation cues selected deterministically when variations exist. */
    public static final List<String> CONGRATULATION_VARIATION_CUES = List.of(
            GREAT_JOB, AMAZING, FANTASTIC, CONGRATULATIONS
    );

    /** Common cues cut from the ElevenLabs master (prefix of {@link #MASTER_SEGMENTS}). */
    public static final List<String> MASTER_COMMON_CUES = List.of(
            QUESTION, START_PAINTING, COLOR_PROGRESS, KEEP_GUESSING, CLUE_ANNOUNCEMENT, ALMOST_THERE,
            SUSPENSE, COUNTDOWN, SURPRISE, AMAZING, CONGRATULATIONS, OUTRO, NEXT_CHALLENGE);

    /** Reusable localized common narration library phrases (Requirement 4). */
    public static final List<String> STANDARD_COMMON_PHRASE_CUES = List.of(
            MYSTERY_QUESTION, LETS_FIND_OUT, FIRST_CLUE, ANOTHER_HINT, FIGURED_IT_OUT,
            FINAL_GUESS, LIKE_IF_RIGHT, LETS_REVEAL,
            COUNTDOWN_3, COUNTDOWN_2, COUNTDOWN_1,
            AMAZING, GREAT_JOB, FANTASTIC, NEXT_CHALLENGE);

    /** All resolvable common cues (master + supplementary + standard common library). */
    public static final List<String> COMMON_CUES = List.of(
            QUESTION, START_PAINTING, COLOR_PROGRESS, KEEP_GUESSING, CLUE_ANNOUNCEMENT, ALMOST_THERE,
            SUSPENSE, COUNTDOWN, SURPRISE, AMAZING, CONGRATULATIONS, OUTRO, NEXT_CHALLENGE,
            LIKE_IF_RIGHT, SUBSCRIBE, DIFFICULTY_EASY, DIFFICULTY_MEDIUM, DIFFICULTY_HARD,
            MYSTERY_QUESTION, LETS_FIND_OUT, FIRST_CLUE, ANOTHER_HINT, FIGURED_IT_OUT,
            FINAL_GUESS, LETS_REVEAL, COUNTDOWN_3, COUNTDOWN_2, COUNTDOWN_1, GREAT_JOB, FANTASTIC);

    /** Segment order inside the ElevenLabs master files ({@code pixel-reveal-<locale>.mp3}). */
    public static final List<String> MASTER_SEGMENTS = List.of(
            "common/question.wav",
            "common/start-painting.wav",
            "common/color-progress.wav",
            "common/keep-guessing.wav",
            "common/clue-announcement.wav",
            "common/almost-there.wav",
            "common/suspense.wav",
            "common/countdown.wav",
            "common/surprise.wav",
            "common/amazing.wav",
            "common/congratulations.wav",
            "common/outro.wav",
            "common/next-challenge.wav",
            "dinosaur/clue-01.wav",
            "dinosaur/clue-02.wav",
            "dinosaur/answer.wav",
            "elephant/clue-01.wav",
            "elephant/clue-02.wav",
            "elephant/answer.wav",
            "turtle/clue-01.wav",
            "turtle/clue-02.wav",
            "turtle/answer.wav",
            "lion/clue-01.wav",
            "lion/clue-02.wav",
            "lion/answer.wav");

    private static final Map<String, Map<String, String>> COMMON_PHRASES = buildCommonPhrases();

    private static Map<String, Map<String, String>> buildCommonPhrases() {
        // Display / phrase-map text stays clean. Expressive TTS tags belong only in spoken narration fields.
        Map<String, String> en = new LinkedHashMap<>();
        en.put(MYSTERY_QUESTION, "Can you guess the mystery animal?");
        en.put(QUESTION, "Can you guess the animal?");
        en.put(LETS_FIND_OUT, "Let's find out!");
        en.put(FIRST_CLUE, "Here's your first clue!");
        en.put(ANOTHER_HINT, "Need another hint?");
        en.put(FIGURED_IT_OUT, "Have you figured it out yet?");
        en.put(FINAL_GUESS, "What's your final guess?");
        en.put(LIKE_IF_RIGHT, "Like this video if you got it right!");
        en.put(LETS_REVEAL, "Let's reveal it!");
        en.put(COUNTDOWN, "3, 2, 1!");
        en.put(COUNTDOWN_3, "Three!");
        en.put(COUNTDOWN_2, "Two!");
        en.put(COUNTDOWN_1, "One!");
        en.put(AMAZING, "Amazing!");
        en.put(GREAT_JOB, "Great job!");
        en.put(CONGRATULATIONS, "Great job!");
        en.put(FANTASTIC, "Fantastic!");
        en.put(NEXT_CHALLENGE, "Ready for another challenge?");

        Map<String, String> pt = new LinkedHashMap<>();
        pt.put(MYSTERY_QUESTION, "Você consegue adivinhar o animal misterioso?");
        pt.put(QUESTION, "Você consegue adivinhar o animal?");
        pt.put(LETS_FIND_OUT, "Vamos descobrir!");
        pt.put(FIRST_CLUE, "Aqui vai a primeira dica!");
        pt.put(ANOTHER_HINT, "Precisa de mais uma dica?");
        pt.put(FIGURED_IT_OUT, "Já descobriu qual é o animal?");
        pt.put(FINAL_GUESS, "Qual é o seu palpite final?");
        pt.put(LIKE_IF_RIGHT, "Deixe seu like se você acertou!");
        pt.put(LETS_REVEAL, "Vamos revelar!");
        pt.put(COUNTDOWN, "3, 2, 1!");
        pt.put(COUNTDOWN_3, "Três!");
        pt.put(COUNTDOWN_2, "Dois!");
        pt.put(COUNTDOWN_1, "Um!");
        pt.put(AMAZING, "Incrível!");
        pt.put(GREAT_JOB, "Parabéns!");
        pt.put(CONGRATULATIONS, "Parabéns!");
        pt.put(FANTASTIC, "Fantástico!");
        pt.put(NEXT_CHALLENGE, "Pronto para outro desafio?");

        return Map.of("en-US", Map.copyOf(en), "pt-BR", Map.copyOf(pt));
    }

    /** Canonical localized text for a common cue (or null when unknown). */
    public static String commonPhrase(String locale, String cue) {
        if (locale == null || cue == null) return null;
        Map<String, String> map = COMMON_PHRASES.get(locale);
        if (map == null) map = COMMON_PHRASES.get("en-US");
        return map.get(baseCue(cue));
    }

    /** All standard common phrases for a locale (en-US or pt-BR). */
    public static Map<String, String> standardCommonPhrases(String locale) {
        Map<String, String> source = COMMON_PHRASES.getOrDefault(locale, COMMON_PHRASES.get("en-US"));
        Map<String, String> out = new LinkedHashMap<>();
        for (String cue : STANDARD_COMMON_PHRASE_CUES) {
            String text = source.get(cue);
            if (text != null) out.put(cue, text);
        }
        return out;
    }

    private static final Set<String> COMMON = Set.copyOf(COMMON_CUES);
    private static final Pattern VARIATION_SUFFIX = Pattern.compile("^(.*)-(\\d{2})$");
    private static final Pattern PROJECT_CUE = Pattern.compile("clue-\\d{2}|answer|reveal");
    private static final Pattern PROJECT_KEY = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2}-[A-Z]{2}");

    public static String clueCue(int oneBasedIndex) {
        return String.format(Locale.ROOT, "clue-%02d", oneBasedIndex);
    }

    /** Variation cue name, e.g. {@code variationCue("amazing", 2)} -> {@code "amazing-02"}. */
    public static String variationCue(String baseCue, int oneBasedVariation) {
        if (oneBasedVariation <= 1) return baseCue;
        return String.format(Locale.ROOT, "%s-%02d", baseCue, oneBasedVariation);
    }

    /** Countdown digit cue for 3, 2, or 1. */
    public static String countdownDigitCue(int digit) {
        return switch (digit) {
            case 3 -> COUNTDOWN_3;
            case 2 -> COUNTDOWN_2;
            case 1 -> COUNTDOWN_1;
            default -> null;
        };
    }

    /** Strip optional {@code -NN} variation suffix from a common cue (preserving {@code countdown-3} etc.). */
    public static String baseCue(String cue) {
        if (cue == null) return null;
        if (COMMON.contains(cue)) return cue;
        var m = VARIATION_SUFFIX.matcher(cue);
        if (m.matches() && COMMON.contains(m.group(1))) {
            return m.group(1);
        }
        return cue;
    }

    /** True when {@code cue} is a common cue or a numbered variation of one (e.g. {@code amazing-02}). */
    public static boolean isCommonCue(String cue) {
        if (cue == null) return false;
        if (COMMON.contains(cue)) return true;
        var m = VARIATION_SUFFIX.matcher(cue);
        return m.matches() && COMMON.contains(m.group(1));
    }

    /** Cue for a difficulty badge announcement, or null when unknown. */
    public static String difficultyCue(String difficultyName) {
        if (difficultyName == null || difficultyName.isBlank()) return null;
        return switch (difficultyName.trim().toUpperCase(Locale.ROOT)) {
            case "EASY" -> DIFFICULTY_EASY;
            case "MEDIUM" -> DIFFICULTY_MEDIUM;
            case "HARD" -> DIFFICULTY_HARD;
            default -> null;
        };
    }

    public static boolean isValidLocale(String locale) {
        return locale != null && LOCALE.matcher(locale).matches();
    }

    public static boolean isValidProjectKey(String key) {
        return key != null && PROJECT_KEY.matcher(key).matches() && !"common".equals(key);
    }

    /**
     * Relative clip path (e.g. {@code common/question.wav}, {@code lion/reveal.wav}) or null when the cue
     * is unknown or a project cue has no usable project key. Never derived from free text.
     */
    public static String clipPath(String cue, String projectKey) {
        if (cue == null) return null;
        if (isCommonCue(cue)) return "common/" + cue + ".wav";
        if (PROJECT_CUE.matcher(cue).matches() && isValidProjectKey(projectKey)) {
            return projectKey + "/" + cue + ".wav";
        }
        return null;
    }

    /** True when {@code clip} is a path this catalog can produce (used to validate API input). */
    public static boolean isCatalogClip(String clip) {
        if (clip == null || !clip.endsWith(".wav")) return false;
        int slash = clip.indexOf('/');
        if (slash <= 0 || slash != clip.lastIndexOf('/')) return false;
        String dir = clip.substring(0, slash);
        String cue = clip.substring(slash + 1, clip.length() - 4);
        if ("common".equals(dir)) return isCommonCue(cue);
        String expected = clipPath(cue, dir);
        return clip.equals(expected);
    }
}
