package com.pixelreveal.batch;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Persisted state of a batch render: one parent batch with a child entry per project×language.
 * Stored as {@code batches/<batchId>/batch-state.json} so a batch can be resumed after a restart.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class BatchJobState {
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

    public enum ChildStatus {
        QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED;

        public boolean terminal() {
            return this == COMPLETED || this == FAILED || this == CANCELLED;
        }
    }

    public String id;
    public String name;
    public String manifestPath;
    /** Directory where {@code batch-render-summary.json} is written. */
    public String summaryDirectory;
    /** Centralized MP4 output root (e.g. {@code <project-root>/videos}). */
    public String videoOutputRoot;
    public String audioGenerationSummary;
    public volatile Status status = Status.QUEUED;
    public volatile double progress;
    public Instant createdAt = Instant.now();
    public Instant updatedAt = Instant.now();
    public Instant completedAt;
    public OverwritePolicy overwritePolicy = OverwritePolicy.SKIP;
    public List<String> warnings = new ArrayList<>();
    public List<ChildJob> jobs = new ArrayList<>();
    public List<LogEntry> logs = new ArrayList<>();

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class LogEntry {
        public Instant timestamp;
        public String level;
        public String message;

        public LogEntry() {}

        public LogEntry(Instant timestamp, String level, String message) {
            this.timestamp = timestamp;
            this.level = level;
            this.message = message;
        }
    }

    public synchronized void addLog(String level, String message) {
        if (message == null || message.isBlank()) return;
        String safe = message.replaceAll("xi-api-key=[^\\s,;]+", "xi-api-key=[REDACTED]");
        logs.add(new LogEntry(Instant.now(), level == null ? "INFO" : level, safe));
        while (logs.size() > 500) {
            logs.removeFirst();
        }
    }

    @JsonIgnore
    public final transient CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    @JsonIgnore
    public transient volatile boolean dispatching;

    public interface Listener {
        void onChange(BatchJobState state);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ChildJob {
        public String id;
        public String projectId;
        public String projectName;
        public String characterName;
        public String difficulty;
        public String imagePath;
        public String expectedFilename;
        public String audioStatus = "READY";
        public int missingAudioCount;
        public String language;
        public ChildStatus status = ChildStatus.QUEUED;
        public double progress;
        public String stage;
        public String message;
        public String error;
        public boolean skipped;
        public int attempts;
        /** Current/last {@code RenderJob} id in {@code RenderingService}. */
        public String renderJobId;
        // Output plan (persisted so a resumed batch does not depend on the manifest still being valid)
        public String outputDirectory;
        /** MP4 destination; when null, videos are written next to artifacts in {@link #outputDirectory}. */
        public String videoOutputDirectory;
        public String filenameBase;
        public boolean produceThumbnail = true;
        public boolean writePublishingMetadata = true;
        public boolean produceContactSheet = false;
        public OverwritePolicy overwritePolicy = OverwritePolicy.SKIP;
        // Results
        public String videoPath;
        public String thumbnailPath;
        public String metadataPath;
        public String contactSheetPath;
        public Instant startedAt;
        public Instant completedAt;
    }

    public ChildJob job(String jobId) {
        for (ChildJob j : jobs) {
            if (j.id.equals(jobId)) return j;
        }
        return null;
    }

    @JsonProperty("counts")
    public Map<String, Integer> getCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (ChildStatus s : ChildStatus.values()) counts.put(s.name(), 0);
        int skippedCount = 0;
        for (ChildJob j : jobs) {
            counts.merge(j.status.name(), 1, Integer::sum);
            if (j.skipped) skippedCount++;
        }
        counts.put("SKIPPED", skippedCount);
        counts.put("TOTAL", jobs.size());
        return counts;
    }

    /** Recompute parent status/progress from the children. */
    public void recompute() {
        if (jobs.isEmpty()) {
            progress = 1;
            return;
        }
        double sum = 0;
        int queued = 0;
        int running = 0;
        int failed = 0;
        int cancelled = 0;
        int completed = 0;
        for (ChildJob j : jobs) {
            sum += j.status == ChildStatus.COMPLETED ? 1.0 : j.progress;
            switch (j.status) {
                case QUEUED -> queued++;
                case RUNNING -> running++;
                case FAILED -> failed++;
                case CANCELLED -> cancelled++;
                case COMPLETED -> completed++;
            }
        }
        progress = sum / jobs.size();
        updatedAt = Instant.now();
        if (running > 0 || (dispatching && queued > 0)) {
            status = Status.RUNNING;
        } else if (queued > 0) {
            status = Status.QUEUED; // waiting for render-remaining / resume
        } else if (failed > 0) {
            status = Status.FAILED;
            completedAt = Instant.now();
        } else if (cancelled > 0) {
            status = Status.CANCELLED;
            completedAt = Instant.now();
        } else {
            status = Status.COMPLETED;
            progress = 1;
            completedAt = Instant.now();
        }
    }
}
