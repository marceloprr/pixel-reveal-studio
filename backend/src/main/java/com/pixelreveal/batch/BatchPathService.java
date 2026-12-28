package com.pixelreveal.batch;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Path rules for batch manifests: everything (manifest, base directory, images, outputs) must live under
 * the trusted resource root ({@code pixelreveal.resources.root}, default repo {@code res}). Relative paths
 * resolve against the manifest directory; {@code ..} traversal and absolute escapes are rejected.
 */
@Service
public class BatchPathService {
    private static final Set<String> RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    private final Path trustedRoot;

    public BatchPathService(AppProperties props) {
        String root = props.resources() == null || props.resources().root() == null || props.resources().root().isBlank()
                ? "../res" : props.resources().root();
        this.trustedRoot = Path.of(root).toAbsolutePath().normalize();
    }

    public Path trustedRoot() {
        return trustedRoot;
    }

    /**
     * Repository root: parent of the trusted {@code res/} directory
     * ({@code D:\projects\pixel-reveal-studio} when resources are {@code .../res}).
     */
    public Path projectRoot() {
        Path parent = trustedRoot.getParent();
        return parent == null ? trustedRoot : parent;
    }

    /** Default centralized MP4 root: {@code <project-root>/videos}. */
    public Path defaultVideoRoot() {
        return projectRoot().resolve("videos").toAbsolutePath().normalize();
    }

    public boolean isWithinTrusted(Path path) {
        return isInside(trustedRoot, path);
    }

