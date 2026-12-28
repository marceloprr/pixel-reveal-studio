package com.pixelreveal.rendering;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleConsumer;

@Service
public class FfmpegService {
    private static final ObjectMapper PROBE_JSON = new ObjectMapper();

    public record AudioProbe(long durationMs, String codec, int sampleRate, int channels, long bitRate) {}

    private final AppProperties props;

    public FfmpegService(AppProperties props) {
        this.props = props;
    }

    public String ffmpegPath() {
        return props.ffmpeg() == null || props.ffmpeg().path() == null || props.ffmpeg().path().isBlank()
                ? "ffmpeg" : props.ffmpeg().path();
    }

    public String ffprobePath() {
        return props.ffmpeg() == null || props.ffmpeg().ffprobePath() == null || props.ffmpeg().ffprobePath().isBlank()
                ? "ffprobe" : props.ffmpeg().ffprobePath();
    }

    public void ensureAvailable() {
        runAndCapture(List.of(ffmpegPath(), "-version"), 15);
        runAndCapture(List.of(ffprobePath(), "-version"), 15);
    }

    public Process startFrameEncode(Path outputMp4, int width, int height, int fps) throws IOException {
        validateBinary(ffmpegPath());
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegPath());
        cmd.add("-y");
        cmd.add("-f"); cmd.add("rawvideo");
        cmd.add("-pix_fmt"); cmd.add("bgr24");
        cmd.add("-s:v"); cmd.add(width + "x" + height);
        cmd.add("-r"); cmd.add(String.valueOf(fps));
        cmd.add("-i"); cmd.add("-");
        cmd.add("-an");
        cmd.add("-c:v"); cmd.add("libx264");
        cmd.add("-pix_fmt"); cmd.add("yuv420p");
        cmd.add("-preset"); cmd.add("veryfast");
        cmd.add("-crf"); cmd.add("20");
        cmd.add("-movflags"); cmd.add("+faststart");
        cmd.add(outputMp4.toAbsolutePath().toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        return pb.start();
    }

    public void combineAv(Path video, Path audio, Path output) {
        combineAv(video, audio, output, 0, null);
    }

    /**
     * Mux video and audio to AAC 48 kHz stereo 192 kbps MP4, reporting real FFmpeg encoding progress
     * via {@code -progress pipe:1} when a callback and expected duration are supplied.
     */
    public void combineAv(Path video, Path audio, Path output, long expectedDurationMs, DoubleConsumer onProgress) {
        validateBinary(ffmpegPath());
        List<String> cmd = new ArrayList<>(List.of(
                ffmpegPath(), "-y",
                "-i", video.toAbsolutePath().toString(),
                "-i", audio.toAbsolutePath().toString(),
                "-c:v", "copy",
                "-c:a", "aac",
                "-b:a", "192k",
                "-ar", "48000",
                "-ac", "2",
                "-shortest",
                "-movflags", "+faststart"
        ));
        if (onProgress != null && expectedDurationMs > 0) {
            cmd.add("-progress");
            cmd.add("pipe:1");
            cmd.add("-nostats");
        }
        cmd.add(output.toAbsolutePath().toString());
        if (onProgress == null || expectedDurationMs <= 0) {
            runAndCapture(cmd, 300);
            return;
        }
        runWithProgress(cmd, 300, expectedDurationMs, onProgress);
    }

    public String probe(Path media) {
        validateBinary(ffprobePath());
        List<String> cmd = List.of(
                ffprobePath(),
                "-v", "error",
                "-show_entries", "stream=codec_type,codec_name,width,height,r_frame_rate,sample_rate,channels,bit_rate"
                        + ":format=duration,bit_rate",
                "-of", "json",
                media.toAbsolutePath().toString()
        );
        return runAndCapture(cmd, 30);
    }

