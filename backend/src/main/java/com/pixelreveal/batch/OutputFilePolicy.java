package com.pixelreveal.batch;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * Decides where a final output file goes when it may already exist, and writes it
 * via a temp sibling + atomic move so a partial file never appears at the final path.
 */
public final class OutputFilePolicy {
    private OutputFilePolicy() {}

    public enum OverwritePolicy {
        /** Keep the existing file; the job is skipped. */
        SKIP,
        /** Replace the existing file. */
        OVERWRITE,
        /** Write next to it as name-v2.ext, name-v3.ext, ... */
        VERSION;

        @com.fasterxml.jackson.annotation.JsonCreator
        public static OverwritePolicy fromJson(String value) {
            return parse(value, null);
        }

        public static OverwritePolicy parse(String value, OverwritePolicy fallback) {
            if (value == null || value.isBlank()) return fallback;
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }
    }

    /** @param skipped true when the target already exists and policy is SKIP (path = existing file). */
    public record Target(Path path, boolean skipped) {}

    public static Target resolveTargetPath(Path desired, OverwritePolicy policy) {
        OverwritePolicy p = policy == null ? OverwritePolicy.OVERWRITE : policy;
        if (!Files.exists(desired)) return new Target(desired, false);
        return switch (p) {
            case SKIP -> new Target(desired, true);
            case OVERWRITE -> new Target(desired, false);
            case VERSION -> new Target(nextVersion(desired), false);
        };
    }

    /** name.mp4 → name-v2.mp4 → name-v3.mp4 (first one that does not exist). */
    public static Path nextVersion(Path desired) {
        String file = desired.getFileName().toString();
        int dot = file.lastIndexOf('.');
        String stem = dot > 0 ? file.substring(0, dot) : file;
        String ext = dot > 0 ? file.substring(dot) : "";
        for (int v = 2; v < 10_000; v++) {
            Path candidate = desired.resolveSibling(stem + "-v" + v + ext);
            if (!Files.exists(candidate)) return candidate;
        }
        throw new IllegalStateException("Too many versions of " + desired);
    }

    /** File name without its last extension. */
    public static String stem(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    @FunctionalInterface
    public interface PathWriter {
        void write(Path tempFile) throws IOException;
    }

    /** Write into a temp sibling of {@code target}, then atomically move it into place. */
    public static void writeAtomically(Path target, PathWriter writer) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + "." + java.util.UUID.randomUUID() + ".part");
        try {
            writer.write(tmp);
            moveInto(tmp, target);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * Publish {@code source} (possibly on another volume) at {@code target}: copy to a temp sibling of the
     * target first, then atomic move, so the final path is never half-written.
     */
    public static void publish(Path source, Path target) throws IOException {
        writeAtomically(target, tmp -> Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING));
    }

    private static void moveInto(Path tmp, Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
