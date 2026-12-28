package com.pixelreveal.narration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Free local narration via Windows System.Speech (no cloud / paid APIs).
 * Available only on Windows with PowerShell + System.Speech.
 */
@Component
public class WindowsSapiTextToSpeechProvider implements TextToSpeechProvider {
    private static final Logger log = LoggerFactory.getLogger(WindowsSapiTextToSpeechProvider.class);

    @Override
    public String id() {
        return "windows-sapi";
    }

    @Override
    public boolean isAvailable() {
        String os = System.getProperty("os.name", "").toLowerCase();
        return os.contains("win");
    }

    @Override
    public Optional<Path> synthesize(String text, String language, Path outputFile) {
        if (text == null || text.isBlank() || !isAvailable()) {
            return Optional.empty();
        }
        try {
            Files.createDirectories(outputFile.getParent());
            Path script = Files.createTempFile("prs-tts-", ".ps1");
            String culture = language != null && language.toLowerCase().startsWith("pt") ? "pt-BR" : "en-US";
            String safeText = text.replace("'", "''");
            String safeOut = outputFile.toAbsolutePath().toString().replace("'", "''");
            String ps = """
                    Add-Type -AssemblyName System.Speech
                    $synth = New-Object System.Speech.Synthesis.SpeechSynthesizer
                    $synth.Rate = 0
                    $synth.Volume = 100
                    $wanted = '%s'
                    $match = $synth.GetInstalledVoices() | Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.Name -eq $wanted } | Select-Object -First 1
                    if (-not $match) {
                      $match = $synth.GetInstalledVoices() | Where-Object { $_.Enabled -and $_.VoiceInfo.Culture.TwoLetterISOLanguageName -eq $wanted.Substring(0,2) } | Select-Object -First 1
                    }
                    if ($match) { $synth.SelectVoice($match.VoiceInfo.Name) }
                    $synth.SetOutputToWaveFile('%s')
                    $synth.Speak('%s')
                    $synth.Dispose()
                    """.formatted(culture, safeOut, safeText);
            Files.writeString(script, ps, StandardCharsets.UTF_8);

            ProcessBuilder pb = new ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-ExecutionPolicy", "Bypass",
                    "-File", script.toAbsolutePath().toString()
            );
            pb.redirectErrorStream(true);
            Process p = pb.start();
            boolean finished = p.waitFor(45, TimeUnit.SECONDS);
            Files.deleteIfExists(script);
            if (!finished) {
                p.destroyForcibly();
                log.warn("Windows TTS timed out for text length {}", text.length());
                return Optional.empty();
            }
            if (p.exitValue() != 0 || !Files.exists(outputFile) || Files.size(outputFile) < 44) {
                log.warn("Windows TTS failed (exit={})", p.exitValue());
                return Optional.empty();
            }
            return Optional.of(outputFile);
        } catch (Exception e) {
            log.warn("Windows TTS unavailable: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