    /** Probe an audio file with FFprobe and validate that it contains a playable audio stream with duration > 0. */
    public AudioProbe probeAudio(Path media) {
        if (media == null || !Files.isRegularFile(media)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Audio file not found: " + media);
        }
        String raw = probe(media);
        try {
            int start = raw.indexOf('{');
            if (start < 0) throw new IllegalStateException("ffprobe returned no JSON");
            JsonNode root = PROBE_JSON.readTree(raw.substring(start));
            JsonNode audioStream = null;
            for (JsonNode s : root.path("streams")) {
                if ("audio".equalsIgnoreCase(s.path("codec_type").asText(""))) {
                    audioStream = s;
                    break;
                }
            }
            if (audioStream == null) {
                throw new IllegalStateException("No audio stream found in " + media.getFileName());
            }
            double durationSec = root.path("format").path("duration").asDouble(0);
            if (durationSec <= 0) {
                durationSec = audioStream.path("duration").asDouble(0);
            }
            long durationMs = Math.round(durationSec * 1000.0);
            if (durationMs <= 0) {
                throw new IllegalStateException("Audio file has zero duration: " + media.getFileName());
            }
            String codec = audioStream.path("codec_name").asText("unknown");
            int sampleRate = audioStream.path("sample_rate").asInt(0);
            int channels = audioStream.path("channels").asInt(0);
            long bitRate = audioStream.path("bit_rate").asLong(root.path("format").path("bit_rate").asLong(0));
            return new AudioProbe(durationMs, codec, sampleRate, channels, bitRate);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Audio validation failed for "
                    + media.getFileName() + ": " + e.getMessage());
        }
    }

    /** Convenience wrapper returning exact FFprobe duration in milliseconds (or -1 if unreadable). */
    public long probeDurationMs(Path media) {
        try {
            return probeAudio(media).durationMs();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** Convert any FFmpeg-readable audio file (MP3, WAV, M4A, etc.) to 16-bit PCM mono WAV at {@code sampleRate}. */
    public void convertToMonoWav(Path input, Path outputWav, int sampleRate) throws IOException {
        validateBinary(ffmpegPath());
        if (outputWav.getParent() != null) Files.createDirectories(outputWav.getParent());
        List<String> cmd = List.of(
                ffmpegPath(), "-hide_banner", "-loglevel", "error", "-y",
                "-i", input.toAbsolutePath().toString(),
                "-ac", "1",
                "-ar", String.valueOf(sampleRate),
                "-c:a", "pcm_s16le",
                outputWav.toAbsolutePath().toString()
        );
        runAndCapture(cmd, 60);
    }

    /**
     * Trim unnecessary leading and trailing silence using FFmpeg {@code silenceremove} without clipping the sound.
     * Supports writing to {@code .wav} (48 kHz mono PCM16) or {@code .mp3} (48 kHz mono 192 kbps).
     */
    public void trimSilence(Path input, Path output, int sampleRate) throws IOException {
        validateBinary(ffmpegPath());
        if (output.getParent() != null) Files.createDirectories(output.getParent());
        // Gentle thresholds (-45 dB, 10 ms guard) preserve soft bubble/water attacks and tails.
        String filter = "silenceremove=start_periods=1:start_duration=0:start_threshold=-45dB:detection=peak,"
                + "areverse,"
                + "silenceremove=start_periods=1:start_duration=0:start_threshold=-45dB:detection=peak,"
                + "areverse";
        boolean mp3 = output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp3");
        List<String> cmd = new ArrayList<>(List.of(
                ffmpegPath(), "-hide_banner", "-loglevel", "error", "-y",
                "-i", input.toAbsolutePath().toString(),
                "-af", filter,
                "-ac", "1",
                "-ar", String.valueOf(sampleRate)
        ));
        if (mp3) {
            cmd.addAll(List.of("-c:a", "libmp3lame", "-b:a", "192k"));
        } else {
            cmd.addAll(List.of("-c:a", "pcm_s16le"));
        }
        cmd.add(output.toAbsolutePath().toString());
        runAndCapture(cmd, 60);
    }

    /** Decode any FFmpeg-readable audio file to stereo float PCM (-1..1) at {@code sampleRate}. */
    public float[][] decodeStereoFloat(Path input, int sampleRate) throws IOException {
        validateBinary(ffmpegPath());
        List<String> cmd = List.of(
                ffmpegPath(), "-hide_banner", "-loglevel", "error", "-y",
                "-i", input.toAbsolutePath().toString(),
                "-ac", "2",
                "-ar", String.valueOf(sampleRate),
                "-f", "s16le", "-"
        );
        try {
            Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.PIPE).start();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(buf);
            }
            String err = new String(p.getErrorStream().readAllBytes());
            boolean ok = p.waitFor(60, TimeUnit.SECONDS);
            if (!ok) {
                p.destroyForcibly();
                throw new IOException("FFmpeg decode timed out");
            }
            if (p.exitValue() != 0) {
                throw new IOException("FFmpeg decode failed (exit " + p.exitValue() + "): " + err.trim());
            }
            byte[] raw = buf.toByteArray();
            int frames = raw.length / 4;
            if (frames <= 0) throw new IOException("Decoded audio is empty");
            float[][] stereo = new float[2][frames];
            ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < frames; i++) {
                stereo[0][i] = bb.getShort() / 32768f;
                stereo[1][i] = bb.getShort() / 32768f;
            }
            return stereo;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("FFmpeg decode interrupted", e);
        }
    }

    private void runWithProgress(List<String> cmd, int timeoutSec, long expectedDurationMs, DoubleConsumer onProgress) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            double expectedUs = Math.max(1.0, expectedDurationMs * 1000.0);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("out_time_us=")) {
                        try {
                            long us = Long.parseLong(line.substring("out_time_us=".length()).trim());
                            if (us >= 0) {
                                onProgress.accept(Math.max(0.0, Math.min(1.0, us / expectedUs)));
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    } else if (line.equals("progress=end")) {
                        onProgress.accept(1.0);
                    } else {
                        out.append(line).append('\n');
                    }
                }
            }
            boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FFmpeg timed out");
            }
            if (p.exitValue() != 0) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FFmpeg failed: " + out);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FFmpeg execution error: " + e.getMessage());
        }
    }

    private String runAndCapture(List<String> cmd, int timeoutSec) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FFmpeg timed out");
            }
            if (p.exitValue() != 0) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FFmpeg failed: " + out);
            }
            return out.toString();
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FFmpeg execution error: " + e.getMessage());
        }
    }

    private void validateBinary(String path) {
        if (path == null || path.isBlank() || path.contains("\n") || path.contains(";") || path.contains("|") || path.contains("&")) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Invalid FFmpeg path configuration");
        }
    }
}
