package com.pixelreveal.rendering;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.batch.ContactSheetService;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.PixelGrid;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.publishing.PublishingService;
import com.pixelreveal.rendering.RenderJob.Status;
import com.pixelreveal.storage.StorageService;
import com.pixelreveal.thumbnail.ThumbnailService;
import com.pixelreveal.timeline.TimelineGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Batch-mode behaviour of RenderingService that does not need a real FFmpeg. */
class RenderingServiceBatchOptionsTest {
    @TempDir Path temp;
    FfmpegService ffmpeg;
    RenderingService service;

    @BeforeEach
    void setUp() {
        ProjectService projects = mock(ProjectService.class);
        Project project = new Project();
        project.id = "lion";
        project.externalId = "lion";
        project.name = "Lion Challenge";
        Challenge ch = new Challenge();
        ch.id = "c1";
        ch.grid = new PixelGrid();
        project.challenges.add(ch);
        when(projects.get("lion")).thenReturn(project);
        ffmpeg = mock(FfmpegService.class);
        // Run jobs inline so the test is deterministic.
        service = new RenderingService(Runnable::run, projects, mock(TimelineGenerator.class), mock(FrameRenderer.class),
                mock(AudioMixService.class), ffmpeg, mock(StorageService.class), mock(ChannelProfileService.class),
                mock(ThumbnailService.class), mock(PublishingService.class), mock(ContactSheetService.class),
                mock(AppProperties.class), new ObjectMapper());
    }

    @Test
    void skipPolicyKeepsExistingOutputWithoutTouchingFfmpeg() throws Exception {
        Path out = Files.createDirectories(temp.resolve("lion"));
        Path existing = Files.writeString(out.resolve("lion-challenge-en-US.mp4"), "precious");
        Files.writeString(out.resolve("lion-challenge-en-US-thumbnail.png"), "thumb");
        Files.writeString(out.resolve("publishing-en-US.json"), "{}");
        AtomicReference<RenderJob> done = new AtomicReference<>();
        RenderOptions options = new RenderOptions(out, "lion-challenge-en-US", null, OverwritePolicy.SKIP,
                true, true, true, null, done::set);

        RenderJob job = service.enqueue("lion", "en-US", options);

        assertEquals(Status.COMPLETED, job.status);
        assertTrue(job.skipped);
        assertEquals(existing.toString(), job.outputVideoPath);
        assertEquals(out.resolve("lion-challenge-en-US-thumbnail.png").toString(), job.outputThumbnailPath);
        assertEquals(out.resolve("publishing-en-US.json").toString(), job.metadataPath);
        assertEquals("precious", Files.readString(existing), "existing file untouched");
        assertSame(job, done.get(), "onComplete fires for skipped jobs");
        verifyNoInteractions(ffmpeg);
    }

    @Test
    void jobCancelledBeforeItStartsEndsCancelledAndStillCallsBack() throws Exception {
        List<RenderJob> executed = new ArrayList<>();
        ProjectService projects = mock(ProjectService.class);
        Project project = new Project();
        project.id = "lion";
        Challenge ch = new Challenge();
        ch.grid = new PixelGrid();
        project.challenges.add(ch);
        when(projects.get("lion")).thenReturn(project);
        // Capture the runnable instead of running it, so we can cancel while it is "queued".
        List<Runnable> queue = new ArrayList<>();
        RenderingService queued = new RenderingService(queue::add, projects, mock(TimelineGenerator.class),
                mock(FrameRenderer.class), mock(AudioMixService.class), ffmpeg, mock(StorageService.class),
                mock(ChannelProfileService.class), mock(ThumbnailService.class), mock(PublishingService.class),
                mock(ContactSheetService.class), mock(AppProperties.class), new ObjectMapper());
        RenderOptions options = RenderOptions.toDirectory(temp.resolve("out"), "x", OverwritePolicy.OVERWRITE)
                .withOnComplete(executed::add);

        RenderJob job = queued.enqueue("lion", "pt-BR", options);
        assertEquals(Status.QUEUED, job.status);
        queued.cancel(job.id);
        queue.getFirst().run();

        assertEquals(Status.CANCELLED, job.status);
        assertEquals(List.of(job), executed);
        verifyNoInteractions(ffmpeg);
        assertFalse(Files.exists(temp.resolve("out").resolve("x.mp4")));
    }

