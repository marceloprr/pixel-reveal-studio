package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.pixelreveal.batch.BatchJobState.ChildJob;
import com.pixelreveal.batch.BatchJobState.ChildStatus;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.rendering.RenderJob;
import com.pixelreveal.rendering.RenderOptions;
import com.pixelreveal.rendering.RenderingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BatchRenderServiceTest {
    @TempDir Path temp;
    BatchTestSupport t;
    RenderingService rendering;
    BatchRenderService service;
    Path summaryDir;

    /** One entry per enqueue() call, in order. */
    final List<Enqueued> enqueued = new CopyOnWriteArrayList<>();

    record Enqueued(String projectId, String language, RenderOptions options, RenderJob job) {}

    @BeforeEach
    void setUp() throws IOException {
        t = new BatchTestSupport(temp);
        summaryDir = Files.createDirectories(t.resRoot);
        rendering = mock(RenderingService.class);
        when(rendering.enqueue(any(), any(), any())).thenAnswer(inv -> {
            RenderJob job = new RenderJob();
            job.id = "job-" + (enqueued.size() + 1);
            job.projectId = inv.getArgument(0);
            job.language = inv.getArgument(1);
            enqueued.add(new Enqueued(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), job));
            return job;
        });
        service = new BatchRenderService(rendering, t.storage, t.props, t.mapper);
    }

    private ChildJob child(String project, String lang) {
        ChildJob j = new ChildJob();
        j.id = project + "-" + lang;
        j.projectId = project;
        j.projectName = project;
        j.language = lang;
        j.outputDirectory = t.resRoot.resolve(project).toString();
        j.filenameBase = project + "-challenge-" + lang;
        j.overwritePolicy = OverwritePolicy.SKIP;
        j.produceContactSheet = true;
        return j;
    }

    private BatchJobState createBatch(String id, String... projects) {
        List<ChildJob> jobs = new ArrayList<>();
        for (String p : projects) {
            jobs.add(child(p, "en-US"));
            jobs.add(child(p, "pt-BR"));
        }
        return service.createBatch(id, "Animal Challenges", "pixel-reveal-batch.json", summaryDir,
                OverwritePolicy.SKIP, List.of("warn"), jobs);
    }

    private static void await(BooleanSupplier condition, String what) throws InterruptedException {
        long end = System.currentTimeMillis() + 5_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("Timed out waiting for " + what);
            Thread.sleep(20);
        }
    }

    private void finish(Enqueued e, RenderJob.Status status, String error) {
        e.job().status = status;
        e.job().error = error;
        e.job().progress = status == RenderJob.Status.COMPLETED ? 1 : 0.3;
        if (status == RenderJob.Status.COMPLETED) {
            e.job().outputVideoPath = e.options().outputDirectory().resolve(e.options().filenameBase() + ".mp4").toString();
            e.job().outputThumbnailPath = e.options().outputDirectory().resolve(e.options().filenameBase() + "-thumbnail.png").toString();
            e.job().metadataPath = e.options().outputDirectory().resolve("publishing-" + e.language() + ".json").toString();
        }
        e.options().onComplete().accept(e.job());
    }

    private void completeNext(RenderJob.Status status, String error) throws InterruptedException {
        int idx = (int) enqueued.stream().filter(e -> e.job().status != RenderJob.Status.QUEUED).count();
        await(() -> enqueued.size() > idx, "enqueue #" + (idx + 1));
        finish(enqueued.get(idx), status, error);
    }

    // ------------------------------------------------------------ concurrency

    @Test
    void defaultConfigRunsOneRenderAtATime() throws Exception {
        assertEquals(1, t.props.rendering().maxConcurrentJobs());
        BatchJobState s = createBatch("b1", "dinosaur", "lion");
        service.renderRemaining("b1");

        await(() -> enqueued.size() == 1, "first enqueue");
        Thread.sleep(300);
        assertEquals(1, enqueued.size(), "second child must wait for the single render slot");
        assertEquals(ChildStatus.RUNNING, s.jobs.get(0).status);
        assertEquals(ChildStatus.QUEUED, s.jobs.get(1).status);
        assertEquals("dinosaur", enqueued.get(0).projectId());
        assertEquals("en-US", enqueued.get(0).language());

        finish(enqueued.get(0), RenderJob.Status.COMPLETED, null);
        await(() -> enqueued.size() == 2, "second enqueue after slot released");
        assertEquals("pt-BR", enqueued.get(1).language());
    }

    @Test
    void honoursConfiguredConcurrency() throws Exception {
        var props = new com.pixelreveal.config.AppProperties(t.props.storage(), t.props.ffmpeg(),
                new com.pixelreveal.config.AppProperties.Rendering(2, 10, 30), t.props.limits(), t.props.resources());
        BatchRenderService two = new BatchRenderService(rendering, t.storage, props, t.mapper);
        two.createBatch("b2", "x", null, summaryDir, OverwritePolicy.SKIP, List.of(),
                List.of(child("a", "en-US"), child("b", "en-US"), child("c", "en-US")));
        two.renderRemaining("b2");
        await(() -> enqueued.size() == 2, "two parallel enqueues");
        Thread.sleep(250);
        assertEquals(2, enqueued.size());
    }

    @Test
    void optionsCarryOutputPlanAndOverwritePolicy() throws Exception {
        BatchJobState s = createBatch("b3", "turtle");
        s.jobs.get(0).overwritePolicy = OverwritePolicy.VERSION;
        s.jobs.get(0).produceThumbnail = false;
        service.renderRemaining("b3");
        await(() -> enqueued.size() == 1, "enqueue");
        RenderOptions o = enqueued.get(0).options();
        assertEquals(t.resRoot.resolve("turtle"), o.outputDirectory());
        assertEquals("turtle-challenge-en-US", o.filenameBase());
        assertEquals(OverwritePolicy.VERSION, o.overwritePolicy());
        assertFalse(o.produceThumbnail());
        assertTrue(o.writePublishingMetadata());
        assertTrue(o.produceContactSheet());
        assertNotNull(o.onComplete());
    }

    // ------------------------------------------------------------ completion / summary / persistence

    @Test
    void completingEverythingWritesSummaryAndPersistsState() throws Exception {
        BatchJobState s = createBatch("done", "dinosaur", "lion");
        service.renderRemaining("done");
        for (int i = 0; i < 4; i++) completeNext(RenderJob.Status.COMPLETED, null);

        await(() -> s.status == BatchJobState.Status.COMPLETED && !s.dispatching, "batch completion");
        assertEquals(1.0, s.progress, 1e-9);
        Path summary = summaryDir.resolve("batch-render-summary.json");
        await(() -> Files.exists(summary), "summary file");
        JsonNode json = t.mapper.readTree(summary.toFile());
        assertEquals("done", json.get("batchId").asText());
        assertEquals("COMPLETED", json.get("status").asText());
        assertEquals(4, json.get("outputs").size());
        assertEquals(4, json.at("/counts/COMPLETED").asInt());
        JsonNode first = json.get("outputs").get(0);
        assertEquals("dinosaur", first.get("projectId").asText());
        assertTrue(first.get("video").asText().endsWith("dinosaur-challenge-en-US.mp4"));
        assertTrue(first.get("publishingMetadata").asText().endsWith("publishing-en-US.json"));

        Path state = t.storage.batchesDir().resolve("done").resolve("batch-state.json");
        assertTrue(Files.exists(state));
        JsonNode persisted = t.mapper.readTree(state.toFile());
        assertEquals("COMPLETED", persisted.get("status").asText());
        assertEquals(4, persisted.get("jobs").size());
        assertEquals(service.summary("done").get("batchId"), "done");
    }

    @Test
    void skippedRendersAreReportedAsCompletedAndSkipped() throws Exception {
        BatchJobState s = createBatch("skip", "lion");
        service.renderRemaining("skip");
        await(() -> enqueued.size() == 1, "enqueue");
        enqueued.get(0).job().skipped = true;
        finish(enqueued.get(0), RenderJob.Status.COMPLETED, null);
        assertEquals(ChildStatus.COMPLETED, s.jobs.get(0).status);
        assertTrue(s.jobs.get(0).skipped);
    }

    // ------------------------------------------------------------ cancel

    @Test
    void cancelSingleQueuedJobNeverReachesTheRenderer() throws Exception {
        BatchJobState s = createBatch("c1", "lion");
        service.cancelJob("c1", "lion-pt-BR");
        assertEquals(ChildStatus.CANCELLED, s.job("lion-pt-BR").status);
        service.retryJob("c1", "lion-en-US"); // kicks the dispatcher for the still-queued sibling
        await(() -> enqueued.size() == 1, "enqueue");
        assertEquals("en-US", enqueued.get(0).language());
        finish(enqueued.get(0), RenderJob.Status.COMPLETED, null);
        await(() -> !s.dispatching, "dispatcher idle");
        Thread.sleep(150);
        assertEquals(1, enqueued.size(), "cancelled pt-BR job must not be rendered");
        assertEquals(BatchJobState.Status.CANCELLED, s.status);
    }

    @Test
    void cancelRunningJobCancelsTheRenderJob() throws Exception {
        BatchJobState s = createBatch("c2", "lion");
        service.renderRemaining("c2");
        await(() -> enqueued.size() == 1, "enqueue");
        await(() -> s.jobs.get(0).renderJobId != null, "render job id recorded");
        service.cancelJob("c2", "lion-en-US");
        verify(rendering).cancel(enqueued.get(0).job().id);
        finish(enqueued.get(0), RenderJob.Status.CANCELLED, null);
        assertEquals(ChildStatus.CANCELLED, s.job("lion-en-US").status);
        // the next child still runs
        await(() -> enqueued.size() == 2, "next child");
        assertEquals("pt-BR", enqueued.get(1).language());
    }

    @Test
    void cancelWholeBatchStopsQueuedWorkAndCancelsRunningRender() throws Exception {
        BatchJobState s = createBatch("c3", "dinosaur", "lion");
        service.renderRemaining("c3");
        await(() -> enqueued.size() == 1, "first enqueue");
        await(() -> s.jobs.get(0).renderJobId != null, "render job id recorded");
        service.cancel("c3");
        verify(rendering).cancel(enqueued.get(0).job().id);
        assertTrue(s.jobs.stream().skip(1).allMatch(j -> j.status == ChildStatus.CANCELLED));

        finish(enqueued.get(0), RenderJob.Status.CANCELLED, null);
        await(() -> !s.dispatching, "dispatcher exit");
        assertEquals(BatchJobState.Status.CANCELLED, s.status);
        Thread.sleep(200);
        assertEquals(1, enqueued.size(), "nothing else is started after cancel");
        assertTrue(Files.exists(summaryDir.resolve("batch-render-summary.json")));
    }

    @Test
    void cancelUnknownJobIs404() {
        createBatch("c4", "lion");
        ApiException e = assertThrows(ApiException.class, () -> service.cancelJob("c4", "nope"));
        assertEquals(404, e.getStatus().value());
        assertThrows(ApiException.class, () -> service.get("missing"));
    }

    // ------------------------------------------------------------ retry

    @Test
    void failedJobCanBeRetriedAndOthersKeepTheirResult() throws Exception {
        BatchJobState s = createBatch("r1", "lion");
        service.renderRemaining("r1");
        completeNext(RenderJob.Status.FAILED, "ffmpeg exploded");
        completeNext(RenderJob.Status.COMPLETED, null);
        await(() -> !s.dispatching && s.status == BatchJobState.Status.FAILED, "batch FAILED");
        assertEquals("ffmpeg exploded", s.job("lion-en-US").error);
        assertEquals(ChildStatus.FAILED, s.job("lion-en-US").status);

        service.retryJob("r1", "lion-en-US");
        await(() -> enqueued.size() == 3, "retry enqueue");
        assertEquals("lion", enqueued.get(2).projectId());
        assertEquals("en-US", enqueued.get(2).language());
        assertEquals(2, s.job("lion-en-US").attempts);
        assertNull(s.job("lion-en-US").error);
        finish(enqueued.get(2), RenderJob.Status.COMPLETED, null);
        await(() -> s.status == BatchJobState.Status.COMPLETED, "batch COMPLETED after retry");
        assertEquals(3, enqueued.size(), "completed pt-BR must not render again");
    }

    @Test
    void retryRejectsCompletedAndRunningJobs() throws Exception {
        BatchJobState s = createBatch("r2", "lion");
        service.renderRemaining("r2");
        await(() -> enqueued.size() == 1, "enqueue");
        assertEquals(409, assertThrows(ApiException.class, () -> service.retryJob("r2", "lion-en-US")).getStatus().value());
        finish(enqueued.get(0), RenderJob.Status.COMPLETED, null);
        assertEquals(409, assertThrows(ApiException.class, () -> service.retryJob("r2", "lion-en-US")).getStatus().value());
    }

    @Test
    void renderRemainingCanIncludeFailedJobs() throws Exception {
        BatchJobState s = createBatch("r3", "lion");
        service.renderRemaining("r3");
        completeNext(RenderJob.Status.FAILED, "x");
        completeNext(RenderJob.Status.COMPLETED, null);
        await(() -> !s.dispatching, "idle");
        service.renderRemaining("r3"); // plain: failed stays failed
        Thread.sleep(150);
        assertEquals(2, enqueued.size());
        service.renderRemaining("r3", true);
        await(() -> enqueued.size() == 3, "failed job re-queued");
    }

    // ------------------------------------------------------------ resume

    @Test
    void resumeAfterRestartSkipsCompletedAndRequeuesInterruptedJobs() throws Exception {
        BatchJobState s = createBatch("resume", "dinosaur", "lion");
        s.jobs.get(0).status = ChildStatus.COMPLETED;           // dinosaur en-US done
        s.jobs.get(0).videoPath = "x.mp4";
        s.jobs.get(1).status = ChildStatus.COMPLETED;           // dinosaur pt-BR done
        s.jobs.get(2).status = ChildStatus.RUNNING;             // lion en-US was in flight at shutdown
        s.jobs.get(3).status = ChildStatus.CANCELLED;           // lion pt-BR cancelled earlier
        s.recompute();
        // persist via a no-op transition
        service.cancelJob("resume", "lion-pt-BR");

        BatchRenderService restarted = new BatchRenderService(rendering, t.storage, t.props, t.mapper);
        restarted.init();
        BatchJobState loaded = restarted.get("resume");
        assertEquals(ChildStatus.COMPLETED, loaded.job("dinosaur-en-US").status);
        assertEquals("x.mp4", loaded.job("dinosaur-en-US").videoPath);
        assertEquals(ChildStatus.QUEUED, loaded.job("lion-en-US").status, "RUNNING at shutdown → QUEUED");
        assertEquals(ChildStatus.CANCELLED, loaded.job("lion-pt-BR").status);
        assertTrue(enqueued.isEmpty(), "loading must not start rendering by itself");

        restarted.renderRemaining("resume");
        await(() -> enqueued.size() == 1, "interrupted job re-enqueued");
        assertEquals("lion", enqueued.get(0).projectId());
        assertEquals("en-US", enqueued.get(0).language());
        finish(enqueued.get(0), RenderJob.Status.COMPLETED, null);
        await(() -> enqueued.size() == 2, "cancelled job re-enqueued");
        assertEquals("pt-BR", enqueued.get(1).language());
        finish(enqueued.get(1), RenderJob.Status.COMPLETED, null);
        await(() -> loaded.status == BatchJobState.Status.COMPLETED, "resumed batch completes");
        assertTrue(enqueued.stream().noneMatch(e -> e.projectId().equals("dinosaur")),
                "COMPLETED jobs are never rendered again");
    }

    @Test
    void unreadableStateFilesAreIgnoredOnStartup() throws Exception {
        Path dir = Files.createDirectories(t.storage.batchesDir().resolve("garbage"));
        Files.writeString(dir.resolve("batch-state.json"), "{ nope");
        Files.createDirectories(t.storage.batchesDir().resolve("_uploads"));
        BatchRenderService fresh = new BatchRenderService(rendering, t.storage, t.props, t.mapper);
        fresh.init();
        assertTrue(fresh.list().isEmpty());
    }

    // ------------------------------------------------------------ start failure

    @Test
    void enqueueFailureMarksChildFailedAndFreesTheSlot() throws Exception {
        org.mockito.Mockito.doThrow(new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "Project not found"))
                .doAnswer(inv -> {
                    RenderJob job = new RenderJob();
                    job.id = "ok";
                    enqueued.add(new Enqueued(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), job));
                    return job;
                })
                .when(rendering).enqueue(any(), any(), any());
        BatchJobState s = createBatch("f1", "lion");
        service.renderRemaining("f1");
        await(() -> enqueued.size() == 1, "second child still runs");
        assertEquals(ChildStatus.FAILED, s.job("lion-en-US").status);
        assertEquals("Project not found", s.job("lion-en-US").error);
        verify(rendering, never()).cancel(any());
    }
}
