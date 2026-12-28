package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.batch.BatchJobState.ChildJob;
import com.pixelreveal.batch.BatchJobState.ChildStatus;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.rendering.RenderJob;
import com.pixelreveal.rendering.RenderOptions;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.storage.StorageService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.stream.Stream;

/**
 * Runs a batch as a parent with one child render per project×language on top of {@link RenderingService}.
 * Children are fed to the (single-threaded by default) render executor one slot at a time, state is
 * persisted to {@code batches/<id>/batch-state.json} so interrupted batches can be resumed with
 * {@link #renderRemaining}, and {@code batch-render-summary.json} is written next to the manifest when done.
 */
@Service
public class BatchRenderService {
    public static final String STATE_FILE = "batch-state.json";
    public static final String SUMMARY_FILE = "batch-render-summary.json";
    private static final Logger log = LoggerFactory.getLogger(BatchRenderService.class);

    private final RenderingService rendering;
    private final StorageService storage;
    private final ObjectMapper mapper;
    private final Semaphore slots;
    private final Map<String, BatchJobState> batches = new ConcurrentHashMap<>();

    public BatchRenderService(RenderingService rendering, StorageService storage, AppProperties props,
                              ObjectMapper mapper) {
        this.rendering = rendering;
        this.storage = storage;
        this.mapper = mapper;
        int permits = props.rendering() == null ? 1 : Math.max(1, props.rendering().maxConcurrentJobs());
        this.slots = new Semaphore(permits);
    }

