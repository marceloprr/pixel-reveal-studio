package com.pixelreveal.batch;

import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.batch.OutputFilePolicy.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class OutputFilePolicyTest {
    @TempDir Path temp;

    @Test
    void freshPathIsReturnedUnchangedForEveryPolicy() {
        Path desired = temp.resolve("lion-challenge-en-US.mp4");
        for (OverwritePolicy p : OverwritePolicy.values()) {
            Target t = OutputFilePolicy.resolveTargetPath(desired, p);
            assertEquals(desired, t.path());
            assertFalse(t.skipped());
        }
    }

    @Test
    void skipKeepsExistingFile() throws IOException {
        Path existing = Files.writeString(temp.resolve("a.mp4"), "old");
        Target t = OutputFilePolicy.resolveTargetPath(existing, OverwritePolicy.SKIP);
        assertTrue(t.skipped());
        assertEquals(existing, t.path());
    }

    @Test
    void overwriteReusesTheSamePath() throws IOException {
        Path existing = Files.writeString(temp.resolve("a.mp4"), "old");
        Target t = OutputFilePolicy.resolveTargetPath(existing, OverwritePolicy.OVERWRITE);
        assertFalse(t.skipped());
        assertEquals(existing, t.path());
    }

    @Test
    void versionAppendsV2ThenV3() throws IOException {
        Path existing = Files.writeString(temp.resolve("Leão Feliz-en-US.mp4"), "old");
        Target v2 = OutputFilePolicy.resolveTargetPath(existing, OverwritePolicy.VERSION);
        assertEquals("Leão Feliz-en-US-v2.mp4", v2.path().getFileName().toString());
        assertFalse(v2.skipped());
        Files.writeString(v2.path(), "v2");
        Target v3 = OutputFilePolicy.resolveTargetPath(existing, OverwritePolicy.VERSION);
        assertEquals("Leão Feliz-en-US-v3.mp4", v3.path().getFileName().toString());
        assertEquals("Leão Feliz-en-US-v3", OutputFilePolicy.stem(v3.path()));
    }

    @Test
    void writeAtomicallyNeverLeavesPartialOrTempFiles() throws IOException {
        Path target = temp.resolve("sub").resolve("out.png");
        OutputFilePolicy.writeAtomically(target, tmp -> {
            assertNotEquals(target, tmp);
            assertEquals(target.getParent(), tmp.getParent(), "temp is a sibling so the move stays on one volume");
            assertFalse(Files.exists(target), "final path must not exist while writing");
            Files.writeString(tmp, "data");
        });
        assertEquals("data", Files.readString(target));
        try (Stream<Path> files = Files.list(target.getParent())) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void failedWriteKeepsPreviousFileAndCleansTemp() throws IOException {
        Path target = Files.writeString(temp.resolve("out.png"), "good");
        assertThrows(IOException.class, () -> OutputFilePolicy.writeAtomically(target, tmp -> {
            Files.writeString(tmp, "half");
            throw new IOException("boom");
        }));
        assertEquals("good", Files.readString(target));
        try (Stream<Path> files = Files.list(temp)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void publishCopiesSourceAndReplacesTarget() throws IOException {
        Path src = Files.writeString(temp.resolve("src.mp4"), "new");
        Path target = Files.writeString(temp.resolve("dest.mp4"), "old");
        OutputFilePolicy.publish(src, target);
        assertEquals("new", Files.readString(target));
        assertTrue(Files.exists(src));
    }

    @Test
    void overwritePolicyParsesCaseInsensitively() {
        assertEquals(OverwritePolicy.VERSION, OverwritePolicy.parse("version", null));
        assertEquals(OverwritePolicy.SKIP, OverwritePolicy.parse("nope", OverwritePolicy.SKIP));
        assertNull(OverwritePolicy.parse(null, null));
    }
}
