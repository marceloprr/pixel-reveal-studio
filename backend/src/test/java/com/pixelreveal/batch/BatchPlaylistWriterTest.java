package com.pixelreveal.batch;

import com.pixelreveal.batch.BatchJobState.ChildJob;
import com.pixelreveal.batch.BatchJobState.ChildStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BatchPlaylistWriterTest {
    @TempDir Path temp;

    @Test
    void writesUtf8RelativePlaylistInManifestOrderWithoutDuplicatesOrFailures() throws Exception {
        Path videos = temp.resolve("videos");
        Path dino = Files.createDirectories(videos.resolve("dinosaur").resolve("easy"));
        Path lion = Files.createDirectories(videos.resolve("lion").resolve("medium"));
        Path good1 = Files.writeString(dino.resolve("dinosaur-easy-en-US.mp4"), "mp4-a");
        Path good2 = Files.writeString(lion.resolve("lion-medium-en-US.mp4"), "mp4-b");
        Files.writeString(dino.resolve("orphan.mp4"), "ignore-me");

        BatchJobState state = new BatchJobState();
        state.jobs.add(job("Dinosaur Challenge — Easy", "en-US", good1.toString(), ChildStatus.COMPLETED, false));
        state.jobs.add(job("Broken", "en-US", dino.resolve("missing.mp4").toString(), ChildStatus.FAILED, false));
        state.jobs.add(job("Lion Challenge — Medium", "en-US", good2.toString(), ChildStatus.COMPLETED, false));
        state.jobs.add(job("Dinosaur Challenge — Easy", "en-US", good1.toString(), ChildStatus.COMPLETED, true));

        Path playlist = BatchPlaylistWriter.write(videos, "kids-favorites-levels_20261212.json", state);
        assertEquals(videos.resolve("kids-favorites-levels_20261212.m3u8"), playlist);

        String text = Files.readString(playlist, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("#EXTM3U\n"));
        assertTrue(text.contains("dinosaur/easy/dinosaur-easy-en-US.mp4"));
        assertTrue(text.contains("lion/medium/lion-medium-en-US.mp4"));
        assertFalse(text.contains("orphan.mp4"));
        assertFalse(text.contains("missing.mp4"));
        assertEquals(2, text.split("\n#EXTINF", -1).length - 1);
        assertTrue(text.indexOf("dinosaur/easy") < text.indexOf("lion/medium"));
        assertTrue(text.contains("Dinosaur Challenge — Easy - English"));
        assertTrue(text.contains("Lion Challenge — Medium - English"));

        // Re-run updates the same file.
        Path again = BatchPlaylistWriter.write(videos, "kids-favorites-levels_20261212", state);
        assertEquals(playlist, again);
    }

    @Test
    void supportsAccentedFilenames() throws Exception {
        Path videos = Files.createDirectories(temp.resolve("videos"));
        Path file = Files.writeString(videos.resolve("Leão Feliz-en-US.mp4"), "x");
        BatchJobState state = new BatchJobState();
        state.jobs.add(job("Leão Feliz", "pt-BR", file.toString(), ChildStatus.COMPLETED, false));
        Path playlist = BatchPlaylistWriter.write(videos, "accent-batch", state);
        String text = Files.readString(playlist, StandardCharsets.UTF_8);
        assertTrue(text.contains("Leão Feliz-en-US.mp4"));
        assertTrue(text.contains("Leão Feliz - Português"));
    }

    private static ChildJob job(String name, String lang, String video, ChildStatus status, boolean skipped) {
        ChildJob j = new ChildJob();
        j.projectName = name;
        j.language = lang;
        j.videoPath = video;
        j.status = status;
        j.skipped = skipped;
        return j;
    }
}
