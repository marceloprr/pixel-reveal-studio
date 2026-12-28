package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pixelreveal.batch.BatchImportService.*;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.project.model.ProjectModels.Challenge;
import com.pixelreveal.project.model.ProjectModels.Project;
import com.pixelreveal.rendering.RenderJob;
import com.pixelreveal.rendering.RenderOptions;
import com.pixelreveal.rendering.RenderingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BatchImportServiceTest {
    @TempDir Path temp;
    BatchTestSupport t;
    Path manifest;
    RenderingService rendering;
    BatchRenderService renders;
    BatchImportService service;

    @BeforeEach
    void setUp() throws IOException {
        t = new BatchTestSupport(temp);
        manifest = t.installRealManifest(null);
        rendering = mock(RenderingService.class);
        renders = new BatchRenderService(rendering, t.storage, t.props, t.mapper);
        service = new BatchImportService(t.resolver, t.paths, t.projects, t.images, t.storage, renders);
    }

    private ImportRequest request(String... projectIds) {
        ImportRequest r = new ImportRequest();
        r.manifestPath = "pixel-reveal-batch.json";
        if (projectIds.length > 0) r.projectIds = List.of(projectIds);
        return r;
    }

    private BatchImportResult importPath(ImportRequest r) {
        return service.importBatch(r, ManifestSource.path(r.manifestPath));
    }

    private static String sha256(Path p) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }

    // ------------------------------------------------------------ preview

    @Test
    void previewListsProjectsOutputsAndWarnings() {
        BatchPreview preview = service.preview(ManifestSource.path("pixel-reveal-batch.json"));
        assertTrue(preview.valid, preview.errors.toString());
        assertEquals("Animal Challenges", preview.name);
        assertEquals(4, preview.projects.size());
        PreviewProject dino = preview.projects.getFirst();
        assertEquals("dinosaur", dino.id);
        assertTrue(dino.valid);
        assertTrue(dino.imageReadable);
        assertEquals(64, dino.gridColumns);
        assertEquals(112, dino.gridRows);
        assertEquals(2, dino.outputs.size());
        assertEquals("dinosaur-challenge-en-US.mp4", dino.outputs.get(0).videoFile);
        assertFalse(dino.outputs.get(0).exists);
        assertFalse(dino.alreadyImported);
        assertTrue(preview.warnings.stream().anyMatch(w -> w.contains("audio.soundtrack.style")));
        assertTrue(dino.warnings.stream().anyMatch(w -> w.toLowerCase().contains("theme")
                && (w.toLowerCase().contains("jungle") || w.contains("not recognized"))),
                String.join("\n", dino.warnings));
    }

    @Test
    void previewMarksExistingOutputsAndImportedProjects() throws Exception {
        importPath(request("dinosaur"));
        Files.writeString(t.resRoot.resolve("dinosaur").resolve("dinosaur-challenge-en-US.mp4"), "x");
        PreviewProject dino = service.preview(ManifestSource.path("pixel-reveal-batch.json")).projects.getFirst();
        assertTrue(dino.alreadyImported);
        assertTrue(dino.outputs.get(0).exists);
        assertFalse(dino.outputs.get(1).exists);
    }

    @Test
    void previewOfUploadedBytesReturnsUploadIdUsableForImport() throws Exception {
        byte[] bytes = Files.readAllBytes(manifest);
        BatchPreview preview = service.preview(ManifestSource.bytes(bytes));
        assertTrue(preview.valid, preview.errors.toString());
        assertNotNull(preview.uploadId);
        assertNull(preview.manifestPath);

        ImportRequest r = new ImportRequest();
        r.uploadId = preview.uploadId;
        r.projectIds = List.of("lion");
        BatchImportResult result = service.importBatch(r, ManifestSource.upload(preview.uploadId));
        assertEquals("CREATED", result.projects.getFirst().action);
        assertTrue(t.projects.get("lion").challenges.getFirst().grid != null);
    }

    @Test
    void invalidManifestIsRejectedOnImport() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.put("manifestType", "nope");
        t.writeManifest("bad.json", tree);
        ImportRequest r = new ImportRequest();
        r.manifestPath = "bad.json";
        ApiException e = assertThrows(ApiException.class, () -> service.importBatch(r, ManifestSource.path("bad.json")));
        assertTrue(e.getMessage().contains("manifestType"));
    }

    @Test
    void unknownProjectIdInSelectionIsRejected() {
        assertThrows(ApiException.class, () -> importPath(request("unicorn")));
    }

    // ------------------------------------------------------------ import

    @Test
    void importCreatesStableProjectProcessesImageAndWritesArtifacts() throws Exception {
        Path original = t.resRoot.resolve("Dinossauro Fofo na Selva Colorida-1.png");
        String before = sha256(original);

        BatchImportResult result = importPath(request("dinosaur"));
        assertEquals(1, result.projects.size());
        ImportedProject ip = result.projects.getFirst();
        assertEquals("CREATED", ip.action, ip.errors.toString());
        assertEquals("dinosaur", ip.projectId);
        assertFalse(result.renderStarted);

        Project p = t.projects.get("dinosaur");
        assertEquals("dinosaur", p.externalId);
        assertEquals(result.batchId, p.batchId);
        Challenge ch = p.challenges.getFirst();
        assertEquals(64, ch.grid.width);
        assertEquals(112, ch.grid.height);
        assertTrue(ch.palette.colors.size() >= 2 && ch.palette.colors.size() <= 16);
        assertNotNull(ch.imageAssetId);
        assertTrue(ch.quiz.clues.stream().allMatch(c -> c.afterColorsCompleted >= 1
                && c.afterColorsCompleted <= ch.palette.colors.size() - 1));

        Path outDir = t.resRoot.resolve("dinosaur").toAbsolutePath().normalize();
        assertEquals(outDir.toString(), p.outputDirectory);
        assertTrue(Files.isDirectory(outDir), "output directory created");
        assertTrue(Files.size(outDir.resolve("processed-artwork.png")) > 1_000);
        assertTrue(Files.size(t.storage.projectAssets("dinosaur").resolve("processed-artwork.png")) > 1_000);
        assertTrue(Files.exists(outDir.resolve("project.json")));
        Project copy = t.mapper.readValue(outDir.resolve("project.json").toFile(), Project.class);
        assertEquals("dinosaur", copy.id);
        assertEquals(64, copy.challenges.getFirst().grid.width);

        assertEquals(before, sha256(original), "original image in res/ must stay untouched");
        assertEquals(2, result.batch.jobs.size());
        assertEquals("dinosaur-challenge-en-US", result.batch.jobs.getFirst().filenameBase);
        assertTrue(Files.exists(t.storage.batchesDir().resolve(result.batchId).resolve("batch-state.json")));
    }

    @Test
    void importWithoutSelectionImportsAllProjectsAndCanFilterLanguages() throws Exception {
        ImportRequest r = request();
        r.languages = List.of("pt-BR");
        BatchImportResult result = importPath(r);
        assertEquals(4, result.projects.size());
        assertTrue(result.projects.stream().allMatch(p -> "CREATED".equals(p.action)),
                result.projects.stream().map(p -> p.errors).toList().toString());
        assertEquals(4, result.batch.jobs.size());
        assertTrue(result.batch.jobs.stream().allMatch(j -> j.language.equals("pt-BR")));
        for (String id : List.of("dinosaur", "elephant", "turtle", "lion")) {
            assertTrue(Files.isDirectory(t.resRoot.resolve(id)), id);
        }
    }

    @Test
    void duplicatePolicySkipKeepsExistingProject() throws Exception {
        importPath(request("lion"));
        Project first = t.projects.get("lion");
        BatchImportResult second = importPath(request("lion"));
        ImportedProject ip = second.projects.getFirst();
        assertEquals("SKIPPED", ip.action);
        assertEquals("lion", ip.projectId);
        assertEquals(first.updatedAt, t.projects.get("lion").updatedAt, "SKIP must not rewrite the project");
        assertEquals(second.batchId, second.batch.id);
        assertEquals(2, second.batch.jobs.size(), "existing project can still be rendered");
        assertNotEquals(second.batchId, t.projects.get("lion").batchId, "kept project keeps its original batchId");
    }

    @Test
    void duplicatePolicyUpdateReplacesProjectAndKeepsHistory() throws Exception {
        importPath(request("turtle"));
        Project first = t.projects.get("turtle");
        var record = new com.pixelreveal.project.model.ProjectModels.ExportRecord();
        record.id = "r1";
        record.language = "en-US";
        t.projects.appendExportRecord("turtle", record);

        ImportRequest r = request("turtle");
        r.duplicatePolicy = DuplicatePolicy.UPDATE;
        BatchImportResult second = importPath(r);
        assertEquals("UPDATED", second.projects.getFirst().action);
        Project updated = t.projects.get("turtle");
        assertEquals(second.batchId, updated.batchId);
        assertEquals(first.createdAt, updated.createdAt);
        assertEquals(1, updated.exportHistory.size());
        try (var files = Files.list(t.storage.projectAssets("turtle"))) {
            assertEquals(1, files.filter(f -> f.getFileName().toString().endsWith("Colorida-4.png")).count(),
                    "old assets replaced, not accumulated");
        }
    }

    @Test
    void duplicatePolicyDuplicateCreatesNewProjectAndOutputDirectory() throws Exception {
        importPath(request("elephant"));
        ImportRequest r = request("elephant");
        r.duplicatePolicy = DuplicatePolicy.DUPLICATE;
        BatchImportResult second = importPath(r);
        ImportedProject ip = second.projects.getFirst();
        assertEquals("DUPLICATED", ip.action, ip.errors.toString());
        assertEquals("elephant-2", ip.projectId);
        Project dup = t.projects.get("elephant-2");
        assertEquals("elephant", dup.externalId);
        assertEquals(t.resRoot.resolve("elephant-2").toAbsolutePath().normalize().toString(), dup.outputDirectory);
        assertTrue(Files.exists(t.resRoot.resolve("elephant-2").resolve("processed-artwork.png")));
        assertEquals("elephant-challenge-en-US", second.batch.jobs.getFirst().filenameBase,
                "filename tokens use the manifest id, not the suffixed project id");

        BatchImportResult third = importPath(r);
        assertEquals("elephant-3", third.projects.getFirst().projectId);
    }

    @Test
    void failedProjectDoesNotBlockTheOthers() throws Exception {
        Files.writeString(t.resRoot.resolve("Leão Feliz na Savana Colorida-2.png"), "broken");
        BatchImportResult result = importPath(request());
        ImportedProject lion = result.projects.stream().filter(p -> p.externalId.equals("lion")).findFirst().orElseThrow();
        assertEquals("FAILED", lion.action);
        assertFalse(lion.errors.isEmpty());
        assertEquals(3, result.projects.stream().filter(p -> "CREATED".equals(p.action)).count());
        assertEquals(6, result.batch.jobs.size());
    }

    @Test
    void importOutputsStayInsideTrustedRoot() throws Exception {
        importPath(request());
        try (var walk = Files.walk(temp)) {
            assertTrue(walk.filter(p -> p.getFileName().toString().equals("processed-artwork.png"))
                    .allMatch(p -> p.startsWith(t.resRoot) || p.startsWith(t.storageRoot)));
        }
    }

    // ------------------------------------------------------------ render hand-off

    @Test
    void startRenderQueuesOneChildAtATimeOnTheRenderingService() throws Exception {
        when(rendering.enqueue(any(), any(), any())).thenAnswer(inv -> {
            RenderJob job = new RenderJob();
            job.id = "render-" + inv.getArgument(1) + "-" + inv.getArgument(0);
            return job;
        });
        ImportRequest r = request("lion");
        r.startRender = true;
        r.overwritePolicy = com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy.VERSION;
        BatchImportResult result = importPath(r);
        assertTrue(result.renderStarted);

        var captor = org.mockito.ArgumentCaptor.forClass(RenderOptions.class);
        verify(rendering, timeout(3_000)).enqueue(eq("lion"), eq("en-US"), captor.capture());
        RenderOptions o = captor.getValue();
        assertEquals(t.resRoot.resolve("lion").toAbsolutePath().normalize(), o.outputDirectory());
        assertEquals("lion-challenge-en-US", o.filenameBase());
        assertEquals(com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy.VERSION, o.overwritePolicy());
        assertTrue(o.produceContactSheet());
        Mockito.verifyNoMoreInteractions(rendering); // concurrency 1: pt-BR waits for en-US
        renders.cancel(result.batchId);
    }
}
