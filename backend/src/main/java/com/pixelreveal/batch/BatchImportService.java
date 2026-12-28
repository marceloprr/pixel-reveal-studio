package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.pixelreveal.audio.AudioAssetManager;
import com.pixelreveal.audio.ManifestAudioPlanner;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedBatchProject;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedManifest;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.narration.NarrationAssetService;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.rendering.OriginalArtworkService;
import org.springframework.beans.factory.annotation.Autowired;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.project.model.ProjectModels.QuizClue;
import com.pixelreveal.storage.StorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Validate / preview a batch manifest and import its projects (image → pixel grid → saved project +
 * artifacts in the output directory). Rendering is delegated to {@link BatchRenderService}.
 */
@Service
public class BatchImportService {
    private static final Logger log = LoggerFactory.getLogger(BatchImportService.class);
    private static final Pattern UPLOAD_ID = Pattern.compile("^[0-9a-fA-F-]{36}$");
    public static final String PROCESSED_ARTWORK = "processed-artwork.png";

    public enum DuplicatePolicy {
        SKIP, UPDATE, DUPLICATE;

        @com.fasterxml.jackson.annotation.JsonCreator
        public static DuplicatePolicy parse(String value) {
            if (value == null || value.isBlank()) return SKIP;
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "duplicatePolicy must be SKIP, UPDATE or DUPLICATE");
            }
        }
    }

    // ---------------------------------------------------------------- DTOs

    /** Exactly one of manifestPath / uploadId / bytes. */
    public record ManifestSource(String manifestPath, String uploadId, byte[] bytes) {
        public static ManifestSource path(String p) { return new ManifestSource(p, null, null); }
        public static ManifestSource upload(String id) { return new ManifestSource(null, id, null); }
        public static ManifestSource bytes(byte[] b) { return new ManifestSource(null, null, b); }
    }

    public static class BatchPreview {
        public boolean valid;
        public String name;
        public String manifestPath;
        public String uploadId;
        public int schemaVersion;
        public String manifestType;
        public String trustedRoot;
        public int characterCount;
        public List<String> languages = new ArrayList<>();
        public List<String> difficulties = new ArrayList<>();
        public int totalVideos;
        public String outputDirectory;
        public String soundtrackPath;
        public boolean soundtrackEnabled;
        public boolean soundtrackExists;
        public String audioProvider = "local";
        public boolean audioGenerationEnabled;
        public String audioGenerationMode = "local-only";
        public boolean elevenLabsConfigured;
        public AudioAssetManager.AudioReadinessReport audioReadiness;
        public List<PlannedVideo> plannedVideos = new ArrayList<>();
        public List<String> errors = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
        public List<PreviewProject> projects = new ArrayList<>();
    }

    public static class PlannedVideo {
        public String projectId;
        public String projectName;
        public String characterName;
        public String language;
        public String difficulty;
        public String imagePath;
        public boolean imageReadable;
        public String expectedFilename;
        public String videoOutputDirectory;
        public boolean outputExists;
        public Integer durationSeconds;
        public String audioStatus = "READY";
        public int missingAudioCount;
        public List<String> missingAudioLabels = new ArrayList<>();
        public boolean valid;
        public List<String> errors = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    public record ManifestSummary(String filename, String path, String name, int projectCount, java.time.Instant modifiedAt) {}

    public static class RunBatchRequest {
        public String manifestPath;
        public String uploadId;
        public boolean skipUnchanged = true;
        public boolean generateMissingAudio;
        public boolean confirmPaidAudio;
        public String videoOutputRoot;
        public List<String> projectIds;
        public List<String> languages;
    }

    public static class RunBatchResult {
        public boolean started;
        public boolean requiresConfirmation;
        public String message;
        public AudioAssetManager.AudioReadinessReport audioReadiness;
        public AudioAssetManager.GenerationResult audioGeneration;
        public BatchJobState batch;
        public List<String> errors = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    public static class PreviewProject {
        public String id;
        public String name;
        public String imagePath;
        public boolean imageReadable;
        public int imageWidth;
        public int imageHeight;
        public String outputDirectory;
        public List<String> languages = new ArrayList<>();
        public boolean valid;
        public Integer gridColumns;
        public Integer gridRows;
        public Integer maxColors;
        public Integer durationSeconds;
        public boolean alreadyImported;
        public String difficulty;
        public String revealMode;
        public List<Integer> clueMilestonesPercent;
        public String finalRevealTransition;
        public String narrationSource;
        public String narrationMaster;
        public List<PreviewOutput> outputs = new ArrayList<>();
        public List<String> errors = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    public static class PreviewOutput {
        public String language;
        public String videoFile;
        public boolean exists;
    }

    public static class ImportRequest {
        public String manifestPath;
        public String uploadId;
        public List<String> projectIds;
        public List<String> languages;
        public DuplicatePolicy duplicatePolicy = DuplicatePolicy.SKIP;
        public boolean startRender;
        public OverwritePolicy overwritePolicy;
        /**
         * Centralized MP4 root (CLI default: {@code <project-root>/videos}).
         * When set, videos are written under this root using each project's {@code outputDirectory}
         * relative path; non-video artifacts stay under the trusted resource tree.
         */
        public String videoOutputRoot;
    }

    public static class ImportedProject {
        public String externalId;
        public String projectId;
        public String name;
        /** CREATED, UPDATED, DUPLICATED, SKIPPED (kept existing project) or FAILED. */
        public String action;
        public String outputDirectory;
        public String processedArtwork;
        public int colors;
        public List<String> languages = new ArrayList<>();
        public List<String> errors = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    public static class BatchImportResult {
        public String batchId;
        public String name;
        public boolean renderStarted;
        public List<String> errors = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
        public List<ImportedProject> projects = new ArrayList<>();
        public BatchJobState batch;
    }

    // ---------------------------------------------------------------- wiring

    private final BatchConfigResolver resolver;
    private final BatchPathService paths;
    private final ProjectService projects;
    private final ImageProcessingService images;
    private final StorageService storage;
    private final BatchRenderService renders;
    private final NarrationAssetService narrationAssets;
    private final OriginalArtworkService originals;
    private final ManifestAudioPlanner audioPlanner;

    public BatchImportService(BatchConfigResolver resolver, BatchPathService paths, ProjectService projects,
                              ImageProcessingService images, StorageService storage, BatchRenderService renders) {
        this(resolver, paths, projects, images, storage, renders, null, null, null);
    }

    public BatchImportService(BatchConfigResolver resolver, BatchPathService paths, ProjectService projects,
                              ImageProcessingService images, StorageService storage, BatchRenderService renders,
                              NarrationAssetService narrationAssets, OriginalArtworkService originals) {
        this(resolver, paths, projects, images, storage, renders, narrationAssets, originals, null);
    }

    @Autowired
    public BatchImportService(BatchConfigResolver resolver, BatchPathService paths, ProjectService projects,
                              ImageProcessingService images, StorageService storage, BatchRenderService renders,
                              NarrationAssetService narrationAssets, OriginalArtworkService originals,
                              @Autowired(required = false) ManifestAudioPlanner audioPlanner) {
        this.resolver = resolver;
        this.paths = paths;
        this.projects = projects;
        this.images = images;
        this.storage = storage;
        this.renders = renders;
        this.narrationAssets = narrationAssets;
        this.originals = originals;
        this.audioPlanner = audioPlanner;
    }

    private record Loaded(ResolvedManifest manifest, Path manifestFile, String uploadId) {}

    // ---------------------------------------------------------------- validate / preview

    public BatchPreview validate(ManifestSource source) {
        return preview(source);
    }

    public BatchPreview preview(ManifestSource source) {
        Loaded loaded = load(source);
        ResolvedManifest m = loaded.manifest();
        BatchPreview out = new BatchPreview();
        out.valid = m.valid() && !m.projects.isEmpty() && m.projects.stream().allMatch(ResolvedBatchProject::valid);
        out.name = m.name;
        out.schemaVersion = m.schemaVersion;
        out.manifestType = m.manifestType;
        out.manifestPath = loaded.manifestFile() == null ? null : loaded.manifestFile().toString();
        out.uploadId = loaded.uploadId();
        out.trustedRoot = paths.trustedRoot().toString();
        out.outputDirectory = paths.defaultVideoRoot().toString();
        out.errors.addAll(m.errors);
        out.warnings.addAll(m.warnings);

        ManifestAudioPlanner.ManifestPlan audioPlan = audioPlanner == null ? null : audioPlanner.plan(m);
        if (audioPlan != null) {
            out.audioReadiness = audioPlan.report();
            out.audioProvider = audioPlan.report().provider;
            out.audioGenerationEnabled = !"local-only".equalsIgnoreCase(audioPlan.report().mode);
            out.audioGenerationMode = audioPlan.report().mode;
            out.elevenLabsConfigured = audioPlan.report().apiKeyConfigured;
        }

        Set<String> charKeys = new LinkedHashSet<>();
        Set<String> allLangs = new LinkedHashSet<>();
        Set<String> allDiffs = new LinkedHashSet<>();
        Path defaultVideoRoot = paths.defaultVideoRoot();

        for (ResolvedBatchProject rp : m.projects) {
            PreviewProject pp = new PreviewProject();
            pp.id = rp.id;
            pp.name = rp.name;
            pp.imagePath = rp.config == null ? null : rp.config.imagePath;
            pp.imageReadable = rp.imagePath != null && rp.imageWidth > 0;
            pp.imageWidth = rp.imageWidth;
            pp.imageHeight = rp.imageHeight;
            pp.outputDirectory = rp.outputDirectory == null ? null : rp.outputDirectory.toString();
            pp.languages = new ArrayList<>(rp.languages);
            pp.valid = rp.valid();
            allLangs.addAll(rp.languages);
            String charKey = characterKeyOf(rp);
            if (charKey != null) charKeys.add(charKey);
            if (rp.config != null && rp.config.imageProcessing != null) {
                pp.maxColors = rp.config.imageProcessing.maxColors;
                if (rp.config.imageProcessing.grid != null) {
                    pp.gridColumns = rp.config.imageProcessing.grid.columns;
                    pp.gridRows = rp.config.imageProcessing.grid.rows;
                }
            }
            if (rp.config != null && rp.config.video != null) pp.durationSeconds = rp.config.video.durationSeconds;
            if (rp.project != null && !rp.project.challenges.isEmpty()) {
                Challenge ch = rp.project.challenges.getFirst();
                if (pp.durationSeconds == null && rp.project.video != null) pp.durationSeconds = rp.project.video.durationSeconds;
                pp.difficulty = ch.difficulty == null ? null : ch.difficulty.name();
                if (pp.difficulty != null) allDiffs.add(pp.difficulty);
                pp.revealMode = ch.revealMode == null ? null : ch.revealMode.name();
                pp.clueMilestonesPercent = ch.quiz.clueMilestonesPercent;
                pp.finalRevealTransition = ch.finalReveal == null ? null : ch.finalReveal.transition.name();
                pp.narrationSource = ch.audio.narrationEnabled ? ch.audio.narrationSource : null;
                pp.narrationMaster = ch.audio.narrationMasterFile;
                if (out.soundtrackPath == null && ch.audio != null) {
                    out.soundtrackEnabled = ch.audio.backgroundMusicFile != null && !ch.audio.backgroundMusicFile.isBlank()
                            && ch.audio.backgroundMusicVolume > 0;
                    out.soundtrackPath = ch.audio.backgroundMusicFile;
                    out.soundtrackExists = ch.audio.backgroundMusicFile != null
                            && Files.isRegularFile(Path.of(ch.audio.backgroundMusicFile));
                }
            }
            pp.alreadyImported = rp.id != null && projectExists(rp.id);
            String relOut = relativeVideoSubdir(paths, rp);
            Path videoDir = paths.resolveVideoDirectory(defaultVideoRoot, relOut, rp.id);
            for (String lang : rp.languages) {
                PreviewOutput o = new PreviewOutput();
                o.language = lang;
                o.videoFile = rp.filenameBase.get(lang) == null ? null : rp.filenameBase.get(lang) + ".mp4";
                boolean existsInVideoRoot = o.videoFile != null && Files.exists(videoDir.resolve(o.videoFile));
                boolean existsInOutDir = o.videoFile != null && rp.outputDirectory != null
                        && Files.exists(rp.outputDirectory.resolve(o.videoFile));
                o.exists = existsInVideoRoot || existsInOutDir;
                pp.outputs.add(o);

                PlannedVideo pv = new PlannedVideo();
                pv.projectId = rp.id;
                pv.projectName = rp.name;
                pv.characterName = characterDisplayName(rp, lang);
                pv.language = lang;
                pv.difficulty = pp.difficulty != null ? pp.difficulty : "MEDIUM";
                pv.imagePath = pp.imagePath;
                pv.imageReadable = pp.imageReadable;
                pv.expectedFilename = o.videoFile != null ? o.videoFile : (rp.id + "-" + lang + ".mp4");
                pv.videoOutputDirectory = videoDir.toString();
                pv.outputExists = o.exists;
                pv.durationSeconds = pp.durationSeconds;
                pv.valid = rp.valid();
                pv.errors.addAll(rp.errors);
                pv.warnings.addAll(rp.warnings);
                if (audioPlan != null) {
                    var vs = audioPlan.perVideo().get(rp.id + "|" + lang);
                    if (vs != null) {
                        pv.audioStatus = vs.ready() ? "READY"
                                : (out.audioGenerationEnabled ? "NEEDS_GENERATION" : "MISSING_LOCAL");
                        pv.missingAudioCount = vs.missingCount() + vs.outdatedCount();
                    }
                }
                out.plannedVideos.add(pv);
            }
            pp.errors.addAll(rp.errors);
            pp.warnings.addAll(rp.warnings);
            out.projects.add(pp);
        }
        out.characterCount = charKeys.size();
        out.languages = new ArrayList<>(allLangs);
        out.difficulties = new ArrayList<>(allDiffs);
        out.totalVideos = out.plannedVideos.size();
        return out;
    }

    /** Scan the trusted resource root for valid batch manifests. */
    public List<ManifestSummary> listManifests() {
        List<ManifestSummary> out = new ArrayList<>();
        Path root = paths.trustedRoot();
        if (!Files.isDirectory(root)) return out;
        try (Stream<Path> files = Files.list(root)) {
            for (Path p : files.filter(Files::isRegularFile).toList()) {
                String name = p.getFileName().toString();
                if (!name.toLowerCase(Locale.ROOT).endsWith(".json")) continue;
                try {
                    JsonNode node = resolver.parseManifest(Files.readAllBytes(p));
                    if (!"pixel-reveal-batch".equals(node.path("manifestType").asText(""))) continue;
                    String title = node.path("name").asText(name);
                    int count = node.path("projects").isArray() ? node.path("projects").size() : 0;
                    out.add(new ManifestSummary(name, p.toAbsolutePath().normalize().toString(),
                            title, count, Files.getLastModifiedTime(p).toInstant()));
                } catch (Exception ignored) {
                    // skip non-manifest JSON files
                }
            }
        } catch (IOException e) {
            log.warn("Could not list manifests in {}: {}", root, e.getMessage());
        }
        out.sort((a, b) -> b.modifiedAt().compareTo(a.modifiedAt()));
        return out;
    }

    /** Generate missing audio assets for a manifest (requires explicit confirmation when paid requests are needed). */
    public AudioAssetManager.GenerationResult generateMissingAudio(ManifestSource source, boolean confirmPaidAudio) {
        if (audioPlanner == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Audio planner is not configured");
        }
        Loaded loaded = load(source);
        ManifestAudioPlanner.ManifestPlan plan = audioPlanner.plan(loaded.manifest());
        if (plan.report().estimatedApiRequests > 0 && !confirmPaidAudio) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Confirmation required before generating " + plan.report().estimatedApiRequests
                            + " ElevenLabs audio asset(s) (~" + plan.report().estimatedCharacters + " characters).");
        }
        return audioPlanner.generateMissing(loaded.manifest(), false, msg -> log.info("[audio] {}", msg));
    }

    /** Single-action dashboard Run Batch workflow: validate, optionally generate missing audio, import & render. */
    public RunBatchResult runBatch(RunBatchRequest req, ManifestSource source) {
        if (renders.hasActiveBatch()) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Another batch is already running. Cancel or wait for it to finish before starting a new batch.");
        }
        Loaded loaded = load(source);
        ResolvedManifest m = loaded.manifest();
        RunBatchResult out = new RunBatchResult();
        out.warnings.addAll(m.warnings);
        if (!m.valid() || m.projects.isEmpty() || m.projects.stream().anyMatch(rp -> !rp.valid())) {
            out.errors.addAll(m.errors);
            for (ResolvedBatchProject rp : m.projects) {
                for (String err : rp.errors) out.errors.add(rp.id + ": " + err);
            }
            if (out.errors.isEmpty()) out.errors.add("Manifest has no valid projects");
            out.message = "Validation failed";
            return out;
        }

        List<String> initialLogs = new ArrayList<>();
        initialLogs.add("Manifest loaded: " + (loaded.manifestFile() != null
                ? loaded.manifestFile().getFileName() : m.name));
        initialLogs.add("Validation completed (" + m.projects.size() + " project(s))");

        ManifestAudioPlanner.ManifestPlan plan = audioPlanner == null ? null : audioPlanner.plan(m);
        if (plan != null) {
            out.audioReadiness = plan.report();
            boolean shouldGenerate = req.generateMissingAudio
                    || "auto-missing".equalsIgnoreCase(plan.report().mode);
            if (shouldGenerate && plan.report().estimatedApiRequests > 0) {
                if (!req.confirmPaidAudio) {
                    out.requiresConfirmation = true;
                    out.message = "Requires confirmation to generate " + plan.report().estimatedApiRequests
                            + " audio asset(s) via ElevenLabs (~" + plan.report().estimatedCharacters + " characters).";
                    return out;
                }
                AudioAssetManager.GenerationResult summary = audioPlanner.generateMissing(m, false, initialLogs::add);
                out.audioGeneration = summary;
                initialLogs.add("Audio generation completed: " + summary.generated + " generated, "
                        + summary.reused + " reused, " + summary.failed + " failed");
                for (String err : summary.errors) {
                    out.warnings.add("Audio generation: " + err);
                }
                // Re-plan after generation so per-video statuses reflect newly generated files.
                plan = audioPlanner.plan(m);
                out.audioReadiness = plan.report();
            } else {
                initialLogs.add("Existing audio assets reused (" + plan.report().existingCount + " validated, 0 ElevenLabs calls)");
            }
        }

        // Check soundtrack log
        if (!m.projects.isEmpty() && m.projects.getFirst().project != null
                && !m.projects.getFirst().project.challenges.isEmpty()) {
            var audio = m.projects.getFirst().project.challenges.getFirst().audio;
            if (audio != null && audio.backgroundMusicFile != null && !audio.backgroundMusicFile.isBlank()
                    && Files.isRegularFile(Path.of(audio.backgroundMusicFile))) {
                initialLogs.add("Existing soundtrack reused: " + Path.of(audio.backgroundMusicFile).getFileName());
            }
        }

        ImportRequest importReq = new ImportRequest();
        importReq.manifestPath = req.manifestPath;
        importReq.uploadId = req.uploadId;
        importReq.projectIds = req.projectIds;
        importReq.languages = req.languages;
        importReq.duplicatePolicy = DuplicatePolicy.UPDATE;
        importReq.overwritePolicy = req.skipUnchanged ? OverwritePolicy.SKIP : OverwritePolicy.OVERWRITE;
        importReq.videoOutputRoot = (req.videoOutputRoot != null && !req.videoOutputRoot.isBlank())
                ? req.videoOutputRoot : paths.defaultVideoRoot().toString();
        importReq.startRender = true;

        BatchImportResult imported = importBatchInternal(importReq, loaded, plan, initialLogs);
        out.started = imported.renderStarted;
        out.batch = imported.batch;
        out.errors.addAll(imported.errors);
        out.warnings.addAll(imported.warnings);
        out.message = out.started ? "Batch started" : "Batch could not start";
        return out;
    }

    private static String characterKeyOf(ResolvedBatchProject rp) {
        if (rp.project != null && !rp.project.challenges.isEmpty()) {
            String key = rp.project.challenges.getFirst().audio.narrationProjectKey;
            if (key != null && !key.isBlank()) return key.toLowerCase(Locale.ROOT);
        }
        if (rp.id != null) {
            int dash = rp.id.indexOf('-');
            return (dash > 0 ? rp.id.substring(0, dash) : rp.id).toLowerCase(Locale.ROOT);
        }
        return rp.name;
    }

    private static String characterDisplayName(ResolvedBatchProject rp, String lang) {
        if (rp.project != null && !rp.project.challenges.isEmpty()) {
            var lc = rp.project.challenges.getFirst().localized.get(lang);
            if (lc != null && lc.answer != null && !lc.answer.isBlank()) return lc.answer;
        }
        return rp.name != null ? rp.name : rp.id;
    }

    /** Store uploaded manifest bytes so a later /import can reference them by id. */
    public String storeUpload(byte[] bytes) {
        resolver.parseManifest(bytes); // reject non-JSON early
        String id = Ids.newId();
        Path dir = uploadsDir().resolve(id);
        try {
            Files.createDirectories(dir);
            Files.write(dir.resolve("manifest.json"), bytes);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot store uploaded manifest: " + e.getMessage());
        }
        return id;
    }

    // ---------------------------------------------------------------- import

    public BatchImportResult importBatch(ImportRequest req, ManifestSource source) {
        Loaded loaded = load(source);
        ManifestAudioPlanner.ManifestPlan plan = audioPlanner == null ? null : audioPlanner.plan(loaded.manifest());
        return importBatchInternal(req, loaded, plan, List.of());
    }

    private BatchImportResult importBatchInternal(ImportRequest req, Loaded loaded,
                                                  ManifestAudioPlanner.ManifestPlan plan,
                                                  List<String> initialLogs) {
        ResolvedManifest m = loaded.manifest();
        if (!m.valid()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Manifest has blocking errors: " + String.join("; ", m.errors));
        }
        DuplicatePolicy policy = req.duplicatePolicy == null ? DuplicatePolicy.SKIP : req.duplicatePolicy;

        List<ResolvedBatchProject> selected = new ArrayList<>();
        if (req.projectIds == null || req.projectIds.isEmpty()) {
            selected.addAll(m.projects);
        } else {
            for (String id : req.projectIds) {
                ResolvedBatchProject rp = m.project(id);
                if (rp == null) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown project id in selection: " + id);
                }
                selected.add(rp);
            }
        }
        if (selected.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No projects selected");
        }

        BatchImportResult result = new BatchImportResult();
        result.batchId = Ids.newId();
        result.name = m.name;
        result.warnings.addAll(m.warnings);

        List<BatchJobState.ChildJob> children = new ArrayList<>();
        for (ResolvedBatchProject rp : selected) {
            ImportedProject ip = new ImportedProject();
            ip.externalId = rp.id;
            ip.name = rp.name;
            result.projects.add(ip);
            ip.warnings.addAll(rp.warnings);

            List<String> langs = new ArrayList<>();
            for (String lang : rp.languages) {
                if (req.languages == null || req.languages.isEmpty() || req.languages.contains(lang)) langs.add(lang);
            }
            ip.languages = langs;
            if (!rp.valid()) {
                ip.action = "FAILED";
                ip.errors.addAll(rp.errors);
                continue;
            }
            if (langs.isEmpty()) {
                ip.action = "FAILED";
                ip.errors.add("None of the requested languages " + req.languages + " are configured for this project");
                continue;
            }
            try {
                importOne(rp, policy, result.batchId, ip);
            } catch (Exception e) {
                log.warn("Batch import of {} failed: {}", rp.id, e.toString());
                ip.action = "FAILED";
                ip.errors.add(e.getMessage() == null ? e.toString() : e.getMessage());
                continue;
            }
            boolean contactSheetPending = Boolean.TRUE.equals(rp.export.contactSheet);
            String diff = (rp.project != null && !rp.project.challenges.isEmpty() && rp.project.challenges.getFirst().difficulty != null)
                    ? rp.project.challenges.getFirst().difficulty.name() : "MEDIUM";
            String imgRel = rp.config == null ? null : rp.config.imagePath;
            for (String lang : langs) {
                BatchJobState.ChildJob job = new BatchJobState.ChildJob();
                job.id = Ids.newId();
                job.projectId = ip.projectId;
                job.projectName = rp.name;
                job.characterName = characterDisplayName(rp, lang);
                job.difficulty = diff;
                job.imagePath = imgRel;
                job.language = lang;
                job.outputDirectory = ip.outputDirectory;
                if (req.videoOutputRoot != null && !req.videoOutputRoot.isBlank()) {
                    Path videoRoot = Path.of(req.videoOutputRoot).toAbsolutePath().normalize();
                    String relativeOut = relativeVideoSubdir(paths, rp);
                    job.videoOutputDirectory = paths.resolveVideoDirectory(videoRoot, relativeOut, rp.id).toString();
                }
                job.filenameBase = rp.filenameBase.get(lang);
                job.expectedFilename = (job.filenameBase != null && !job.filenameBase.isBlank())
                        ? job.filenameBase + ".mp4" : (rp.id + "-" + lang + ".mp4");
                if (plan != null) {
                    var vs = plan.perVideo().get(rp.id + "|" + lang);
                    if (vs != null) {
                        job.audioStatus = vs.ready() ? "READY"
                                : (!"local-only".equalsIgnoreCase(plan.report().mode) ? "NEEDS_GENERATION" : "MISSING_LOCAL");
                        job.missingAudioCount = vs.missingCount() + vs.outdatedCount();
                    }
                }
                job.produceThumbnail = Boolean.TRUE.equals(rp.export.thumbnail);
                job.writePublishingMetadata = Boolean.TRUE.equals(rp.export.publishingMetadata);
                // One contact-sheet.png per project (not per language).
                job.produceContactSheet = contactSheetPending;
                contactSheetPending = false;
                job.overwritePolicy = req.overwritePolicy != null ? req.overwritePolicy
                        : Boolean.TRUE.equals(rp.export.overwriteExisting) ? OverwritePolicy.OVERWRITE : OverwritePolicy.SKIP;
                children.add(job);
            }
        }

        if (result.projects.stream().allMatch(p -> "FAILED".equals(p.action))) {
            result.errors.add("No project could be imported");
            return result;
        }

        Path summaryDir = loaded.manifestFile() != null ? loaded.manifestFile().getParent() : m.manifestDir;
        OverwritePolicy batchPolicy = req.overwritePolicy != null ? req.overwritePolicy
                : children.isEmpty() ? OverwritePolicy.SKIP : children.getFirst().overwritePolicy;
        String videoRoot = (req.videoOutputRoot != null && !req.videoOutputRoot.isBlank())
                ? Path.of(req.videoOutputRoot).toAbsolutePath().normalize().toString()
                : paths.defaultVideoRoot().toString();
        result.batch = renders.createBatch(result.batchId, m.name,
                loaded.manifestFile() == null ? null : loaded.manifestFile().toString(),
                summaryDir, videoRoot, batchPolicy, new ArrayList<>(m.warnings), children, initialLogs);
        if (req.startRender && !children.isEmpty()) {
            renders.renderRemaining(result.batchId);
            result.renderStarted = true;
        }
        return result;
    }

    private void importOne(ResolvedBatchProject rp, DuplicatePolicy policy, String batchId, ImportedProject ip)
            throws IOException {
        Project project = rp.project;
        boolean exists = projectExists(rp.id);
        Path outDir = rp.outputDirectory;
        Project previous = null;

        if (exists) {
            switch (policy) {
                case SKIP -> {
                    Project existing = projects.get(rp.id);
                    ip.action = "SKIPPED";
                    ip.projectId = existing.id;
                    ip.outputDirectory = outDir.toString();
                    ip.colors = existing.challenges.isEmpty() || existing.challenges.getFirst().palette == null
                            ? 0 : existing.challenges.getFirst().palette.colors.size();
                    ip.warnings.add("Project already imported; kept existing (duplicatePolicy=SKIP)");
                    if (existing.challenges.isEmpty() || existing.challenges.getFirst().grid == null) {
                        throw new ApiException(HttpStatus.CONFLICT, "Existing project " + rp.id
                                + " has no pixel grid; use duplicatePolicy=UPDATE");
                    }
                    return;
                }
                case UPDATE -> {
                    previous = projects.get(rp.id);
                    project.createdAt = previous.createdAt;
                    project.exportHistory = previous.exportHistory;
                    ip.action = "UPDATED";
                    deleteAssets(project.id);
                }
                case DUPLICATE -> {
                    int n = 2;
                    while (projectExists(rp.id + "-" + n)) n++;
                    project.id = rp.id + "-" + n;
                    project.name = rp.name + " (" + n + ")";
                    outDir = outDir.resolveSibling(outDir.getFileName() + "-" + n);
                    if (!paths.isWithinTrusted(outDir)) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "Duplicate output directory escapes trusted root");
                    }
                    ip.action = "DUPLICATED";
                }
            }
        } else {
            ip.action = "CREATED";
        }
        project.batchId = batchId;
        project.outputDirectory = outDir.toString();
        ip.projectId = project.id;
        ip.outputDirectory = outDir.toString();

        Challenge ch = project.challenges.getFirst();
        BufferedImage source;
        try (InputStream in = Files.newInputStream(rp.imagePath)) {
            source = images.readImage(in);
        }
        Color paper = decodeColor(project.video.uncoloredBackground);
        var art = ch.contentMarginCells == null
                ? images.generatePixelArt(source, ch.gridWidth, ch.gridHeight, ch.maxColors, paper)
                : images.generatePixelArt(source, ch.gridWidth, ch.gridHeight, ch.maxColors, paper, ch.contentMarginCells);
        ch.grid = art.grid();
        ch.palette = art.palette();
        ch.artPlacement = art.placement();
        if (ch.quiz.clueMilestonesPercent == null || ch.quiz.clueMilestonesPercent.isEmpty()) fitClues(ch);
        prepareNarration(ch, rp.languages, ip);
        ip.colors = ch.palette.colors.size();

        Files.createDirectories(storage.projectAssets(project.id));
        Files.createDirectories(outDir);
        String assetId = Ids.newId();
        String original = rp.imagePath.getFileName().toString();
        // Never modifies the original in res/: it is only copied into the project assets.
        Path assetCopy = storage.projectAssets(project.id).resolve(assetId + "-" + storage.sanitizeFilename(original));
        Files.copy(rp.imagePath, assetCopy, StandardCopyOption.REPLACE_EXISTING);
        ch.imageAssetId = assetId;

        BufferedImage artwork = images.renderGridPreview(ch.grid, ch.palette, true, false, 16);
        Path assetArtwork = storage.projectAssets(project.id).resolve(PROCESSED_ARTWORK);
        images.savePng(artwork, assetArtwork);
        images.savePng(images.renderGridPreview(ch.grid, ch.palette, false, true, 16),
                storage.projectAssets(project.id).resolve(assetId + "-preview-numbered.png"));
        Path outArtwork = outDir.resolve(PROCESSED_ARTWORK);
        Files.copy(assetArtwork, outArtwork, StandardCopyOption.REPLACE_EXISTING);
        ip.processedArtwork = outArtwork.toString();

        projects.save(project);
        if (originals != null) originals.evict(project.id);
        storage.writeAtomicJson(outDir.resolve("project.json"), project);
    }

    // ---------------------------------------------------------------- helpers

    /** Re-cut the clip library when the configured master changed; problems become warnings (events stay silent). */
    private void prepareNarration(Challenge ch, List<String> languages, ImportedProject ip) {
        String template = ch.audio.narrationMasterFile;
        if (narrationAssets == null || template == null || ch.audio.narrationLibraryDir == null) return;
        Path root = Path.of(ch.audio.narrationLibraryDir);
        for (String lang : languages) {
            var st = narrationAssets.prepare(Path.of(template.replace("{locale}", lang)), root, lang);
            st.problems().forEach(p -> ip.warnings.add("Narration " + lang + ": " + p));
        }
    }

    /** Spread clue timings so every clue lands before the last color completes. */
    static void fitClues(Challenge ch) {
        List<QuizClue> clues = ch.quiz.clues;
        if (clues == null || clues.isEmpty()) return;
        int maxAfter = Math.max(0, ch.palette.colors.size() - 1);
        if (maxAfter == 0) {
            clues.clear();
            return;
        }
        int last = clues.getLast().afterColorsCompleted;
        if (clues.size() <= maxAfter && last <= maxAfter) return;
        while (clues.size() > maxAfter) clues.removeLast();
        int n = clues.size();
        int prev = 0;
        for (int i = 0; i < n; i++) {
            int after = (int) Math.round((i + 1) * (maxAfter + 1) / (double) (n + 1));
            after = Math.max(prev + 1, Math.min(after, maxAfter - (n - 1 - i)));
            clues.get(i).afterColorsCompleted = after;
            prev = after;
        }
    }

    private void deleteAssets(String projectId) {
        Path assets = storage.projectAssets(projectId);
        if (!Files.isDirectory(assets)) return;
        try (Stream<Path> files = Files.list(assets)) {
            for (Path f : files.toList()) {
                if (Files.isRegularFile(f)) Files.deleteIfExists(f);
            }
        } catch (IOException e) {
            log.warn("Could not clean assets of {}: {}", projectId, e.getMessage());
        }
    }

    private boolean projectExists(String id) {
        try {
            return Files.exists(storage.projectJson(id));
        } catch (ApiException e) {
            return false;
        }
    }

    private static Color decodeColor(String hex) {
        try {
            if (hex != null && !hex.isBlank()) {
                return Color.decode(hex.startsWith("#") ? hex.substring(0, Math.min(7, hex.length())) : "#" + hex);
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        return Color.WHITE;
    }

    private Path uploadsDir() {
        return storage.batchesDir().resolve("_uploads");
    }

    private Loaded load(ManifestSource source) {
        if (source == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Manifest source is required");
        if (source.manifestPath() != null && !source.manifestPath().isBlank()) {
            Path file = paths.resolveManifestPath(source.manifestPath());
            return new Loaded(resolver.resolveFile(file), file, null);
        }
        byte[] bytes = source.bytes();
        String uploadId = source.uploadId();
        if (bytes == null) {
            if (uploadId == null || !UPLOAD_ID.matcher(uploadId).matches()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "manifestPath, uploadId or a manifest file is required");
            }
            Path stored = uploadsDir().resolve(uploadId.toLowerCase(Locale.ROOT)).resolve("manifest.json");
            if (!Files.isRegularFile(stored)) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Uploaded manifest not found: " + uploadId);
            }
            try {
                bytes = Files.readAllBytes(stored);
            } catch (IOException e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot read uploaded manifest");
            }
        } else {
            uploadId = storeUpload(bytes);
        }
        JsonNode root = resolver.parseManifest(bytes);
        // Uploaded manifests have no directory: relative paths resolve against the trusted resource root.
        ResolvedManifest resolved = resolver.resolve(root, paths.trustedRoot());
        return new Loaded(resolved, null, uploadId);
    }

    /** Distinct languages across the given manifest projects (helper for callers). */
    public static Set<String> languagesOf(ResolvedManifest m) {
        Set<String> out = new LinkedHashSet<>();
        for (ResolvedBatchProject p : m.projects) out.addAll(p.languages);
        return out;
    }

    /** Preserve manifest project folders under the video root (e.g. {@code dinosaur/easy}). */
    private static String relativeVideoSubdir(BatchPathService paths, ResolvedBatchProject rp) {
        if (rp.outputDirectory == null) return rp.id;
        try {
            Path abs = rp.outputDirectory.toAbsolutePath().normalize();
            Path root = paths.trustedRoot().toAbsolutePath().normalize();
            if (abs.startsWith(root)) {
                String rel = root.relativize(abs).toString().replace('\\', '/');
                if (!rel.isBlank()) return rel;
            }
        } catch (RuntimeException ignored) {
            // fall through
        }
        Path name = rp.outputDirectory.getFileName();
        return name == null ? rp.id : name.toString();
    }
}
