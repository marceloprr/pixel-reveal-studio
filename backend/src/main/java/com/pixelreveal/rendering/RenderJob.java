package com.pixelreveal.rendering;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public class RenderJob {
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }
    public enum Stage {
        VALIDATING, PREPARING_ASSETS, GENERATING_TIMELINE, PREPARING_AUDIO,
        RENDERING_FRAMES, ENCODING_VIDEO, COMBINING_AV, VALIDATING_OUTPUT, PREPARING_DOWNLOADS, DONE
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
    public Instant createdAt = Instant.now();
    public Instant updatedAt = Instant.now();
    public final AtomicBoolean cancelRequested = new AtomicBoolean(false);
    public final List<String> childJobIds = new ArrayList<>();
    public final CopyOnWriteArrayList<ProgressListener> listeners = new CopyOnWriteArrayList<>();

    public interface ProgressListener {
        void onProgress(RenderJob job);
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
