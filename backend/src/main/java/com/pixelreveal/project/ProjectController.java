package com.pixelreveal.project;

import com.pixelreveal.batch.BatchPathService;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.rendering.OriginalArtworkService;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.CreateProjectRequest;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {
    private final ProjectService projects;
    private final TimelineGenerator timelines;
    private final NarrationLibrary narration;
    private final OriginalArtworkService originals;
    private final BatchPathService paths;

    public ProjectController(ProjectService projects, TimelineGenerator timelines, NarrationLibrary narration,
                             OriginalArtworkService originals, BatchPathService paths) {
        this.projects = projects;
        this.timelines = timelines;
        this.narration = narration;
        this.originals = originals;
        this.paths = paths;
    }

    @PostMapping
    public Project create(@RequestBody CreateProjectRequest request) {
        return projects.create(request == null ? new CreateProjectRequest() : request);
    }

    @GetMapping
    public List<Project> list() { return projects.list(); }

    @GetMapping("/{id}")
    public Project get(@PathVariable String id) { return projects.get(id); }

    @PutMapping("/{id}")
    public Project update(@PathVariable String id, @RequestBody Project project) {
        return projects.update(id, project);
    }

    @PostMapping("/{id}/duplicate")
    public Project duplicate(@PathVariable String id) { return projects.duplicate(id); }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, @RequestParam(defaultValue = "false") boolean confirm) {
        if (!confirm) {
            return ResponseEntity.badRequest().build();
        }
        projects.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/rename")
    public Project rename(@PathVariable String id, @RequestBody Map<String, String> body) {
        return projects.rename(id, body.getOrDefault("name", "Untitled"));
    }

    @PostMapping("/{id}/challenges")
    public Challenge addChallenge(@PathVariable String id, @RequestBody Map<String, String> body) {
        return projects.addChallenge(id, body.get("name"));
    }

    @PostMapping("/{id}/challenges/{challengeId}/duplicate")
    public Challenge duplicateChallenge(@PathVariable String id, @PathVariable String challengeId) {
        return projects.duplicateChallenge(id, challengeId);
    }

    @DeleteMapping("/{id}/challenges/{challengeId}")
    public ResponseEntity<Void> removeChallenge(@PathVariable String id, @PathVariable String challengeId) {
        projects.removeChallenge(id, challengeId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/challenges/order")
    public Project reorder(@PathVariable String id, @RequestBody List<String> challengeIds) {
        return projects.reorderChallenges(id, challengeIds);
    }

    @PostMapping(value = "/{id}/challenges/{challengeId}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Project upload(@PathVariable String id, @PathVariable String challengeId, @RequestPart("file") MultipartFile file) {
        return projects.uploadImage(id, challengeId, file);
    }

    @PostMapping("/{id}/challenges/{challengeId}/process")
    public Project process(@PathVariable String id, @PathVariable String challengeId, @RequestBody Map<String, Integer> body) {
        return projects.processGrid(id, challengeId,
                body.getOrDefault("width", 24),
                body.getOrDefault("height", 24),
                body.getOrDefault("maxColors", 8));
    }

    @PutMapping("/{id}/challenges/{challengeId}/pixels")
    public Project updatePixel(@PathVariable String id, @PathVariable String challengeId, @RequestBody Map<String, Object> body) {
        return projects.updatePixel(id, challengeId,
                ((Number) body.get("row")).intValue(),
                ((Number) body.get("col")).intValue(),
                String.valueOf(body.get("colorId")));
    }

    @GetMapping("/{id}/timeline")
    public Timeline timeline(@PathVariable String id, @RequestParam(defaultValue = "en-US") String language) {
        return timelines.generate(projects.get(id), language);
    }

    /** Local narration clip referenced by a {@code NARRATION_PLAYED} timeline event (same file the export mixes). */
    @GetMapping(value = "/{id}/narration/{language}/{group}/{file}", produces = "audio/wav")
    public ResponseEntity<Resource> narrationClip(@PathVariable String id, @PathVariable String language,
                                                  @PathVariable String group, @PathVariable String file) {
        Project project = projects.get(id);
        AudioSettings audio = project.challenges.isEmpty() ? null : project.challenges.getFirst().audio;
        if (!NarrationLibrary.usesLocal(audio)
                || !("common".equals(group) || group.equals(audio.narrationProjectKey))) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Narration clip not available");
        }
        var clip = narration.resolveClip(audio, language, group + "/" + file)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Narration clip not available"));
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .contentType(MediaType.parseMediaType("audio/wav"))
                .body(new FileSystemResource(clip.file()));
    }

    /** Original artwork cropped to the pixel grid's content box (what the final reveal transforms into). */
    @GetMapping(value = "/{id}/challenges/{challengeId}/original", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> originalArtwork(@PathVariable String id, @PathVariable String challengeId) throws IOException {
        Project project = projects.get(id);
        Challenge challenge = project.challenges.stream().filter(c -> c.id.equals(challengeId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Challenge not found"));
        var art = originals.forChallenge(project, challenge)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Original artwork not available"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(art.image(), "PNG", out);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .contentType(MediaType.IMAGE_PNG)
                .body(out.toByteArray());
    }

    /** The local soundtrack file the export mixes (only files inside the trusted resource root). */
    @GetMapping(value = "/{id}/soundtrack", produces = "audio/wav")
    public ResponseEntity<Resource> soundtrack(@PathVariable String id) {
        Project project = projects.get(id);
        AudioSettings audio = project.challenges.isEmpty() ? null : project.challenges.getFirst().audio;
        if (audio == null || audio.backgroundMusicFile == null || audio.backgroundMusicFile.isBlank()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "No soundtrack file configured");
        }
        Path file = Path.of(audio.backgroundMusicFile).toAbsolutePath().normalize();
        if (!paths.isWithinTrusted(file) || !Files.isRegularFile(file)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Soundtrack not available");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .contentType(MediaType.parseMediaType("audio/wav"))
                .body(new FileSystemResource(file));
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<Resource> export(@PathVariable String id) {
        Path zip = projects.exportZip(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + id + ".zip\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new FileSystemResource(zip));
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Project importProject(@RequestPart("file") MultipartFile file) {
        return projects.importZip(file);
    }
}
