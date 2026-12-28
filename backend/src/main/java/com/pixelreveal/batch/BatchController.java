package com.pixelreveal.batch;

import com.pixelreveal.audio.AudioAssetManager;
import com.pixelreveal.batch.BatchImportService.BatchImportResult;
import com.pixelreveal.batch.BatchImportService.BatchPreview;
import com.pixelreveal.batch.BatchImportService.DuplicatePolicy;
import com.pixelreveal.batch.BatchImportService.ImportRequest;
import com.pixelreveal.batch.BatchImportService.ManifestSource;
import com.pixelreveal.batch.BatchImportService.ManifestSummary;
import com.pixelreveal.batch.BatchImportService.RunBatchRequest;
import com.pixelreveal.batch.BatchImportService.RunBatchResult;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.common.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/batch")
public class BatchController {
    private final BatchImportService imports;
    private final BatchRenderService renders;
    private final BatchPathService paths;

    public BatchController(BatchImportService imports, BatchRenderService renders) {
        this(imports, renders, null);
    }

    @Autowired
    public BatchController(BatchImportService imports, BatchRenderService renders, BatchPathService paths) {
        this.imports = imports;
        this.renders = renders;
        this.paths = paths;
    }

    // ---- manifest discovery & artwork thumbnails ----

    @GetMapping("/manifests")
    public List<ManifestSummary> listManifests() {
        return imports.listManifests();
    }

