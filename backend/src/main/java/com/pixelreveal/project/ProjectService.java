package com.pixelreveal.project;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.preset.PresetService;
import com.pixelreveal.project.model.ProjectModels;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.storage.StorageService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

@Service
public class ProjectService {
    private final StorageService storage;
    private final LocalizationService localization;
    private final PresetService presets;
    private final com.pixelreveal.image.ImageProcessingService images;

    public ProjectService(StorageService storage, LocalizationService localization, PresetService presets,
                          com.pixelreveal.image.ImageProcessingService images) {
        this.storage = storage;
        this.localization = localization;
        this.presets = presets;
        this.images = images;
    }

    public Project create(CreateProjectRequest req) {
        Project project = new Project();
        project.id = Ids.newId();
        project.name = req.name == null || req.name.isBlank() ? "Untitled Project" : req.name;
        project.createdAt = Instant.now();
        project.updatedAt = project.createdAt;
        project.channelProfileId = req.channelProfileId;
        if (req.languages != null && !req.languages.isEmpty()) {
            project.outputLanguages = new ArrayList<>(req.languages);
        }
        for (String lang : project.outputLanguages) {
            LocalizedContent lc = new LocalizedContent();
            lc.title = localization.msg(lang, "quiz.guessAnimal");
            lc.subtitle = localization.msg(lang, "quiz.canYouGuess");
            lc.engagementMessage = localization.msg(lang, "engage.likeIfRight");
            lc.description = lang.startsWith("pt")
                    ? "Veja a imagem misteriosa ganhar vida, uma cor de cada vez."
                    : "Watch the mystery image come to life, one color at a time.";
            project.localized.put(lang, lc);
        }
        Challenge challenge = newChallenge("Challenge 1", 0);
        applyLocalizedDefaults(challenge);
        project.challenges.add(challenge);
        if (req.presetId != null) {
            presets.applyPreset(project, req.presetId);
            project.presetId = req.presetId;
        }
        save(project);
        return project;
    }

