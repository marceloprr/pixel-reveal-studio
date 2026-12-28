package com.pixelreveal.batch;

import com.pixelreveal.batch.BatchImportService.ImportRequest;
import com.pixelreveal.batch.BatchImportService.ManifestSource;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Baseline kids-favorites: opening question + spoken countdown without tick stacking. */
class KidsFavoritesNarrationVerifyTest {
    static final Path REAL_RES = Path.of("..", "res").toAbsolutePath().normalize();
    static final String MANIFEST = "kids-favorites-levels_20261212.json";

    @TempDir Path temp;
    BatchTestSupport t;
    BatchImportService service;

    @BeforeEach
    void setUp() throws IOException {
        Path res = temp.resolve("res");
        Files.createDirectories(res);
        Files.copy(REAL_RES.resolve(MANIFEST), res.resolve(MANIFEST));
        try (Stream<Path> files = Files.list(REAL_RES)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                Files.copy(f, res.resolve(f.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        // recognition overlays + nested artwork dirs used by the baseline manifest
        for (String dir : List.of("recognition", "dinosaur", "lion", "turtle", "audio")) {
            Path src = REAL_RES.resolve(dir);
            if (!Files.isDirectory(src)) continue;
            try (var walk = Files.walk(src)) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    Path out = res.resolve(dir).resolve(src.relativize(f).toString());
                    Files.createDirectories(out.getParent());
                    Files.copy(f, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        BatchTestSupport.copyNarrationLibrary(res);
        t = new BatchTestSupport(temp.resolve("data"), res);
        BatchRenderService renders = new BatchRenderService(mock(RenderingService.class), t.storage, t.props, t.mapper);
        service = new BatchImportService(t.resolver, t.paths, t.projects, t.images, t.storage, renders);
    }

    @Test
    void dinosaurEasyAttachesQuestionAndCountdownWithoutTicks() throws Exception {
        ImportRequest request = new ImportRequest();
        request.manifestPath = MANIFEST;
        var result = service.importBatch(request, ManifestSource.path(MANIFEST));
        assertFalse(result.projects.isEmpty(), "import failed: " + result);
        var imported = result.projects.stream()
                .filter(p -> "dinosaur-easy".equals(p.externalId) || "dinosaur-easy".equals(p.projectId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no dinosaur-easy in " + result.projects.stream()
                        .map(p -> p.externalId + "/" + p.projectId + "/" + p.errors).toList()));
        assertTrue(imported.errors == null || imported.errors.isEmpty(), String.valueOf(imported.errors));

        Project project = t.projects.get(imported.projectId);
        Challenge ch = project.challenges.getFirst();
        TimelineGenerator timelines = new TimelineGenerator(t.localization, new EngagementRules(t.localization),
                new PaintingOrderService(), new NarrationLibrary(t.resRoot.resolve("audio").resolve("narration")));
        Timeline tl = timelines.generate(project, "en-US");

        TimelineEvent question = tl.events.stream()
                .filter(e -> e.type == EventType.QUESTION_DISPLAYED).findFirst().orElseThrow();
        assertEquals("Can you guess the animal?", question.text);
        assertEquals("common/question.wav", question.audio.get("narrationClip"));

        TimelineEvent countdown = tl.events.stream()
                .filter(e -> e.type == EventType.COUNTDOWN_STARTED).findFirst().orElseThrow();
        assertEquals("common/countdown.wav", countdown.audio.get("narrationClip"));

        boolean ticks = tl.events.stream().anyMatch(e ->
                e.type == EventType.SOUND_PLAYED && Boolean.TRUE.equals(e.audio.get("countdownTick")));
        assertFalse(ticks, "spoken countdown must not stack CLOCK_TICK SFX");

        List<String> clips = tl.events.stream()
                .filter(e -> e.type == EventType.NARRATION_PLAYED)
                .map(e -> (String) e.audio.get("narrationClip")).toList();
        assertTrue(clips.contains("common/question.wav"), clips.toString());
        assertTrue(clips.contains("common/countdown.wav"), clips.toString());
        @SuppressWarnings("unchecked")
        List<String> rejected = (List<String>) ((Map<?, ?>) tl.metadata.get("narration")).get("rejected");
        assertEquals(List.of(), rejected);
    }
}