    @GetMapping("/artwork")
    public ResponseEntity<Resource> artwork(@RequestParam("path") String relativePath) {
        if (paths == null || relativePath == null || relativePath.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Artwork path is required");
        }
        Path resolved = paths.resolveImage(paths.trustedRoot(), relativePath);
        if (!Files.isRegularFile(resolved)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Artwork not found");
        }
        String lower = resolved.getFileName().toString().toLowerCase(Locale.ROOT);
        MediaType type = lower.endsWith(".jpg") || lower.endsWith(".jpeg") ? MediaType.IMAGE_JPEG
                : lower.endsWith(".webp") ? MediaType.parseMediaType("image/webp")
                : MediaType.IMAGE_PNG;
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES))
                .body(new FileSystemResource(resolved));
    }

    // ---- validate / preview (JSON {manifestPath|uploadId} or multipart file) ----

    @PostMapping(value = "/validate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BatchPreview validate(@RequestBody Map<String, Object> body) {
        return imports.validate(sourceFrom(body));
    }

    @PostMapping(value = "/validate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BatchPreview validateUpload(@RequestPart("file") MultipartFile file) {
        return imports.validate(ManifestSource.bytes(bytes(file)));
    }

    @PostMapping(value = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BatchPreview preview(@RequestBody Map<String, Object> body) {
        return imports.preview(sourceFrom(body));
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BatchPreview previewUpload(@RequestPart("file") MultipartFile file) {
        return imports.preview(ManifestSource.bytes(bytes(file)));
    }

    // ---- single-action batch execution & explicit audio generation ----

    @PostMapping(value = "/run", consumes = MediaType.APPLICATION_JSON_VALUE)
    public RunBatchResult runBatch(@RequestBody RunBatchRequest request) {
        ManifestSource source = request.uploadId != null && !request.uploadId.isBlank()
                && (request.manifestPath == null || request.manifestPath.isBlank())
                ? ManifestSource.upload(request.uploadId)
                : ManifestSource.path(request.manifestPath);
        return imports.runBatch(request, source);
    }

    @PostMapping(value = "/generate-audio", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AudioAssetManager.GenerationResult generateAudio(@RequestBody Map<String, Object> body) {
        boolean confirmed = Boolean.TRUE.equals(body.get("confirmPaidAudio"));
        return imports.generateMissingAudio(sourceFrom(body), confirmed);
    }

    // ---- import (kept for backward compatibility) ----

    @PostMapping(value = "/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BatchImportResult importJson(@RequestBody ImportRequest request) {
        ManifestSource source = request.uploadId != null && !request.uploadId.isBlank()
                && (request.manifestPath == null || request.manifestPath.isBlank())
                ? ManifestSource.upload(request.uploadId)
                : ManifestSource.path(request.manifestPath);
        return imports.importBatch(request, source);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BatchImportResult importUpload(
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "projectIds", required = false) List<String> projectIds,
            @RequestParam(value = "languages", required = false) List<String> languages,
            @RequestParam(value = "duplicatePolicy", required = false) String duplicatePolicy,
            @RequestParam(value = "overwritePolicy", required = false) String overwritePolicy,
            @RequestParam(value = "startRender", defaultValue = "false") boolean startRender) {
        ImportRequest request = new ImportRequest();
        request.projectIds = projectIds;
        request.languages = languages;
        request.duplicatePolicy = DuplicatePolicy.parse(duplicatePolicy);
        request.overwritePolicy = OverwritePolicy.parse(overwritePolicy, null);
        request.startRender = startRender;
        return imports.importBatch(request, ManifestSource.bytes(bytes(file)));
    }

    // ---- batch state / control ----

    @GetMapping
    public List<BatchJobState> list() {
        return renders.list();
    }

    @GetMapping("/{batchId}")
    public BatchJobState get(@PathVariable String batchId) {
        return renders.get(batchId);
    }

    @GetMapping("/{batchId}/summary")
    public Map<String, Object> summary(@PathVariable String batchId) {
        return renders.summary(batchId);
    }

    @PostMapping("/{batchId}/cancel")
    public BatchJobState cancel(@PathVariable String batchId) {
        return renders.cancel(batchId);
    }

    @PostMapping("/{batchId}/retry-failed")
    public BatchJobState retryFailed(@PathVariable String batchId) {
        return renders.retryFailed(batchId);
    }

    @PostMapping("/{batchId}/jobs/{jobId}/cancel")
    public BatchJobState cancelJob(@PathVariable String batchId, @PathVariable String jobId) {
        return renders.cancelJob(batchId, jobId);
    }

    @PostMapping("/{batchId}/jobs/{jobId}/retry")
    public BatchJobState retryJob(@PathVariable String batchId, @PathVariable String jobId) {
        return renders.retryJob(batchId, jobId);
    }

    @PostMapping("/{batchId}/render-remaining")
    public BatchJobState renderRemaining(@PathVariable String batchId,
                                         @RequestParam(defaultValue = "false") boolean includeFailed) {
        return renders.renderRemaining(batchId, includeFailed);
    }

    @GetMapping("/{batchId}/jobs/{jobId}/video")
    public ResponseEntity<Resource> streamJobVideo(@PathVariable String batchId, @PathVariable String jobId) {
        BatchJobState state = renders.get(batchId);
        BatchJobState.ChildJob job = state.job(jobId);
        if (job == null) throw new ApiException(HttpStatus.NOT_FOUND, "Batch video job not found");
        if (job.videoPath == null || job.videoPath.isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Video output not available yet");
        }
        Path video = Path.of(job.videoPath).toAbsolutePath().normalize();
        if (!Files.isRegularFile(video)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Video file not found on disk");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("video/mp4"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + video.getFileName() + "\"")
                .body(new FileSystemResource(video));
    }

    @PostMapping("/{batchId}/open-output")
    public Map<String, Object> openOutputDirectory(@PathVariable String batchId) {
        BatchJobState state = renders.get(batchId);
        Path dir = null;
        if (state.videoOutputRoot != null && !state.videoOutputRoot.isBlank()) {
            dir = Path.of(state.videoOutputRoot);
        } else if (state.summaryDirectory != null && !state.summaryDirectory.isBlank()) {
            dir = Path.of(state.summaryDirectory);
        } else if (paths != null) {
            dir = paths.defaultVideoRoot();
        }
        if (dir == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Output directory not known");
        }
        Path normalized = dir.toAbsolutePath().normalize();
        try {
            Files.createDirectories(normalized);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot prepare output directory: " + e.getMessage());
        }
        boolean opened = tryOpenFolder(normalized);
        return Map.of(
                "opened", opened,
                "path", normalized.toString(),
                "message", opened ? "Opened output directory" : "Output directory path copied — OS file manager unavailable in headless mode"
        );
    }

    @GetMapping(value = "/{batchId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String batchId) {
        renders.get(batchId); // 404 early
        SseEmitter emitter = new SseEmitter(60 * 60 * 1000L);
        BatchJobState.Listener[] holder = new BatchJobState.Listener[1];
        holder[0] = state -> {
            try {
                emitter.send(SseEmitter.event().name("progress").data(snapshot(state)));
                if (state.status == BatchJobState.Status.COMPLETED
                        || state.status == BatchJobState.Status.FAILED
                        || state.status == BatchJobState.Status.CANCELLED) {
                    emitter.complete();
                }
            } catch (IOException | IllegalStateException e) {
                renders.removeListener(batchId, holder[0]);
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        };
        BatchJobState.Listener listener = holder[0];
        renders.addListener(batchId, listener);
        emitter.onCompletion(() -> renders.removeListener(batchId, listener));
        emitter.onTimeout(() -> {
            renders.removeListener(batchId, listener);
            emitter.complete();
        });
        emitter.onError(ex -> renders.removeListener(batchId, listener));
        listener.onChange(renders.get(batchId));
        return emitter;
    }

    // ---- helpers ----

    private static boolean tryOpenFolder(Path dir) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("explorer.exe", dir.toString()).start();
                return true;
            }
            if (os.contains("mac")) {
                new ProcessBuilder("open", dir.toString()).start();
                return true;
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir.toFile());
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static Map<String, Object> snapshot(BatchJobState s) {
        Map<String, Object> payload = new LinkedHashMap<>();
        synchronized (s) {
            payload.put("id", s.id);
            payload.put("name", s.name);
            payload.put("manifestPath", s.manifestPath);
            payload.put("videoOutputRoot", s.videoOutputRoot);
            payload.put("status", s.status.name());
            payload.put("progress", s.progress);
            payload.put("createdAt", s.createdAt);
            payload.put("updatedAt", s.updatedAt);
            payload.put("completedAt", s.completedAt);
            payload.put("counts", s.getCounts());
            List<Map<String, Object>> jobs = new ArrayList<>();
            for (BatchJobState.ChildJob j : s.jobs) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", j.id);
                c.put("projectId", j.projectId);
                c.put("projectName", j.projectName);
                c.put("characterName", j.characterName);
                c.put("difficulty", j.difficulty);
                c.put("imagePath", j.imagePath);
                c.put("expectedFilename", j.expectedFilename);
                c.put("audioStatus", j.audioStatus);
                c.put("missingAudioCount", j.missingAudioCount);
                c.put("language", j.language);
                c.put("status", j.status.name());
                c.put("stage", j.stage == null ? "" : j.stage);
                c.put("progress", j.progress);
                c.put("message", j.message == null ? "" : j.message);
                c.put("error", j.error == null ? "" : j.error);
                c.put("skipped", j.skipped);
                c.put("videoPath", j.videoPath);
                c.put("startedAt", j.startedAt);
                c.put("completedAt", j.completedAt);
                jobs.add(c);
            }
            payload.put("jobs", jobs);
            payload.put("logs", new ArrayList<>(s.logs));
        }
        return payload;
    }

    private static ManifestSource sourceFrom(Map<String, Object> body) {
        Object path = body == null ? null : body.get("manifestPath");
        Object upload = body == null ? null : body.get("uploadId");
        if (path instanceof String p && !p.isBlank()) return ManifestSource.path(p);
        if (upload instanceof String u && !u.isBlank()) return ManifestSource.upload(u);
        throw new ApiException(HttpStatus.BAD_REQUEST, "Provide manifestPath, uploadId or a multipart manifest file");
    }

    private static byte[] bytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Manifest file required");
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cannot read uploaded manifest");
        }
    }
}
