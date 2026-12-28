package com.pixelreveal.batch;

import com.pixelreveal.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class BatchPathServiceVideoRootTest {
    @TempDir Path temp;

    @Test
    void defaultVideoRootIsSiblingVideosFolderUnderProjectRoot() throws Exception {
        Path res = Files.createDirectories(temp.resolve("project").resolve("res"));
        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.resolve("data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(res.toString()));
        BatchPathService paths = new BatchPathService(props);
        assertEquals(temp.resolve("project").toAbsolutePath().normalize(), paths.projectRoot());
        assertEquals(temp.resolve("project").resolve("videos").toAbsolutePath().normalize(), paths.defaultVideoRoot());
        Path out = paths.resolveVideoDirectory(paths.defaultVideoRoot(), "dinosaur/easy", "dinosaur-easy");
        assertEquals(paths.defaultVideoRoot().resolve("dinosaur").resolve("easy"), out);
    }

    @Test
    void rejectsTraversalInVideoSubdir() throws Exception {
        Path res = Files.createDirectories(temp.resolve("res"));
        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.resolve("data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(res.toString()));
        BatchPathService paths = new BatchPathService(props);
        assertThrows(RuntimeException.class,
                () -> paths.resolveVideoDirectory(paths.defaultVideoRoot(), "../elsewhere", "x"));
    }
}
