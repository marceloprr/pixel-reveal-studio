package com.pixelreveal.elevenlabs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.config.DotenvLoader;
import com.pixelreveal.elevenlabs.ElevenLabsClient.AudioResult;
import com.pixelreveal.elevenlabs.ElevenLabsClient.TtsRequest;
import com.pixelreveal.elevenlabs.ElevenLabsClient.VoiceSettings;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates short bilingual narration approval samples using the expressive kids-quiz script.
 *
 * <pre>
 *   mvnw.cmd -q compile exec:java -Dexec.mainClass=com.pixelreveal.elevenlabs.ElevenLabsVoiceSampleGenerator
 * </pre>
 */
public final class ElevenLabsVoiceSampleGenerator {
    private static final String MODEL = "eleven_v4";
    /** Jessica — used for both en-US and pt-BR narration. */
    private static final String VOICE_JESSICA = "cgSgspJ2msm6clMCkdW9";

    private ElevenLabsVoiceSampleGenerator() {}

    public static void main(String[] args) throws Exception {
        DotenvLoader.loadDefaultLocations();

        Path repoRoot = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if (repoRoot.getFileName() != null && "backend".equalsIgnoreCase(repoRoot.getFileName().toString())) {
            repoRoot = repoRoot.getParent();
        }
        Path outDir = repoRoot.resolve("res/audio/samples/approval");
        Files.createDirectories(outDir);

        ElevenLabsProperties props = new ElevenLabsProperties(
                ElevenLabsProperties.DEFAULT_BASE_URL,
                firstNonBlank(System.getenv("ELEVENLABS_API_KEY"), System.getProperty("ELEVENLABS_API_KEY")),
                10,
                90,
                3,
                50,
                MODEL,
                ElevenLabsProperties.DEFAULT_SFX_MODEL,
                "mp3_44100_128",
                Map.of("en-US", VOICE_JESSICA, "pt-BR", VOICE_JESSICA)
        );
        if (!props.hasApiKey()) {
            System.err.println("FAIL: ELEVENLABS_API_KEY is not configured");
            System.exit(2);
            return;
        }

        ElevenLabsClient client = new ElevenLabsClient(props, new ObjectMapper());
        // Stability 50%, Similarity 75% (style left moderate for expressive kids delivery).
        VoiceSettings vs = new VoiceSettings(0.50, 0.75, 0.40, true);

        // [playful] on every line; keep the original expressive tags alongside it.
        String enText = String.join(" ",
                "[playful] [excited] Hey! Can you guess the mystery animal?!",
                "[playful] [curious] Hmm... what could it be?",
                "[playful] Here's a little clue!",
                "[playful] [excited] Have you figured it out yet?!",
                "[playful] [cheerfully] Like this video if you got it right!",
                "[playful] [building excitement] ARE YOU READY?!",
                "[playful] [excited] Let's reveal it!",
                "[playful] Three... Two... ONE!",
                "[playful] [joyfully] It's a TURTLE!",
                "[playful] [excited] WOW! AMAZING! Great job!");

        String ptText = String.join(" ",
                "[playful] [excited] Ei! Você consegue adivinhar o animal misterioso?!",
                "[playful] [curious] Hmm... o que será que é?",
                "[playful] Aqui vai uma dica!",
                "[playful] [excited] Já descobriu qual é?!",
                "[playful] [cheerfully] Deixe seu like se você acertou!",
                "[playful] [building excitement] VOCÊ ESTÁ PRONTO?!",
                "[playful] [excited] Vamos revelar!",
                "[playful] Três... Dois... UM!",
                "[playful] [joyfully] É uma TARTARUGA!",
                "[playful] [excited] UAU! INCRÍVEL! Parabéns!");

        Path enFile = outDir.resolve("en-US-jessica-approval-sample.mp3");
        Path ptFile = outDir.resolve("pt-BR-jessica-approval-sample.mp3");
        Path metaFile = outDir.resolve("approval-sample-meta.json");

        System.out.println("Generating en-US expressive sample with Jessica / " + MODEL + " ...");
        AudioResult en = client.textToSpeech(new TtsRequest(enText, "en-US", VOICE_JESSICA, MODEL, "mp3_44100_128", vs));
        Files.write(enFile, en.audioBytes());
        System.out.println("Wrote " + enFile + " (" + en.audioBytes().length + " bytes, cost=" + en.characterCost() + ")");

        System.out.println("Generating pt-BR expressive sample with Jessica / " + MODEL + " ...");
        AudioResult pt = client.textToSpeech(new TtsRequest(ptText, "pt-BR", VOICE_JESSICA, MODEL, "mp3_44100_128", vs));
        Files.write(ptFile, pt.audioBytes());
        System.out.println("Wrote " + ptFile + " (" + pt.audioBytes().length + " bytes, cost=" + pt.characterCost() + ")");

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("model", MODEL);
        meta.put("purpose", "Expressive voice approval sample (question → clue → like → reveal → celebration)");
        meta.put("voiceName", "Jessica");
        meta.put("voiceId", VOICE_JESSICA);
        meta.put("enUS", Map.of(
                "file", enFile.getFileName().toString(),
                "text", enText,
                "bytes", en.audioBytes().length,
                "reportedCharacterCost", en.characterCost(),
                "requestId", en.requestId()
        ));
        meta.put("ptBR", Map.of(
                "file", ptFile.getFileName().toString(),
                "text", ptText,
                "bytes", pt.audioBytes().length,
                "reportedCharacterCost", pt.characterCost(),
                "requestId", pt.requestId()
        ));
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(metaFile.toFile(), meta);
        System.out.println("Wrote " + metaFile);
        System.out.println("DONE — review the two MP3 samples before approving bulk generation.");
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }
}
