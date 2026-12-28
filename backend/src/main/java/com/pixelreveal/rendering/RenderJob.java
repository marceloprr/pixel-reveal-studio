package com.pixelreveal.rendering;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public class RenderJob {
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }
    public enum Stage {
        VALIDATING, PREPARING_ASSETS, GENERATING_AUDIO, GENERATING_TIMELINE, PREPARING_AUDIO,
        RENDERING_FRAMES, MIXING_AUDIO, ENCODING_VIDEO, COMBINING_AV, VALIDATING_OUTPUT, PREPARING_DOWNLOADS, DONE
    }

    public String id;
    public String parentId;
    public String projectId;
    public String language;
    public Status status = Status.QUEUED;
    public Stage stage = Stage.VALIDATING;
    public double progress;
    public String message;
    public String error;
    public String outputVideoPath;
    public String outputThumbnailPath;
    public String metadataPath;
    public String contactSheetPath;
    /** True when a batch render found the output already existing and kept it (SKIP policy). */
    public boolean skipped;
    public Instant createdAt = Instant.now();
    public Instant updatedAt = Instant.now();
    @JsonIgnore
    public final AtomicBoolean cancelRequested = new AtomicBoolean(false);
    public final List<String> childJobIds = new ArrayList<>();
    @JsonIgnore
    public final CopyOnWriteArrayList<ProgressListener> listeners = new CopyOnWriteArrayList<>();

    public interface ProgressListener {
        void onProgress(RenderJob job);
    }

    @JsonProperty("cancelRequested")
    public boolean isCancelRequested() {
        return cancelRequested.get();
    }

    public void update(Stage stage, double progress, String message) {
        this.stage = stage;
        this.progress = progress;
        this.message = message;
        this.updatedAt = Instant.now();
        for (ProgressListener l : listeners) {
            l.onProgress(this);
        }
    }
}
