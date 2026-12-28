package com.pixelreveal.rendering;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/renders")
public class RenderingController {
    private final RenderingService rendering;

    public RenderingController(RenderingService rendering) {
        this.rendering = rendering;
    }

    @PostMapping
    public RenderJob start(@RequestBody Map<String, Object> body) {
        String projectId = String.valueOf(body.get("projectId"));
        @SuppressWarnings("unchecked")
        List<String> languages = body.get("languages") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();
        return rendering.start(projectId, languages);
    }

    @GetMapping
    public List<RenderJob> list() { return rendering.list(); }

    @GetMapping("/{id}")
    public RenderJob get(@PathVariable String id) { return rendering.get(id); }

    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String id) {
        RenderJob job = rendering.get(id);
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        RenderJob.ProgressListener[] holder = new RenderJob.ProgressListener[1];
        holder[0] = j -> {
            RenderJob.ProgressListener self = holder[0];
            try {
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("id", j.id);
                payload.put("status", j.status.name());
                payload.put("stage", j.stage.name());
                payload.put("progress", j.progress);
                payload.put("message", j.message == null ? "" : j.message);
                payload.put("error", j.error == null ? "" : j.error);
                payload.put("language", j.language == null ? "" : j.language);
                payload.put("childJobIds", List.copyOf(j.childJobIds));
                if (!j.childJobIds.isEmpty()) {
                    List<Map<String, Object>> children = new java.util.ArrayList<>();
                    for (String childId : j.childJobIds) {
                        try {
                            RenderJob child = rendering.get(childId);
                            Map<String, Object> c = new java.util.LinkedHashMap<>();
                            c.put("id", child.id);
                            c.put("language", child.language == null ? "" : child.language);
                            c.put("status", child.status.name());
                            c.put("stage", child.stage.name());
                            c.put("progress", child.progress);
                            c.put("message", child.message == null ? "" : child.message);
                            c.put("error", child.error == null ? "" : child.error);
                            children.add(c);
                        } catch (Exception ignored) {
                        }
                    }
                    payload.put("children", children);
                }
                emitter.send(SseEmitter.event().name("progress").data(payload));
                if (j.status == RenderJob.Status.COMPLETED
                        || j.status == RenderJob.Status.FAILED
                        || j.status == RenderJob.Status.CANCELLED) {
                    emitter.complete();
                }
            } catch (IOException e) {
                // Client disconnected — don't completeWithError (triggers broken ProblemDetail/SSE write).
                job.listeners.remove(self);
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            } catch (Exception e) {
                job.listeners.remove(self);
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        };
        RenderJob.ProgressListener listener = holder[0];
        job.listeners.add(listener);
        emitter.onCompletion(() -> job.listeners.remove(listener));
        emitter.onTimeout(() -> {
            job.listeners.remove(listener);
            emitter.complete();
        });
        emitter.onError(ex -> job.listeners.remove(listener));
        try {
            listener.onProgress(job);
        } catch (Exception e) {
            job.listeners.remove(listener);
            emitter.completeWithError(e);
        }
        return emitter;
    }

    @PostMapping("/{id}/cancel")
    public RenderJob cancel(@PathVariable String id) {
        rendering.cancel(id);
        return rendering.get(id);
    }

    @PostMapping("/{id}/retry")
    public RenderJob retry(@PathVariable String id) { return rendering.retry(id); }

    @GetMapping("/{id}/video")
    public ResponseEntity<Resource> video(@PathVariable String id) {
        Path path = rendering.videoPath(id).orElseThrow();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + path.getFileName() + "\"")
                .contentType(MediaType.parseMediaType("video/mp4"))
                .body(new FileSystemResource(path));
    }

    @GetMapping("/{id}/thumbnail")
    public ResponseEntity<Resource> thumbnail(@PathVariable String id) {
        Path path = rendering.thumbPath(id).orElseThrow();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + path.getFileName() + "\"")
                .contentType(MediaType.IMAGE_PNG)
                .body(new FileSystemResource(path));
    }

    @GetMapping("/{id}/metadata")
    public ResponseEntity<Resource> metadata(@PathVariable String id) {
        Path path = rendering.metaPath(id).orElseThrow();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + path.getFileName() + "\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new FileSystemResource(path));
    }
}
