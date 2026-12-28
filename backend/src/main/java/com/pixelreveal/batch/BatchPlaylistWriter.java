package com.pixelreveal.batch;

import com.pixelreveal.batch.BatchJobState.ChildJob;
import com.pixelreveal.batch.BatchJobState.ChildStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Writes a Windows-compatible M3U8 playlist for one batch under the video output root.
 * Paths are relative to the playlist file so the folder stays portable.
 */
public final class BatchPlaylistWriter {
    private BatchPlaylistWriter() {}

    /**
     * @param videoRoot directory that contains (or will contain) the playlist
     * @param playlistStem manifest filename without {@code .json}
     * @return absolute path of the written playlist
     */
    public static Path write(Path videoRoot, String playlistStem, BatchJobState state) throws IOException {
        if (videoRoot == null) throw new IllegalArgumentException("videoRoot is required");
        if (playlistStem == null || playlistStem.isBlank()) throw new IllegalArgumentException("playlistStem is required");
        Files.createDirectories(videoRoot);
        Path playlist = videoRoot.resolve(sanitizeStem(playlistStem) + ".m3u8").toAbsolutePath().normalize();

        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (state != null) {
            for (ChildJob job : state.jobs) {
                if (job.status != ChildStatus.COMPLETED) continue;
                if (job.videoPath == null || job.videoPath.isBlank()) continue;
                Path video = Path.of(job.videoPath).toAbsolutePath().normalize();
                if (!Files.isRegularFile(video) || Files.size(video) <= 0) continue;
                String rel = relativize(playlist.getParent(), video);
                if (rel == null || !seen.add(rel)) continue;
                entries.add(new Entry(displayTitle(job), rel));
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("#EXTM3U\n");
        for (Entry e : entries) {
            sb.append("#EXTINF:-1,").append(escapeExtinf(e.title)).append('\n');
            sb.append(e.relativePath).append('\n');
        }
        Files.writeString(playlist, sb.toString(), StandardCharsets.UTF_8);
        return playlist;
    }

    static String displayTitle(ChildJob job) {
        String name = job.projectName != null && !job.projectName.isBlank()
                ? job.projectName
                : (job.projectId != null ? job.projectId : "Video");
        // "Dinosaur Challenge — Easy" → keep as-is; append language label.
        return name + " - " + languageLabel(job.language);
    }

    static String languageLabel(String language) {
        if (language == null || language.isBlank()) return "Unknown";
        return switch (language.trim()) {
            case "en-US", "en" -> "English";
            case "pt-BR", "pt" -> "Português";
            default -> language;
        };
    }

    /** Relative path using {@code /} separators; {@code null} when the video is outside the playlist dir tree. */
    static String relativize(Path playlistDir, Path video) {
        Path base = playlistDir.toAbsolutePath().normalize();
        Path file = video.toAbsolutePath().normalize();
        if (!file.startsWith(base)) {
            // Still allow sibling paths under a common ancestor by falling back to the file name only when
            // the video lives directly under the playlist directory's parent tree with a shared root.
            try {
                return base.relativize(file).toString().replace('\\', '/');
            } catch (IllegalArgumentException e) {
                return file.getFileName().toString();
            }
        }
        return base.relativize(file).toString().replace('\\', '/');
    }

    static String sanitizeStem(String stem) {
        String cleaned = stem.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (cleaned.toLowerCase(Locale.ROOT).endsWith(".json")) {
            cleaned = cleaned.substring(0, cleaned.length() - 5);
        }
        if (cleaned.toLowerCase(Locale.ROOT).endsWith(".m3u8")) {
            cleaned = cleaned.substring(0, cleaned.length() - 5);
        }
        return cleaned.isBlank() ? "batch" : cleaned;
    }

    /** EXTINF titles must stay on one line. */
    static String escapeExtinf(String title) {
        if (title == null) return "";
        return title.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private record Entry(String title, String relativePath) {}
}
