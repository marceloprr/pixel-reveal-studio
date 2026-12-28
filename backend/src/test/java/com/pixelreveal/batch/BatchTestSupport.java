package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.image.MedianCutQuantizer;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.preset.PresetService;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.storage.StorageService;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Wires real (non-Spring) services against temp directories. */
final class BatchTestSupport {
    static final Path REAL_MANIFEST = Path.of("..", "res", "pixel-reveal-batch.json").toAbsolutePath().normalize();

    final Path storageRoot;
    final Path resRoot;
    final AppProperties props;
    final ObjectMapper mapper;
    final StorageService storage;
    final ChannelProfileService profiles;
    final LocalizationService localization = new LocalizationService();
    final ImageProcessingService images;
    final ProjectService projects;
    final BatchPathService paths;
    final BatchConfigResolver resolver;

    BatchTestSupport(Path tempRoot) throws IOException {
        this(tempRoot.resolve("data"), tempRoot.resolve("res"));
    }

    BatchTestSupport(Path storageRoot, Path resRoot) throws IOException {
        this.storageRoot = storageRoot;
        this.resRoot = resRoot;
        Files.createDirectories(resRoot);
        this.props = new AppProperties(
                new AppProperties.Storage(storageRoot.toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString()));
        this.mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.storage = new StorageService(props, mapper);
        storage.init();
        this.profiles = new ChannelProfileService(storage, localization);
        profiles.seed();
        this.images = new ImageProcessingService(props, new MedianCutQuantizer());
        PresetService presets = new PresetService(storage);
        this.projects = new ProjectService(storage, localization, presets, images);
        this.paths = new BatchPathService(props);
        this.resolver = new BatchConfigResolver(mapper, paths, props, profiles);
    }

    /** Copy the real manifest into {@code resRoot} (or a subdir) and generate a cartoon PNG per imagePath. */
    Path installRealManifest(String subDir) throws IOException {
        Path dir = subDir == null ? resRoot : resRoot.resolve(subDir);
        Files.createDirectories(dir);
        Path manifest = dir.resolve("pixel-reveal-batch.json");
        Files.copy(REAL_MANIFEST, manifest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        JsonNode root = mapper.readTree(manifest.toFile());
        int i = 0;
        for (JsonNode project : root.get("projects")) {
            writeArt(dir.resolve(project.get("imagePath").asText()), 600, 900, i++);
        }
        copyNarrationLibrary(dir);
        return manifest;
    }

    static final Path REAL_NARRATION = Path.of("..", "res", "audio", "narration").toAbsolutePath().normalize();

    /** Copy the extracted narration WAVs and phrase maps (not the masters) to {@code <resDir>/audio/narration}. */
    static void copyNarrationLibrary(Path resDir) throws IOException {
        Path target = resDir.resolve("audio").resolve("narration");
        try (var files = Files.walk(REAL_NARRATION)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".wav") || p.toString().endsWith(".json")).toList()) {
                Path out = target.resolve(REAL_NARRATION.relativize(f).toString());
                Files.createDirectories(out.getParent());
                Files.copy(f, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    Path writeManifest(String name, ObjectNode root) throws IOException {
        Path file = resRoot.resolve(name);
        mapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), root);
        return file;
    }

    ObjectNode realManifestTree() throws IOException {
        return (ObjectNode) mapper.readTree(REAL_MANIFEST.toFile());
    }

    /** Portrait cartoon-ish art on a white page so the pixel grid has several colors. */
    static void writeArt(Path file, int w, int h, int seed) throws IOException {
        Files.createDirectories(file.getParent());
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        Color[] palette = {
                new Color(0xE5, 0x39, 0x35), new Color(0xFB, 0xC0, 0x2D), new Color(0x43, 0xA0, 0x47),
                new Color(0x1E, 0x88, 0xE5), new Color(0x8E, 0x24, 0xAA), new Color(0xFF, 0x70, 0x43),
                new Color(0x00, 0x89, 0x7B), new Color(0x6D, 0x4C, 0x41)};
        for (int i = 0; i < 8; i++) {
            g.setColor(palette[(i + seed) % palette.length]);
            g.fillOval(w / 8 + (i % 3) * w / 4, h / 8 + (i / 3) * h / 4, w / 3, h / 5);
        }
        g.setColor(Color.BLACK);
        g.setStroke(new java.awt.BasicStroke(8));
        g.drawOval(w / 6, h / 6, w * 2 / 3, h * 2 / 3);
        g.dispose();
        ImageIO.write(img, "PNG", file.toFile());
    }
}
