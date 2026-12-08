package com.pixelreveal.rendering;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class FfmpegService {
    private final AppProperties props;

    public FfmpegService(AppProperties props) {
        this.props = props;
    }

    public void ensureAvailable() {
        runAndCapture(List.of(props.ffmpeg().path(), "-version"), 15);
        runAndCapture(List.of(props.ffmpeg().ffprobePath(), "-version"), 15);
    }

    public Process startFrameEncode(Path outputMp4, int width, int height, int fps) throws IOException {
        validateBinary(props.ffmpeg().path());
        List<String> cmd = new ArrayList<>();
        cmd.add(props.ffmpeg().path());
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
        validateBinary(props.ffmpeg().path());
        List<String> cmd = List.of(
                props.ffmpeg().path(), "-y",
                "-i", video.toAbsolutePath().toString(),
                "-i", audio.toAbsolutePath().toString(),
                "-c:v", "copy",
                "-c:a", "aac",
                "-b:a", "192k",
                "-shortest",
                "-movflags", "+faststart",
                output.toAbsolutePath().toString()
        );
        runAndCapture(cmd, 300);
    }

    public String probe(Path media) {
        validateBinary(props.ffmpeg().ffprobePath());
        List<String> cmd = List.of(
                props.ffmpeg().ffprobePath(),
                "-v", "error",
                "-show_entries", "stream=codec_name,width,height,r_frame_rate:format=duration",
                "-of", "json",
                media.toAbsolutePath().toString()
        );
        return runAndCapture(cmd, 30);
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