    @Test
    void enqueueRejectsProjectsWithoutGrid() {
        ProjectService projects = mock(ProjectService.class);
        Project empty = new Project();
        empty.id = "empty";
        when(projects.get("empty")).thenReturn(empty);
        RenderingService s = new RenderingService(Runnable::run, projects, mock(TimelineGenerator.class),
                mock(FrameRenderer.class), mock(AudioMixService.class), ffmpeg, mock(StorageService.class),
                mock(ChannelProfileService.class), mock(ThumbnailService.class), mock(PublishingService.class),
                mock(ContactSheetService.class), mock(AppProperties.class), new ObjectMapper());
        assertThrows(com.pixelreveal.common.ApiException.class, () -> s.enqueue("empty", "en-US", null));
    }

    // ------------------------------------------------------------ ffprobe validation

    private static String probe(String videoCodec, int w, int h, String audioCodec, double seconds) {
        String audio = audioCodec == null ? "" : ",{\"codec_name\":\"" + audioCodec + "\"}";
        return "{\"programs\":[],\"streams\":[{\"codec_name\":\"" + videoCodec + "\",\"width\":" + w
                + ",\"height\":" + h + ",\"r_frame_rate\":\"30/1\"}" + audio + "],\"format\":{\"duration\":\""
                + seconds + "\"}}";
    }

    @Test
    void validateProbeAcceptsGoodOutput() {
        assertDoesNotThrow(() -> RenderingService.validateProbe(new ObjectMapper(),
                probe("h264", 1080, 1920, "aac", 32.1), 1080, 1920, 32_000));
    }

    @Test
    void validateProbeToleratesLeadingFfprobeWarnings() {
        assertDoesNotThrow(() -> RenderingService.validateProbe(new ObjectMapper(),
                "[warn] something\n" + probe("h264", 1080, 1920, "aac", 32.0), 1080, 1920, 32_000));
    }

    @Test
    void validateProbeRejectsWrongCodecSizeMissingAudioAndDuration() {
        ObjectMapper m = new ObjectMapper();
        var wrongCodec = assertThrows(IllegalStateException.class, () ->
                RenderingService.validateProbe(m, probe("hevc", 1080, 1920, "aac", 32), 1080, 1920, 32_000));
        assertTrue(wrongCodec.getMessage().contains("h264"));
        var wrongSize = assertThrows(IllegalStateException.class, () ->
                RenderingService.validateProbe(m, probe("h264", 720, 1280, "aac", 32), 1080, 1920, 32_000));
        assertTrue(wrongSize.getMessage().contains("720x1280"));
        var noAudio = assertThrows(IllegalStateException.class, () ->
                RenderingService.validateProbe(m, probe("h264", 1080, 1920, null, 32), 1080, 1920, 32_000));
        assertTrue(noAudio.getMessage().contains("aac"));
        var shortVideo = assertThrows(IllegalStateException.class, () ->
                RenderingService.validateProbe(m, probe("h264", 1080, 1920, "aac", 12), 1080, 1920, 32_000));
        assertTrue(shortVideo.getMessage().contains("duration"));
        assertThrows(IllegalStateException.class, () ->
                RenderingService.validateProbe(m, "no json here", 1080, 1920, 32_000));
        assertThrows(IllegalStateException.class, () ->
                RenderingService.validateProbe(m, probe("h264", 1080, 1920, "aac", 0), 1080, 1920, 32_000));
    }

    @Test
    void renderOptionsFilenamePatternAndSanitizing() {
        assertEquals("lion-challenge-pt-BR", RenderOptions.applyPattern(null, "lion", "Lion", "pt-BR"));
        assertEquals("Lion_pt-BR", RenderOptions.applyPattern("{projectName}_{locale}", "lion", "Lion", "pt-BR"));
        assertEquals("a_b_lion", RenderOptions.applyPattern("a/b:{projectId}", "lion", "Lion", "en-US"));
        assertEquals("Leão Feliz", RenderOptions.sanitizeFileStem("Leão Feliz"));
        assertEquals("output", RenderOptions.sanitizeFileStem(".."));
    }
}