    /** Load persisted batches. Children that were RUNNING when the app stopped become QUEUED again. */
    @PostConstruct
    public void init() {
        Path dir = storage.batchesDir();
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> children = Files.list(dir)) {
            for (Path d : children.filter(Files::isDirectory).toList()) {
                if (d.getFileName().toString().startsWith("_")) continue;
                Path file = d.resolve(STATE_FILE);
                if (!Files.isRegularFile(file)) continue;
                try {
                    BatchJobState s = storage.readJson(file, BatchJobState.class);
                    if (s.id == null) continue;
                    for (ChildJob j : s.jobs) {
                        if (j.status == ChildStatus.RUNNING) {
                            j.status = ChildStatus.QUEUED;
                            j.message = "Interrupted by restart — will render again";
                            j.progress = 0;
                        }
                    }
                    s.recompute();
                    batches.put(s.id, s);
                } catch (Exception e) {
                    log.warn("Skipping unreadable batch state {}: {}", file, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("Cannot scan batches directory: {}", e.getMessage());
        }
    }

    // ---------------------------------------------------------------- queries

    public BatchJobState get(String batchId) {
        BatchJobState s = batches.get(batchId);
        if (s == null) throw new ApiException(HttpStatus.NOT_FOUND, "Batch not found");
        return s;
    }

    public List<BatchJobState> list() {
        return batches.values().stream()
                .sorted(Comparator.comparing((BatchJobState s) -> s.createdAt).reversed())
                .toList();
    }

    public boolean hasActiveBatch() {
        return batches.values().stream().anyMatch(s -> s.status == BatchJobState.Status.RUNNING || s.dispatching);
    }

    public BatchJobState activeBatch() {
        return batches.values().stream()
                .filter(s -> s.status == BatchJobState.Status.RUNNING || s.dispatching)
                .findFirst().orElse(null);
    }

    // ---------------------------------------------------------------- lifecycle

    public BatchJobState createBatch(String batchId, String name, String manifestPath, Path summaryDirectory,
                                     OverwritePolicy policy, List<String> warnings, List<ChildJob> jobs) {
        return createBatch(batchId, name, manifestPath, summaryDirectory, null, policy, warnings, jobs, List.of());
    }

    public BatchJobState createBatch(String batchId, String name, String manifestPath, Path summaryDirectory,
                                     String videoOutputRoot, OverwritePolicy policy, List<String> warnings,
                                     List<ChildJob> jobs, List<String> initialLogs) {
        BatchJobState s = new BatchJobState();
        s.id = batchId;
        s.name = name;
        s.manifestPath = manifestPath;
        s.summaryDirectory = summaryDirectory == null ? null : summaryDirectory.toString();
        s.videoOutputRoot = videoOutputRoot;
        s.overwritePolicy = policy == null ? OverwritePolicy.SKIP : policy;
        s.warnings = warnings == null ? new ArrayList<>() : warnings;
        s.jobs = new ArrayList<>(jobs);
        s.addLog("INFO", "Batch created: " + (name == null ? batchId : name) + " (" + s.jobs.size() + " video(s))");
        if (initialLogs != null) {
            for (String line : initialLogs) {
                s.addLog("INFO", line);
            }
        }
        s.recompute();
        batches.put(s.id, s);
        persist(s);
        return s;
    }

    /** Retry all FAILED and CANCELLED videos in the batch without re-rendering completed ones. */
    public BatchJobState retryFailed(String batchId) {
        BatchJobState s = get(batchId);
        int retried = 0;
        synchronized (s) {
            for (ChildJob j : s.jobs) {
                if (j.status == ChildStatus.FAILED || j.status == ChildStatus.CANCELLED) {
                    requeue(j);
                    retried++;
                }
            }
            if (retried == 0) {
                throw new ApiException(HttpStatus.CONFLICT, "No failed or cancelled videos to retry");
            }
            s.addLog("INFO", "Retrying " + retried + " failed/cancelled video(s)");
            s.recompute();
            ensureDispatcher(s);
        }
        persist(s);
        notifyListeners(s);
        return s;
    }

    /** Queue (and start) every child that is not COMPLETED/RUNNING. FAILED children only when asked. */
    public BatchJobState renderRemaining(String batchId) {
        return renderRemaining(batchId, false);
    }

    public BatchJobState renderRemaining(String batchId, boolean includeFailed) {
        BatchJobState s = get(batchId);
        synchronized (s) {
            for (ChildJob j : s.jobs) {
                if (j.status == ChildStatus.CANCELLED || (includeFailed && j.status == ChildStatus.FAILED)) {
                    requeue(j);
                }
            }
            s.recompute();
            ensureDispatcher(s);
        }
        persist(s);
        notifyListeners(s);
        return s;
    }

    public BatchJobState retryJob(String batchId, String jobId) {
        BatchJobState s = get(batchId);
        synchronized (s) {
            ChildJob j = requireJob(s, jobId);
            if (j.status == ChildStatus.COMPLETED || j.status == ChildStatus.RUNNING) {
                throw new ApiException(HttpStatus.CONFLICT, "Job is " + j.status + "; only failed or cancelled jobs can be retried");
            }
            if (j.status != ChildStatus.QUEUED) requeue(j);
            s.addLog("INFO", "Retrying " + jobDisplayName(j));
            s.recompute();
            ensureDispatcher(s);
        }
        persist(s);
        notifyListeners(s);
        return s;
    }

    public BatchJobState cancelJob(String batchId, String jobId) {
        BatchJobState s = get(batchId);
        String renderJobId = null;
        synchronized (s) {
            ChildJob j = requireJob(s, jobId);
            if (j.status == ChildStatus.QUEUED) {
                markCancelled(j);
            } else if (j.status == ChildStatus.RUNNING) {
                renderJobId = j.renderJobId;
                if (renderJobId == null) markCancelled(j);
            }
            s.recompute();
        }
        cancelRender(renderJobId);
        persist(s);
        notifyListeners(s);
        return s;
    }

    public BatchJobState cancel(String batchId) {
        BatchJobState s = get(batchId);
        List<String> running = new ArrayList<>();
        synchronized (s) {
            for (ChildJob j : s.jobs) {
                if (j.status == ChildStatus.QUEUED) {
                    markCancelled(j);
                } else if (j.status == ChildStatus.RUNNING) {
                    if (j.renderJobId == null) markCancelled(j);
                    else running.add(j.renderJobId);
                }
            }
            s.addLog("WARN", "Batch cancellation requested");
            s.recompute();
        }
        running.forEach(this::cancelRender);
        persist(s);
        notifyListeners(s);
        return s;
    }

    // ---------------------------------------------------------------- listeners (SSE)

    public void addListener(String batchId, BatchJobState.Listener l) {
        get(batchId).listeners.add(l);
    }

    public void removeListener(String batchId, BatchJobState.Listener l) {
        BatchJobState s = batches.get(batchId);
        if (s != null) s.listeners.remove(l);
    }

    // ---------------------------------------------------------------- dispatcher

    private void ensureDispatcher(BatchJobState s) {
        synchronized (s) {
            if (s.dispatching) return;
            s.dispatching = true;
        }
        Thread.ofVirtual().name("batch-" + s.id).start(() -> dispatchLoop(s));
    }

    private void dispatchLoop(BatchJobState s) {
        try {
            while (true) {
                ChildJob next = null;
                boolean inFlight = false;
                synchronized (s) {
                    for (ChildJob j : s.jobs) {
                        if (j.status == ChildStatus.QUEUED && next == null) next = j;
                        if (j.status == ChildStatus.RUNNING) inFlight = true;
                    }
                    if (next == null && !inFlight) {
                        s.dispatching = false;
                        break;
                    }
                }
                if (next == null) {
                    Thread.sleep(100); // wait for running children (they may fail and be retried)
                    continue;
                }
                slots.acquire();
                launch(s, next);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            synchronized (s) {
                s.dispatching = false;
            }
        } catch (RuntimeException e) {
            log.error("Batch {} dispatcher crashed", s.id, e);
            synchronized (s) {
                s.dispatching = false;
            }
        } finally {
            synchronized (s) {
                s.recompute();
                if (s.status == BatchJobState.Status.COMPLETED) {
                    s.addLog("INFO", "Batch completed successfully");
                } else if (s.status == BatchJobState.Status.FAILED) {
                    s.addLog("ERROR", "Batch finished with failed videos");
                } else if (s.status == BatchJobState.Status.CANCELLED) {
                    s.addLog("WARN", "Batch cancelled");
                }
            }
            writeSummary(s);
            persist(s);
            notifyListeners(s);
        }
    }

    /** Called with a slot already acquired; the slot is released when the child finishes (or fails to start). */
    private void launch(BatchJobState s, ChildJob child) {
        boolean launched = false;
        try {
            synchronized (s) {
                if (child.status != ChildStatus.QUEUED) return; // cancelled while waiting for a slot
                child.status = ChildStatus.RUNNING;
                child.startedAt = Instant.now();
                child.completedAt = null;
                child.error = null;
                child.skipped = false;
                child.progress = 0;
                child.stage = "PREPARING_ASSETS";
                child.message = "Starting";
                child.attempts++;
                s.addLog("INFO", "Rendering " + jobDisplayName(child));
                s.recompute();
            }
            persist(s);
            notifyListeners(s);

            Path artifactDir = Path.of(child.outputDirectory);
            Path videoDir = child.videoOutputDirectory == null || child.videoOutputDirectory.isBlank()
                    ? null : Path.of(child.videoOutputDirectory);
            RenderOptions options = new RenderOptions(
                    artifactDir, child.filenameBase, null, child.overwritePolicy,
                    child.produceThumbnail, child.writePublishingMetadata, child.produceContactSheet,
                    videoDir, job -> childFinished(s, child, job));
            RenderJob job = rendering.enqueue(child.projectId, child.language, options);
            launched = true; // from here on childFinished() owns the slot release
            synchronized (s) {
                child.renderJobId = job.id;
            }
            final double[] lastNotified = {0};
            final String[] lastStage = {null};
            job.listeners.add(j -> {
                boolean stageChanged = false;
                synchronized (s) {
                    if (child.status != ChildStatus.RUNNING) return;
                    child.progress = j.progress;
                    String newStage = j.stage == null ? null : j.stage.name();
                    if (newStage != null && !newStage.equals(lastStage[0])) {
                        lastStage[0] = newStage;
                        stageChanged = true;
                        if ("ENCODING_VIDEO".equals(newStage)) {
                            s.addLog("INFO", "Encoding " + jobDisplayName(child));
                        } else if ("MIXING_AUDIO".equals(newStage)) {
                            s.addLog("INFO", "Mixing audio for " + jobDisplayName(child));
                        }
                    }
                    child.stage = newStage;
                    child.message = j.message;
                    s.recompute();
                }
                if (stageChanged || j.progress - lastNotified[0] >= 0.01 || j.progress >= 1.0) {
                    lastNotified[0] = j.progress;
                    notifyListeners(s);
                }
            });
        } catch (RuntimeException e) {
            log.warn("Batch {} could not start {}/{}: {}", s.id, child.projectId, child.language, e.toString());
            synchronized (s) {
                if (child.status != ChildStatus.RUNNING) return; // already finished via callback
                child.status = ChildStatus.FAILED;
                child.error = e.getMessage() == null ? e.toString() : e.getMessage();
                child.completedAt = Instant.now();
                s.addLog("ERROR", "Failed to start " + jobDisplayName(child) + ": " + child.error);
                s.recompute();
            }
            persist(s);
            notifyListeners(s);
        } finally {
            if (!launched) slots.release();
        }
    }

    private void childFinished(BatchJobState s, ChildJob child, RenderJob job) {
        try {
            synchronized (s) {
                child.status = switch (job.status) {
                    case COMPLETED -> ChildStatus.COMPLETED;
                    case CANCELLED -> ChildStatus.CANCELLED;
                    default -> ChildStatus.FAILED;
                };
                child.progress = child.status == ChildStatus.COMPLETED ? 1.0 : job.progress;
                child.stage = job.stage == null ? null : job.stage.name();
                child.message = job.message;
                child.error = child.status == ChildStatus.FAILED
                        ? (job.error != null ? job.error : "Render did not complete (" + job.status + ")") : null;
                child.skipped = job.skipped;
                child.videoPath = job.outputVideoPath;
                child.thumbnailPath = job.outputThumbnailPath;
                child.metadataPath = job.metadataPath;
                child.contactSheetPath = job.contactSheetPath;
                child.completedAt = Instant.now();
                if (child.status == ChildStatus.COMPLETED && child.skipped) {
                    s.addLog("INFO", "Skipped unchanged video: " + jobDisplayName(child));
                } else if (child.status == ChildStatus.COMPLETED) {
                    s.addLog("INFO", "Completed " + jobDisplayName(child));
                } else if (child.status == ChildStatus.CANCELLED) {
                    s.addLog("WARN", "Cancelled " + jobDisplayName(child));
                } else {
                    s.addLog("ERROR", "Failed " + jobDisplayName(child) + ": " + child.error);
                }
                s.recompute();
            }
            persist(s);
            notifyListeners(s);
        } finally {
            slots.release();
        }
    }

    private static String jobDisplayName(ChildJob j) {
        if (j.expectedFilename != null && !j.expectedFilename.isBlank()) return j.expectedFilename;
        if (j.filenameBase != null && !j.filenameBase.isBlank()) return j.filenameBase + ".mp4";
        return j.projectId + "-" + j.language + ".mp4";
    }

    // ---------------------------------------------------------------- summary

    public Map<String, Object> summary(String batchId) {
        BatchJobState s = get(batchId);
        synchronized (s) {
            Map<String, Integer> counts = s.getCounts();
            long durationMs = 0;
            if (s.createdAt != null && s.completedAt != null) {
                durationMs = Math.max(0, s.completedAt.toEpochMilli() - s.createdAt.toEpochMilli());
            } else if (s.createdAt != null) {
                durationMs = Math.max(0, Instant.now().toEpochMilli() - s.createdAt.toEpochMilli());
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("batchId", s.id);
            out.put("batchName", s.name);
            out.put("name", s.name);
            out.put("manifestFilename", s.manifestPath == null ? null
                    : Path.of(s.manifestPath).getFileName().toString());
            out.put("manifestPath", s.manifestPath);
            out.put("status", s.status.name());
            out.put("startTimestamp", s.createdAt);
            out.put("completionTimestamp", s.completedAt);
            out.put("createdAt", s.createdAt);
            out.put("completedAt", s.completedAt);
            out.put("totalExecutionDurationMs", durationMs);
            out.put("overwritePolicy", s.overwritePolicy.name());
            out.put("numberOfProjects", s.jobs.stream().map(j -> j.projectId).distinct().count());
            out.put("numberOfRequestedVideos", counts.getOrDefault("TOTAL", s.jobs.size()));
            out.put("numberOfSuccessfulVideos", counts.getOrDefault("COMPLETED", 0));
            out.put("numberOfFailedVideos", counts.getOrDefault("FAILED", 0));
            out.put("numberOfSkippedVideos", (int) s.jobs.stream().filter(j -> j.skipped).count());
            out.put("counts", counts);
            out.put("warnings", s.warnings);
            List<String> errors = new ArrayList<>();
            List<Map<String, Object>> outputs = new ArrayList<>();
            for (ChildJob j : s.jobs) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("projectId", j.projectId);
                o.put("projectName", j.projectName);
                o.put("language", j.language);
                o.put("status", j.status.name());
                o.put("skipped", j.skipped);
                o.put("attempts", j.attempts);
                o.put("error", j.error);
                o.put("video", j.videoPath);
                o.put("thumbnail", j.thumbnailPath);
                o.put("publishingMetadata", j.metadataPath);
                o.put("contactSheet", j.contactSheetPath);
                o.put("outputDirectory", j.outputDirectory);
                if (j.error != null && !j.error.isBlank()) {
                    errors.add(j.projectId + "/" + j.language + ": " + j.error);
                }
                if (j.videoPath != null) {
                    try {
                        Path vp = Path.of(j.videoPath);
                        if (Files.isRegularFile(vp)) {
                            o.put("fileSizeBytes", Files.size(vp));
                        }
                    } catch (Exception ignored) {
                    }
                }
                outputs.add(o);
            }
            out.put("errors", errors);
            out.put("outputs", outputs);
            out.put("outputFilePaths", outputs.stream()
                    .map(o -> o.get("video"))
                    .filter(v -> v != null)
                    .toList());
            return out;
        }
    }

    /** Write {@code batch-render-summary.json} into the manifest directory. */
    public Path writeSummary(BatchJobState s) {
        if (s.summaryDirectory == null) return null;
        Path target = Path.of(s.summaryDirectory).resolve(SUMMARY_FILE);
        try {
            storage.writeAtomicJson(target, summary(s.id));
            return target;
        } catch (IOException | RuntimeException e) {
            log.warn("Could not write {}: {}", target, e.getMessage());
            return null;
        }
    }

    // ---------------------------------------------------------------- internals

    private void requeue(ChildJob j) {
        j.status = ChildStatus.QUEUED;
        j.error = null;
        j.progress = 0;
        j.message = "Queued";
        j.skipped = false;
        j.completedAt = null;
    }

    private void markCancelled(ChildJob j) {
        j.status = ChildStatus.CANCELLED;
        j.message = "Cancelled";
        j.completedAt = Instant.now();
    }

    private void cancelRender(String renderJobId) {
        if (renderJobId == null) return;
        try {
            rendering.cancel(renderJobId);
        } catch (RuntimeException e) {
            log.debug("Cancel of render job {} ignored: {}", renderJobId, e.getMessage());
        }
    }

    private ChildJob requireJob(BatchJobState s, String jobId) {
        ChildJob j = s.job(jobId);
        if (j == null) throw new ApiException(HttpStatus.NOT_FOUND, "Batch job not found");
        return j;
    }

    private void persist(BatchJobState s) {
        try {
            synchronized (s) {
                storage.writeAtomicJson(storage.batchesDir().resolve(s.id).resolve(STATE_FILE), s);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Could not persist batch {}: {}", s.id, e.getMessage());
        }
    }

    private void notifyListeners(BatchJobState s) {
        for (BatchJobState.Listener l : s.listeners) {
            try {
                l.onChange(s);
            } catch (RuntimeException e) {
                s.listeners.remove(l);
            }
        }
    }
}