    /**
     * Project-specific folder under the video root (mirrors manifest {@code outputDirectory}).
     * Unlike artifact outputs, this may live outside the trusted {@code res/} tree.
     */
    public Path resolveVideoDirectory(Path videoRoot, String outputDirectory, String fallbackName) {
        if (videoRoot == null) throw bad("videoRoot is required");
        Path root = videoRoot.toAbsolutePath().normalize();
        String raw = outputDirectory == null || outputDirectory.isBlank() ? fallbackName : outputDirectory;
        List<String> segments = new ArrayList<>();
        for (String seg : raw.split("[/\\\\]+")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) throw bad("Path traversal denied in video outputDirectory: " + raw);
            segments.add(sanitizeSegment(seg));
        }
        if (segments.isEmpty()) segments.add(sanitizeSegment(fallbackName == null ? "output" : fallbackName));
        Path out = root;
        for (String s : segments) out = out.resolve(s);
        out = out.normalize();
        if (!out.startsWith(root)) throw bad("Video output directory escapes video root");
        return out;
    }

    /** Manifest path from an API request: relative to the trusted root, or absolute inside it. */
    public Path resolveManifestPath(String manifestPath) {
        if (manifestPath == null || manifestPath.isBlank()) {
            throw bad("manifestPath is required");
        }
        Path resolved = safeResolveRelative(trustedRoot, manifestPath);
        if (!Files.isRegularFile(resolved)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Manifest not found: " + manifestPath);
        }
        if (!resolved.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")) {
            throw bad("Manifest must be a .json file");
        }
        return resolved;
    }

    /** Directory images are resolved against: {@code baseDirectory} relative to the manifest dir (or the dir itself). */
    public Path resolveBaseDirectory(Path manifestDir, String baseDirectory) {
        Path dir = manifestDir.toAbsolutePath().normalize();
        ensureTrusted(dir, "Manifest directory");
        if (baseDirectory == null || baseDirectory.isBlank() || baseDirectory.equals(".")) return dir;
        Path resolved = resolveAgainst(dir, baseDirectory, "baseDirectory");
        ensureTrusted(resolved, "baseDirectory");
        return resolved;
    }

    /** Resolve an image path under {@code baseDir}; subdirectories allowed, escapes rejected. */
    public Path resolveImage(Path baseDir, String imagePath) {
        Path resolved = safeResolveRelative(baseDir, imagePath);
        ensureTrusted(resolved, "imagePath");
        return resolved;
    }

    /** Manifest {@code outputRoot}: relative to the manifest dir (or the dir itself), inside the trusted root. */
    public Path resolveOutputRoot(Path manifestDir, String outputRoot) {
        Path dir = manifestDir.toAbsolutePath().normalize();
        Path root = dir;
        if (outputRoot != null && !outputRoot.isBlank() && !outputRoot.equals(".")) {
            root = resolveAgainst(dir, outputRoot, "outputRoot");
        }
        ensureTrusted(root, "outputRoot");
        return root;
    }

    /**
     * Output directory for a project (relative to the manifest dir, must stay under the trusted root), then the
     * project's output directory as sanitized segments below it.
     */
    public Path resolveOutputDirectory(Path manifestDir, String outputRoot, String outputDirectory, String fallbackName) {
        Path root = resolveOutputRoot(manifestDir, outputRoot);
        String raw = outputDirectory == null || outputDirectory.isBlank() ? fallbackName : outputDirectory;
        List<String> segments = new ArrayList<>();
        for (String seg : raw.split("[/\\\\]+")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) throw bad("Path traversal denied in outputDirectory: " + raw);
            segments.add(sanitizeSegment(seg));
        }
        if (segments.isEmpty()) segments.add(sanitizeSegment(fallbackName == null ? "output" : fallbackName));
        Path out = root;
        for (String s : segments) out = out.resolve(s);
        out = out.normalize();
        if (!out.startsWith(root)) throw bad("Output directory escapes output root");
        ensureTrusted(out, "outputDirectory");
        return out;
    }

    /** Make one path segment safe on Windows/Linux while keeping Unicode letters, digits and spaces. */
    public static String sanitizeSegment(String name) {
        if (name == null) return "_";
        String cleaned = name.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").trim();
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.isEmpty()) return "_";
        String upperStem = cleaned.toUpperCase(Locale.ROOT);
        int dot = upperStem.indexOf('.');
        if (dot > 0) upperStem = upperStem.substring(0, dot);
        if (RESERVED_NAMES.contains(upperStem)) cleaned = "_" + cleaned;
        return cleaned.length() > 100 ? cleaned.substring(0, 100) : cleaned;
    }

    /**
     * Resolve {@code relativePath} under {@code base}. Subdirectories are fine; {@code ..} segments, drive
     * letters/UNC outside base, symlink escapes and NUL bytes are rejected.
     */
    public static Path safeResolveRelative(Path base, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) throw bad("Path is empty");
        if (relativePath.indexOf('\0') >= 0) throw bad("Invalid path");
        Path b = base.toAbsolutePath().normalize();
        Path candidate;
        try {
            Path rel = Path.of(relativePath);
            for (Path part : rel) {
                if (part.toString().equals("..")) throw bad("Path traversal denied: " + relativePath);
            }
            if (rel.isAbsolute()) {
                candidate = rel.normalize();
            } else {
                if (relativePath.contains(":")) throw bad("Invalid path: " + relativePath);
                candidate = b.resolve(rel).normalize();
            }
        } catch (InvalidPathException e) {
            throw bad("Invalid path: " + relativePath);
        }
        if (!candidate.startsWith(b)) throw bad("Path escapes allowed directory: " + relativePath);
        if (Files.exists(candidate) && !isInside(b, candidate)) {
            throw bad("Path escapes allowed directory: " + relativePath);
        }
        return candidate;
    }

    private Path resolveAgainst(Path dir, String relative, String field) {
        try {
            Path rel = Path.of(relative);
            Path resolved = rel.isAbsolute() ? rel.normalize() : dir.resolve(rel).normalize();
            ensureTrusted(resolved, field);
            return resolved;
        } catch (InvalidPathException e) {
            throw bad("Invalid " + field + ": " + relative);
        }
    }

    private void ensureTrusted(Path path, String what) {
        if (!isWithinTrusted(path)) {
            throw bad(what + " must be inside the trusted resource directory (" + trustedRoot + ")");
        }
    }

    /** True when {@code child} (lexically and, if it exists, after symlink resolution) is inside {@code parent}. */
    static boolean isInside(Path parent, Path child) {
        Path p = parent.toAbsolutePath().normalize();
        Path c = child.toAbsolutePath().normalize();
        if (!c.startsWith(p)) return false;
        try {
            if (Files.exists(c) && Files.exists(p)) {
                return c.toRealPath().startsWith(p.toRealPath());
            }
        } catch (IOException e) {
            return false;
        }
        return true;
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
