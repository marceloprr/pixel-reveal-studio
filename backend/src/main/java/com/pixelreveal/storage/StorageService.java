package com.pixelreveal.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import jakarta.annotation.PostConstruct;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

@Service
public class StorageService {
    private final Path root;
    private final ObjectMapper mapper;

    public StorageService(AppProperties props, ObjectMapper mapper) {
        this.root = Path.of(props.storage().root()).toAbsolutePath().normalize();
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() throws IOException {
        Files.createDirectories(projectsDir());
        Files.createDirectories(profilesDir());
        Files.createDirectories(presetsDir());
        Files.createDirectories(rendersDir());
        Files.createDirectories(tempDir());
        Files.createDirectories(assetsDir());
        Files.createDirectories(batchesDir());
    }

    public Path root() { return root; }
    public Path projectsDir() { return root.resolve("projects"); }
    public Path profilesDir() { return root.resolve("profiles"); }
    public Path presetsDir() { return root.resolve("presets"); }
    public Path rendersDir() { return root.resolve("renders"); }
    public Path tempDir() { return root.resolve("tmp"); }
    public Path assetsDir() { return root.resolve("assets"); }
    public Path batchesDir() { return root.resolve("batches"); }

    public Path projectDir(String projectId) {
        return safeResolve(projectsDir(), projectId);
    }

    public Path projectJson(String projectId) {
        return projectDir(projectId).resolve("project.json");
    }

    public Path projectAssets(String projectId) {
        return projectDir(projectId).resolve("assets");
    }

    public Path safeResolve(Path base, String name) {
        if (name == null || name.isBlank() || name.contains("..") || name.contains("/") || name.contains("\\")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid path segment");
        }
        Path resolved = base.resolve(name).normalize();
        if (!resolved.startsWith(base)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Path traversal denied");
        }
        return resolved;
    }

    public void writeAtomicJson(Path target, Object value) throws IOException {
        Files.createDirectories(target.getParent());
        // Unique temp name — concurrent saves must not share project.json.tmp on Windows.
        Path tmp = target.resolveSibling(target.getFileName() + "." + java.util.UUID.randomUUID() + ".tmp");
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), value);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public <T> T readJson(Path path, Class<T> type) throws IOException {
        return mapper.readValue(path.toFile(), type);
    }

    public void deleteRecursive(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        }
    }

    public void zipDirectory(Path sourceDir, Path zipFile) throws IOException {
        Files.createDirectories(zipFile.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile));
             Stream<Path> walk = Files.walk(sourceDir)) {
            List<Path> files = walk.filter(Files::isRegularFile).toList();
            for (Path file : files) {
                String entryName = sourceDir.relativize(file).toString().replace('\\', '/');
                zos.putNextEntry(new ZipEntry(entryName));
                Files.copy(file, zos);
                zos.closeEntry();
            }
        }
    }

    public void unzipSafely(InputStream in, Path targetDir) throws IOException {
        Files.createDirectories(targetDir);
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path out = targetDir.resolve(entry.getName()).normalize();
                if (!out.startsWith(targetDir)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Unsafe ZIP entry");
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(zis, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    public String sanitizeFilename(String name) {
        if (name == null || name.isBlank()) return "file";
        String cleaned = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }
}