    public List<Project> list() {
        List<Project> list = new ArrayList<>();
        try (Stream<Path> paths = Files.list(storage.projectsDir())) {
            paths.filter(Files::isDirectory).forEach(dir -> {
                Path json = dir.resolve("project.json");
                if (Files.exists(json)) {
                    try { list.add(storage.readJson(json, Project.class)); }
                    catch (Exception ignored) {}
                }
            });
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to list projects");
        }
        list.sort(Comparator.comparing((Project p) -> p.updatedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return list;
    }

    public Project get(String id) {
        Path path = storage.projectJson(id);
        if (!Files.exists(path)) throw new ApiException(HttpStatus.NOT_FOUND, "Project not found");
        try {
            return storage.readJson(path, Project.class);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read project");
        }
    }

    public Project save(Project project) {
        Object lock = lockFor(project.id);
        synchronized (lock) {
            project.updatedAt = Instant.now();
            try {
                Files.createDirectories(storage.projectAssets(project.id));
                storage.writeAtomicJson(storage.projectJson(project.id), project);
                return project;
            } catch (IOException e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Failed to save project: " + e.getMessage());
            }
        }
    }

    /** Reload + merge export history safely under the project lock (parallel EN/PT renders). */
    public Project appendExportRecord(String projectId, ExportRecord record) {
        Object lock = lockFor(projectId);
        synchronized (lock) {
            Project project = get(projectId);
            if (project.exportHistory == null) {
                project.exportHistory = new java.util.ArrayList<>();
            }
            project.exportHistory.add(record);
            project.updatedAt = Instant.now();
            try {
                Files.createDirectories(storage.projectAssets(project.id));
                storage.writeAtomicJson(storage.projectJson(project.id), project);
                return project;
            } catch (IOException e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Failed to save project: " + e.getMessage());
            }
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, Object> projectLocks =
            new java.util.concurrent.ConcurrentHashMap<>();

    private Object lockFor(String projectId) {
        return projectLocks.computeIfAbsent(projectId, id -> new Object());
    }

    public Project update(String id, Project patch) {
        Project existing = get(id);
        patch.id = existing.id;
        patch.createdAt = existing.createdAt;
        if (patch.name == null) patch.name = existing.name;
        return save(patch);
    }

    public Project duplicate(String id) {
        Project src = get(id);
        Project copy = src;
        try {
            // deep copy via JSON
            String json = new com.fasterxml.jackson.databind.ObjectMapper()
                    .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                    .writeValueAsString(src);
            copy = new com.fasterxml.jackson.databind.ObjectMapper()
                    .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                    .readValue(json, Project.class);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Duplicate failed");
        }
        String oldId = copy.id;
        copy.id = Ids.newId();
        copy.name = src.name + " Copy";
        copy.createdAt = Instant.now();
        copy.updatedAt = copy.createdAt;
        copy.exportHistory = new ArrayList<>();
        save(copy);
        try {
            Path srcAssets = storage.projectAssets(oldId);
            Path dstAssets = storage.projectAssets(copy.id);
            if (Files.exists(srcAssets)) {
                try (Stream<Path> walk = Files.walk(srcAssets)) {
                    walk.filter(Files::isRegularFile).forEach(file -> {
                        try {
                            Path rel = srcAssets.relativize(file);
                            Path target = dstAssets.resolve(rel);
                            Files.createDirectories(target.getParent());
                            Files.copy(file, target);
                        } catch (IOException ignored) {}
                    });
                }
            }
        } catch (IOException ignored) {}
        return copy;
    }

    public void delete(String id) {
        try {
            storage.deleteRecursive(storage.projectDir(id));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to delete project");
        }
    }

    public Project rename(String id, String name) {
        Project p = get(id);
        p.name = name;
        return save(p);
    }

    public Challenge addChallenge(String projectId, String name) {
        Project p = get(projectId);
        Challenge c = newChallenge(name == null ? "Challenge " + (p.challenges.size() + 1) : name, p.challenges.size());
        applyLocalizedDefaults(c);
        p.challenges.add(c);
        save(p);
        return c;
    }

    public Project reorderChallenges(String projectId, List<String> challengeIds) {
        Project p = get(projectId);
        List<Challenge> reordered = new ArrayList<>();
        for (String id : challengeIds) {
            p.challenges.stream().filter(c -> c.id.equals(id)).findFirst().ifPresent(reordered::add);
        }
        for (int i = 0; i < reordered.size(); i++) reordered.get(i).orderIndex = i;
        p.challenges = reordered;
        return save(p);
    }

    public Challenge duplicateChallenge(String projectId, String challengeId) {
        Project p = get(projectId);
        Challenge src = p.challenges.stream().filter(c -> c.id.equals(challengeId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Challenge not found"));
        try {
            String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(src);
            Challenge copy = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Challenge.class);
            copy.id = Ids.newId();
            copy.name = src.name + " Copy";
            copy.orderIndex = p.challenges.size();
            p.challenges.add(copy);
            save(p);
            return copy;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to duplicate challenge");
        }
    }

    public void removeChallenge(String projectId, String challengeId) {
        Project p = get(projectId);
        if (p.challenges.size() <= 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "At least one challenge is required");
        }
        p.challenges.removeIf(c -> c.id.equals(challengeId));
        save(p);
    }

    public Project uploadImage(String projectId, String challengeId, MultipartFile file) {
        validateImage(file);
        Project p = get(projectId);
        Challenge challenge = findChallenge(p, challengeId);
        String assetId = Ids.newId();
        String filename = storage.sanitizeFilename(file.getOriginalFilename());
        if (!filename.contains(".")) filename = filename + ".png";
        Path dest = storage.projectAssets(projectId).resolve(assetId + "-" + filename);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, dest);
            BufferedImage image = images.readImage(Files.newInputStream(dest));
            Color paper = worksheetPaper(p);
            var result = images.generatePixelArt(image, challenge.gridWidth, challenge.gridHeight, challenge.maxColors, paper);
            challenge.imageAssetId = assetId;
            challenge.grid = result.grid();
            challenge.palette = result.palette();
            challenge.artPlacement = result.placement();
            // mystery: boost priority for rarer/detail colors (later paint)
            for (PaletteColor pc : challenge.palette.colors) {
                pc.priority = pc.cellCount; // larger groups earlier by default via sequence; lower cell count -> later if we invert later
            }
            images.savePng(images.renderGridPreview(challenge.grid, challenge.palette, false, true, 24),
                    storage.projectAssets(projectId).resolve(assetId + "-preview-numbered.png"));
            images.savePng(images.renderGridPreview(challenge.grid, challenge.palette, true, false, 24),
                    storage.projectAssets(projectId).resolve(assetId + "-preview-colored.png"));
            return save(p);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Failed to process image: " + e.getMessage());
        }
    }

    public Project processGrid(String projectId, String challengeId, int width, int height, int maxColors) {
        Project p = get(projectId);
        Challenge challenge = findChallenge(p, challengeId);
        if (challenge.imageAssetId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Upload an image first");
        }
        Path imagePath = findAsset(projectId, challenge.imageAssetId);
        try {
            BufferedImage image = images.readImage(Files.newInputStream(imagePath));
            challenge.gridWidth = width;
            challenge.gridHeight = height;
            challenge.maxColors = maxColors;
            var result = images.generatePixelArt(image, width, height, maxColors, worksheetPaper(p),
                    challenge.contentMarginCells != null ? challenge.contentMarginCells : com.pixelreveal.image.ImageProcessingService.CONTENT_MARGIN_CELLS);
            challenge.grid = result.grid();
            challenge.palette = result.palette();
            challenge.artPlacement = result.placement();
            return save(p);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to reprocess image");
        }
    }

    public Project updatePixel(String projectId, String challengeId, int row, int col, String colorId) {
        Project p = get(projectId);
        Challenge challenge = findChallenge(p, challengeId);
        PaletteColor pc = challenge.palette.colors.stream().filter(c -> c.id.equals(colorId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Unknown color"));
        for (PixelCell cell : challenge.grid.cells) {
            if (cell.row == row && cell.col == col) {
                // recount
                if (cell.paintable && cell.colorId != null) {
                    challenge.palette.colors.stream().filter(c -> c.id.equals(cell.colorId)).findFirst()
                            .ifPresent(c -> c.cellCount = Math.max(0, c.cellCount - 1));
                }
                cell.paintable = true;
                cell.colorId = pc.id;
                cell.colorNumber = pc.number;
                cell.finalColor = pc.hex;
                pc.cellCount++;
            }
        }
        return save(p);
    }

    public Path exportZip(String projectId) {
        Project p = get(projectId);
        Path zip = storage.tempDir().resolve(p.id + "-export.zip");
        try {
            storage.zipDirectory(storage.projectDir(projectId), zip);
            return zip;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Export failed");
        }
    }

    public Project importZip(MultipartFile file) {
        Path temp = storage.tempDir().resolve(Ids.newId());
        try {
            storage.unzipSafely(file.getInputStream(), temp);
            Path json = temp.resolve("project.json");
            if (!Files.exists(json)) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid project package");
            Project project = storage.readJson(json, Project.class);
            project.id = Ids.newId();
            project.createdAt = Instant.now();
            project.updatedAt = project.createdAt;
            save(project);
            Path assets = temp.resolve("assets");
            if (Files.exists(assets)) {
                try (Stream<Path> walk = Files.walk(assets)) {
                    walk.filter(Files::isRegularFile).forEach(f -> {
                        try {
                            Path target = storage.projectAssets(project.id).resolve(assets.relativize(f));
                            Files.createDirectories(target.getParent());
                            Files.copy(f, target);
                        } catch (IOException ignored) {}
                    });
                }
            }
            storage.deleteRecursive(temp);
            return project;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Import failed: " + e.getMessage());
        }
    }

    public Path findAsset(String projectId, String assetId) {
        try (Stream<Path> files = Files.list(storage.projectAssets(projectId))) {
            return files.filter(f -> f.getFileName().toString().startsWith(assetId))
                    .findFirst()
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Asset not found"));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Asset not found");
        }
    }

    /** The uploaded/imported illustration itself (not the generated {@code -preview-} images sharing its id). */
    public java.util.Optional<Path> findOriginalImage(String projectId, String assetId) {
        if (assetId == null || assetId.isBlank()) return java.util.Optional.empty();
        Path dir = storage.projectAssets(projectId);
        if (!Files.isDirectory(dir)) return java.util.Optional.empty();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> {
                        String n = f.getFileName().toString();
                        return n.startsWith(assetId + "-") && !n.startsWith(assetId + "-preview-");
                    })
                    .sorted()
                    .findFirst();
        } catch (IOException e) {
            return java.util.Optional.empty();
        }
    }

    private Challenge findChallenge(Project p, String challengeId) {
        return p.challenges.stream().filter(c -> c.id.equals(challengeId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Challenge not found"));
    }

    private Challenge newChallenge(String name, int order) {
        Challenge c = new Challenge();
        c.id = Ids.newId();
        c.name = name;
        c.orderIndex = order;
        c.quiz.enabled = true;
        QuizClue clue1 = new QuizClue();
        clue1.id = Ids.newId();
        clue1.afterColorsCompleted = 2;
        clue1.text.put("en-US", localization.msg("en-US", "quiz.anyGuesses"));
        clue1.text.put("pt-BR", localization.msg("pt-BR", "quiz.anyGuesses"));
        QuizClue clue2 = new QuizClue();
        clue2.id = Ids.newId();
        clue2.afterColorsCompleted = 4;
        clue2.text.put("en-US", localization.msg("en-US", "quiz.anotherClue"));
        clue2.text.put("pt-BR", localization.msg("pt-BR", "quiz.anotherClue"));
        c.quiz.clues.add(clue1);
        c.quiz.clues.add(clue2);
        return c;
    }

    private void applyLocalizedDefaults(Challenge c) {
        for (String lang : List.of("en-US", "pt-BR")) {
            LocalizedChallengeContent lc = new LocalizedChallengeContent();
            lc.question = localization.msg(lang, "quiz.guessAnimal");
            lc.answer = localization.msg(lang, "sample.dinosaur.answer");
            lc.characterName = localization.msg(lang, "sample.dinosaur.name");
            lc.congratulations = localization.msg(lang, "celebrate.greatJob");
            lc.countdownMessage = localization.msg(lang, "quiz.lastChance");
            lc.clueTexts = List.of(
                    localization.msg(lang, "quiz.anyGuesses"),
                    localization.msg(lang, "quiz.anotherClue")
            );
            c.localized.put(lang, lc);
        }
    }

    /** Worksheet paper used for empty board margins (white / project uncolored color). */
    private Color worksheetPaper(Project project) {
        String hex = project != null && project.video != null ? project.video.uncoloredBackground : null;
        if (hex == null || hex.isBlank()) {
            return Color.WHITE;
        }
        try {
            String value = hex.startsWith("#") ? hex : "#" + hex;
            if (value.length() >= 7) {
                return Color.decode(value.substring(0, 7));
            }
            return Color.decode(value);
        } catch (Exception e) {
            return Color.WHITE;
        }
    }

    private void validateImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Image file required");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (!(name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".webp"))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Supported formats: PNG, JPG, JPEG, WebP");
        }
        try (InputStream in = file.getInputStream()) {
            byte[] header = in.readNBytes(12);
            if (!isImageSignature(header)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "File signature is not a valid image");
            }
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unable to read uploaded file");
        }
    }

    private boolean isImageSignature(byte[] h) {
        if (h.length < 4) return false;
        // PNG
        if (h[0] == (byte) 0x89 && h[1] == 0x50 && h[2] == 0x4E && h[3] == 0x47) return true;
        // JPEG
        if (h[0] == (byte) 0xFF && h[1] == (byte) 0xD8) return true;
        // WebP: RIFF....WEBP
        if (h.length >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') return true;
        return false;
    }
}
