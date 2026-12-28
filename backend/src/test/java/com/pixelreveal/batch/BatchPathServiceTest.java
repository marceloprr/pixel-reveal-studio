package com.pixelreveal.batch;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class BatchPathServiceTest {
    @TempDir Path temp;
    Path res;
    BatchPathService service;

    @BeforeEach
    void setUp() throws IOException {
        res = temp.resolve("res");
        Files.createDirectories(res);
        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.resolve("data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(res.toString()));
        service = new BatchPathService(props);
    }

    @Test
    void trustedRootComesFromConfigNotAHardcodedPath() {
        assertEquals(res.toAbsolutePath().normalize(), service.trustedRoot());
    }

    @Test
    void relativeResourceRootIsResolvedAgainstWorkingDirectory() {
        BatchPathService relative = new BatchPathService(new AppProperties(
                null, null, null, null, new AppProperties.Resources("../res")));
        assertTrue(relative.trustedRoot().isAbsolute());
        assertEquals("res", relative.trustedRoot().getFileName().toString());
    }

    @Test
    void safeResolveRelativeAllowsSubdirectoriesAndUnicodeNames() throws IOException {
        Path sub = Files.createDirectories(res.resolve("animais").resolve("Leão e Amigos"));
        Path img = Files.createFile(sub.resolve("Leão Feliz na Savana Colorida-2.png"));
        Path resolved = BatchPathService.safeResolveRelative(res, "animais/Leão e Amigos/Leão Feliz na Savana Colorida-2.png");
        assertEquals(img.toAbsolutePath().normalize(), resolved);
        assertEquals(res.resolve("a b.png").toAbsolutePath().normalize(),
                BatchPathService.safeResolveRelative(res, "a b.png"));
    }

    @Test
    void safeResolveRelativeRejectsTraversal() {
        for (String bad : new String[]{"../secret.png", "a/../../secret.png", "a/..", "..\\secret.png", "..", "a/../b.png"}) {
            assertThrows(ApiException.class, () -> BatchPathService.safeResolveRelative(res, bad), bad);
        }
    }

    @Test
    void safeResolveRelativeRejectsAbsoluteOutsideAndDriveRelative() {
        Path outside = temp.resolve("other").resolve("x.png").toAbsolutePath();
        assertThrows(ApiException.class, () -> BatchPathService.safeResolveRelative(res, outside.toString()));
        assertThrows(ApiException.class, () -> BatchPathService.safeResolveRelative(res, "C:evil.png"));
        assertThrows(ApiException.class, () -> BatchPathService.safeResolveRelative(res, ""));
        assertThrows(ApiException.class, () -> BatchPathService.safeResolveRelative(res, "a\0b.png"));
    }

    @Test
    void safeResolveRelativeAllowsAbsoluteInsideBase() {
        Path inside = res.resolve("ok.png").toAbsolutePath();
        assertEquals(inside.normalize(), BatchPathService.safeResolveRelative(res, inside.toString()));
    }

    @Test
    void resolveManifestPathStaysUnderTrustedRoot() throws IOException {
        Path manifest = Files.writeString(res.resolve("m.json"), "{}");
        assertEquals(manifest.toAbsolutePath().normalize(), service.resolveManifestPath("m.json"));
        assertEquals(manifest.toAbsolutePath().normalize(), service.resolveManifestPath(manifest.toString()));

        Path outside = Files.writeString(temp.resolve("outside.json"), "{}");
        assertThrows(ApiException.class, () -> service.resolveManifestPath(outside.toString()));
        assertThrows(ApiException.class, () -> service.resolveManifestPath("../outside.json"));
        assertThrows(ApiException.class, () -> service.resolveManifestPath("missing.json"));
    }

    @Test
    void manifestMustBeJson() throws IOException {
        Files.writeString(res.resolve("notes.txt"), "x");
        assertThrows(ApiException.class, () -> service.resolveManifestPath("notes.txt"));
    }

    @Test
    void baseDirectoryMustBeInsideTrustedRoot() throws IOException {
        Path sub = Files.createDirectories(res.resolve("pack"));
        assertEquals(sub.toAbsolutePath().normalize(), service.resolveBaseDirectory(sub, null));
        assertEquals(sub.toAbsolutePath().normalize(), service.resolveBaseDirectory(sub, "."));
        assertEquals(res.toAbsolutePath().normalize(), service.resolveBaseDirectory(sub, ".."),
                "going up to exactly the trusted root is allowed");
        assertThrows(ApiException.class, () -> service.resolveBaseDirectory(sub, "../.."));
        assertThrows(ApiException.class, () -> service.resolveBaseDirectory(sub, temp.toString()));
        assertThrows(ApiException.class, () -> service.resolveBaseDirectory(temp, null));
    }

    @Test
    void resolveImageSupportsSubdirsAndRejectsEscapes() throws IOException {
        Path base = Files.createDirectories(res.resolve("pack"));
        Path expected = base.resolve("img").resolve("Tartaruga Feliz.png").toAbsolutePath().normalize();
        assertEquals(expected, service.resolveImage(base, "img/Tartaruga Feliz.png"));
        assertThrows(ApiException.class, () -> service.resolveImage(base, "../other.png"));
    }

    @Test
    void outputDirectoryIsSanitizedAndConfined() throws IOException {
        Path manifestDir = Files.createDirectories(res.resolve("pack"));
        Path out = service.resolveOutputDirectory(manifestDir, ".", "dinosaur", "x");
        assertEquals(manifestDir.resolve("dinosaur").toAbsolutePath().normalize(), out);

        Path nested = service.resolveOutputDirectory(manifestDir, "exports", "Leão/Vídeos: v1?", "x");
        assertEquals(manifestDir.resolve("exports").resolve("Leão").resolve("Vídeos_ v1_").toAbsolutePath().normalize(), nested);

        assertEquals(manifestDir.resolve("fallback").toAbsolutePath().normalize(),
                service.resolveOutputDirectory(manifestDir, null, "  ", "fallback"));

        assertThrows(ApiException.class, () -> service.resolveOutputDirectory(manifestDir, ".", "../../evil", "x"));
        assertThrows(ApiException.class, () -> service.resolveOutputDirectory(manifestDir, ".", "a/../../evil", "x"));
        assertThrows(ApiException.class, () -> service.resolveOutputDirectory(manifestDir, "../..", "ok", "x"));
        assertThrows(ApiException.class, () -> service.resolveOutputDirectory(manifestDir, temp.toString(), "ok", "x"));
    }

    @Test
    void sanitizeSegmentHandlesReservedAndIllegalNames() {
        assertEquals("Leão Feliz", BatchPathService.sanitizeSegment("Leão Feliz"));
        assertEquals("a_b_c", BatchPathService.sanitizeSegment("a:b*c"));
        assertEquals("_CON", BatchPathService.sanitizeSegment("CON"));
        assertEquals("_nul.txt", BatchPathService.sanitizeSegment("nul.txt"));
        assertEquals("name", BatchPathService.sanitizeSegment("name. . "));
        assertEquals("_", BatchPathService.sanitizeSegment("   "));
        assertEquals("_", BatchPathService.sanitizeSegment(null));
        assertTrue(BatchPathService.sanitizeSegment("x".repeat(300)).length() <= 100);
    }

    @Test
    void isWithinTrustedDetectsSiblingWithSamePrefix() throws IOException {
        Path sibling = Files.createDirectories(temp.resolve("res-evil"));
        assertFalse(service.isWithinTrusted(sibling), "prefix match must not count as inside");
        assertTrue(service.isWithinTrusted(res.resolve("x")));
        assertTrue(service.isWithinTrusted(res));
    }
}
