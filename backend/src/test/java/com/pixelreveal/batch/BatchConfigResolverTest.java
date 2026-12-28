package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedBatchProject;
import com.pixelreveal.batch.BatchConfigResolver.ResolvedManifest;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.project.model.ProjectModels.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class BatchConfigResolverTest {
    @TempDir Path temp;
    BatchTestSupport t;
    Path manifestFile;

    @BeforeEach
    void setUp() throws IOException {
        t = new BatchTestSupport(temp);
        manifestFile = t.installRealManifest(null);
    }

    private ResolvedManifest resolveTree(ObjectNode tree) throws IOException {
        Path file = t.writeManifest("custom.json", tree);
        return t.resolver.resolveFile(file);
    }

    private ObjectNode firstProject(ObjectNode tree) {
        return (ObjectNode) tree.get("projects").get(0);
    }

    // ------------------------------------------------------------ real manifest

    @Test
    void resolvesRealManifestWithAccentedAndSpacedImageNames() {
        ResolvedManifest m = t.resolver.resolveFile(manifestFile);
        assertTrue(m.valid(), () -> String.join("; ", m.errors));
        assertEquals(4, m.projects.size());
        for (ResolvedBatchProject p : m.projects) {
            assertTrue(p.valid(), () -> p.id + ": " + p.errors);
            assertTrue(Files.isRegularFile(p.imagePath), p.imagePath.toString());
            assertTrue(p.imagePath.startsWith(t.resRoot.toAbsolutePath().normalize()));
        }
        ResolvedBatchProject lion = m.project("lion");
        assertTrue(lion.imagePath.getFileName().toString().startsWith("Leão Feliz"));
        assertEquals(600, lion.imageWidth);
        assertEquals(900, lion.imageHeight);
    }

    @Test
    void mapsProjectModelFields() {
        ResolvedBatchProject p = t.resolver.resolveFile(manifestFile).project("dinosaur");
        Project project = p.project;
        Challenge ch = project.challenges.getFirst();

        assertEquals("dinosaur", project.id);
        assertEquals("dinosaur", project.externalId);
        assertEquals("Dinosaur Challenge", project.name);
        assertNull(project.batchId, "batchId is set on import");
        assertEquals(Audience.MADE_FOR_KIDS, project.audience);
        assertEquals(java.util.List.of("en-US", "pt-BR"), project.outputLanguages);
        assertEquals(1080, project.video.width);
        assertEquals(1920, project.video.height);
        assertEquals(30, project.video.fps);
        assertEquals(32, project.video.durationSeconds);
        assertEquals(AspectRatio.VERTICAL_9_16, project.video.aspectRatio);
        assertFalse(project.engagement.commentPrompt, "allowCommentRequests=false");

        assertEquals(64, ch.gridWidth);
        assertEquals(112, ch.gridHeight);
        assertEquals(16, ch.maxColors);
        assertEquals(6, ch.maxVisibleSwatches);
        assertEquals(Difficulty.MEDIUM, ch.difficulty);
        assertEquals("Guess the Animal", ch.category);
        assertEquals(AnimationStyle.POP, ch.animation.style);
        assertEquals(PaintSequence.COLOR_BY_COLOR, ch.animation.sequence);
        assertEquals(42L, ch.animation.randomSeed);
        assertEquals(2, ch.quiz.countdownSeconds);

        assertEquals(SoundType.BUBBLE_POP, ch.audio.soundType);
        assertEquals("procedural-kids", ch.audio.backgroundMusicAssetId);
        assertEquals(0.2, ch.audio.backgroundMusicVolume, 1e-9);
        assertEquals(0.65, ch.audio.volume, 1e-9);
        assertTrue(ch.audio.narrationEnabled);
        assertEquals("local", ch.audio.narrationSource);

        assertEquals("pixel-reveal-en", project.languageChannelProfileIds.get("en-US"));
        assertEquals("pixel-reveal-br", project.languageChannelProfileIds.get("pt-BR"));

        assertEquals("Dinosaur", ch.localized.get("en-US").answer);
        assertEquals("Dinossauro", ch.localized.get("pt-BR").answer);
        assertEquals("Você consegue adivinhar o animal?", ch.localized.get("pt-BR").question);
        assertEquals("Parabéns!", ch.localized.get("pt-BR").congratulations);
        assertEquals("Did you get it right?", project.localized.get("en-US").engagementMessage);
        assertEquals("Adivinhe o Animal! | Pixel Reveal Brasil", project.localized.get("pt-BR").title);

        // quiz clues: every 3 completed colors
        assertEquals(2, ch.quiz.clues.size());
        assertEquals(3, ch.quiz.clues.get(0).afterColorsCompleted);
        assertEquals(6, ch.quiz.clues.get(1).afterColorsCompleted);
        assertEquals("It lived millions of years ago!", ch.quiz.clues.get(0).text.get("en-US"));
        assertEquals("Olhe as cores nas costas!", ch.quiz.clues.get(1).text.get("pt-BR"));
    }

    @Test
    void resolvesOutputDirectoriesAndFilenamePattern() {
        ResolvedManifest m = t.resolver.resolveFile(manifestFile);
        ResolvedBatchProject p = m.project("turtle");
        assertEquals(t.resRoot.resolve("turtle").toAbsolutePath().normalize(), p.outputDirectory);
        assertEquals(p.outputDirectory.toString(), p.project.outputDirectory);
        assertTrue(Path.of(p.project.outputDirectory).isAbsolute());
        assertEquals("turtle-challenge-en-US", p.filenameBase.get("en-US"));
        assertEquals("turtle-challenge-pt-BR", p.filenameBase.get("pt-BR"));
        assertEquals(p.imagePath.toString(), p.project.sourceImagePath);
    }

    @Test
    void reportsUnsupportedAttributesAsWarningsNotErrors() {
        ResolvedManifest m = t.resolver.resolveFile(manifestFile);
        assertTrue(m.valid());
        String all = String.join("\n", m.warnings);
        assertTrue(all.contains("defaults.audio.soundtrack.style"), all);
        assertTrue(all.contains("defaults.audio.soundtrack.bpm"), all);
        assertFalse(all.contains("defaults.audio.soundtrack.source"), all);
        assertTrue(all.contains("defaults.celebration.stars"), all);
        assertTrue(all.contains("defaults.palette.showColorNames"), all);

        ResolvedBatchProject dino = m.project("dinosaur");
        String projectWarnings = String.join("\n", dino.warnings);
        // Legacy theme labels (e.g. jungle-adventure) resolve to DEFAULT with a soft warning.
        assertTrue(projectWarnings.contains("theme"), projectWarnings);
        assertTrue(projectWarnings.toLowerCase().contains("jungle") || projectWarnings.contains("not recognized"),
                projectWarnings);
        assertTrue(projectWarnings.contains("projects[dinosaur].imageProcessing.colorCountAlternatives"), projectWarnings);
        assertTrue(projectWarnings.contains("projects[dinosaur].imageProcessing.higherQualityGrid"), projectWarnings);
        assertTrue(dino.valid(), "unsupported keys must never block");
        assertFalse(all.contains("projects["), "project-scoped findings stay on the project");
    }

    // ------------------------------------------------------------ inheritance / merging

    @Test
    void projectOverridesDefaultsAndNestedValuesInherit() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ObjectNode p = firstProject(tree);
        p.putObject("palette").put("maxVisibleSwatches", 4);
        p.putObject("audio").putObject("soundtrack").put("volume", 0.1);
        p.putObject("video").put("durationSeconds", 36);

        ResolvedManifest m = resolveTree(tree);
        ResolvedBatchProject dino = m.project("dinosaur");
        Challenge ch = dino.project.challenges.getFirst();
        assertEquals(4, ch.maxVisibleSwatches);
        assertEquals(0.1, ch.audio.backgroundMusicVolume, 1e-9);
        assertEquals("procedural-kids", ch.audio.backgroundMusicAssetId, "enabled inherited from defaults");
        assertEquals(0.65, ch.audio.volume, 1e-9, "painting volume inherited");
        assertEquals(36, dino.project.video.durationSeconds);
        assertEquals(1080, dino.project.video.width, "width inherited from defaults.video");
        // other projects untouched
        assertEquals(6, m.project("lion").project.challenges.getFirst().maxVisibleSwatches);
    }

    @Test
    void projectLanguagesReplaceDefaultLanguages() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ArrayNode langs = firstProject(tree).putArray("languages");
        langs.add("pt-BR");
        ResolvedBatchProject dino = resolveTree(tree).project("dinosaur");
        assertEquals(java.util.List.of("pt-BR"), dino.languages);
        assertEquals(java.util.List.of("pt-BR"), dino.project.outputLanguages);
        assertEquals(1, dino.filenameBase.size());
    }

    @Test
    void languageOverridesApplyToTextAndAreMergedPerLanguage() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ObjectNode pt = (ObjectNode) firstProject(tree).get("localizations").get("pt-BR");
        pt.put("answer", "Dino Rex");
        pt.putObject("audio").put("preventClipping", false); // non-text override: warned, not applied

        ResolvedBatchProject dino = resolveTree(tree).project("dinosaur");
        assertEquals("Dino Rex", dino.project.challenges.getFirst().localized.get("pt-BR").answer);
        assertEquals("Dinosaur", dino.project.challenges.getFirst().localized.get("en-US").answer);
        JsonNode ptMerged = dino.languageConfigs.get("pt-BR");
        assertEquals("Dino Rex", ptMerged.get("answer").asText());
        assertFalse(ptMerged.at("/audio/preventClipping").asBoolean(true));
        assertTrue(ptMerged.at("/audio/soundtrack/enabled").asBoolean(), "defaults still merged underneath");
        assertTrue(dino.warnings.stream().anyMatch(w -> w.contains("localizations.pt-BR.audio")), dino.warnings.toString());
    }

    @Test
    void filenamePatternIsConfigurableAndMustKeepLocale() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ((ObjectNode) tree.get("defaults").get("export")).put("filenamePattern", "{projectName}_{locale}");
        ResolvedBatchProject ok = resolveTree(tree).project("dinosaur");
        assertEquals("Dinosaur Challenge_pt-BR", ok.filenameBase.get("pt-BR"));

        ((ObjectNode) tree.get("defaults").get("export")).put("filenamePattern", "same-name");
        ResolvedBatchProject bad = resolveTree(tree).project("dinosaur");
        assertFalse(bad.valid());
        assertTrue(bad.errors.stream().anyMatch(e -> e.contains("{locale}")));
    }

    @Test
    void celebrationAndAudioMappingsAreTolerant() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ObjectNode defaults = (ObjectNode) tree.get("defaults");
        ((ObjectNode) defaults.get("celebration")).put("confetti", false);
        ((ObjectNode) defaults.get("audio").get("painting")).put("sound", "laser-zap");
        ((ObjectNode) defaults.get("audio").get("soundtrack")).put("source", "my-own-song.mp3");
        ((ObjectNode) tree.get("projects").get(0)).put("difficulty", "nightmare");
        ((ObjectNode) tree.get("projects").get(0)).put("category", "Fun Facts");

        ResolvedBatchProject dino = resolveTree(tree).project("dinosaur");
        assertTrue(dino.valid(), dino.errors.toString());
        Challenge ch = dino.project.challenges.getFirst();
        assertEquals(CelebrationEffect.STARS, ch.quiz.celebration);
        assertEquals(SoundType.BUBBLE_POP, ch.audio.soundType);
        assertEquals("procedural-kids", ch.audio.backgroundMusicAssetId, "procedural BGM is the valid fallback");
        assertEquals(Difficulty.MEDIUM, ch.difficulty);
        assertEquals("Fun Facts", ch.category);
        String w = String.join("\n", dino.warnings);
        assertTrue(w.contains("laser-zap"), w);
        assertTrue(w.contains("nightmare"), w);
    }

    @Test
    void soundtrackDisabledMeansNoBackgroundMusic() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ((ObjectNode) tree.get("defaults").get("audio").get("soundtrack")).put("enabled", false);
        Challenge ch = resolveTree(tree).project("lion").project.challenges.getFirst();
        assertNull(ch.audio.backgroundMusicAssetId);
    }

    @Test
    void noSoundtrackFilePathUsesBuiltInMusic() {
        Challenge ch = t.resolver.resolveFile(manifestFile).project("lion").project.challenges.getFirst();
        assertNull(ch.audio.backgroundMusicFile);
        assertEquals("procedural-kids", ch.audio.backgroundMusicAssetId);
    }

    @Test
    void soundtrackFilePathResolvesUnderManifestAndAppliesFades() throws Exception {
        Path wav = t.resRoot.resolve("audio").resolve("música tema.wav");
        Files.createDirectories(wav.getParent());
        writePcm16Wav(wav, 2, 48_000, 4_800);
        ObjectNode tree = t.realManifestTree();
        ((ObjectNode) tree.get("defaults").get("audio").get("soundtrack"))
                .put("filePath", "audio/música tema.wav")
                .put("fadeInSeconds", 1.5);

        ResolvedManifest m = resolveTree(tree);
        assertTrue(m.valid(), m.errors.toString());
        Challenge ch = m.project("turtle").project.challenges.getFirst();
        assertEquals(wav.toAbsolutePath().normalize().toString(), ch.audio.backgroundMusicFile);
        assertEquals(1.5, ch.audio.backgroundMusicFadeInSeconds, 1e-9);
        assertEquals(0.5, ch.audio.backgroundMusicFadeOutSeconds, 1e-9);
        assertFalse(String.join("\n", m.warnings).contains("soundtrack.filePath —"), m.warnings.toString());
    }

    @Test
    void missingOrInvalidSoundtrackFileIsBlocking() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ObjectNode st = (ObjectNode) tree.get("defaults").get("audio").get("soundtrack");
        st.put("filePath", "audio/missing.wav");
        ResolvedBatchProject dino = resolveTree(tree).project("dinosaur");
        assertFalse(dino.valid());
        assertTrue(dino.errors.stream().anyMatch(e -> e.contains("Soundtrack not found")), dino.errors.toString());

        Path notWav = t.resRoot.resolve("audio").resolve("song.wav");
        Files.createDirectories(notWav.getParent());
        Files.writeString(notWav, "definitely not a wav file, just some text padding padding padding");
        st.put("filePath", "audio/song.wav");
        dino = resolveTree(tree).project("dinosaur");
        assertFalse(dino.valid());
        assertTrue(dino.errors.stream().anyMatch(e -> e.contains("not usable")), dino.errors.toString());

        st.put("filePath", "../outside.wav");
        dino = resolveTree(tree).project("dinosaur");
        assertFalse(dino.valid());
    }

    static void writePcm16Wav(Path out, int channels, int rate, int frames) throws IOException {
        int dataLen = frames * channels * 2;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + dataLen).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + dataLen).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) channels)
                .putInt(rate).putInt(rate * channels * 2).putShort((short) (channels * 2)).putShort((short) 16);
        b.putInt(0x61746164).putInt(dataLen);
        for (int i = 0; i < frames; i++) {
            short s = (short) (Math.sin(i * 2 * Math.PI * 440 / rate) * 12_000);
            for (int c = 0; c < channels; c++) b.putShort(s);
        }
        Files.write(out, b.array());
    }

    // ------------------------------------------------------------ validation

    @Test
    void missingImageFileIsABlockingErrorForThatProjectOnly() throws Exception {
        Files.delete(t.resRoot.resolve("Elefante Feliz no Prado Ensolarado-3.png"));
        ResolvedManifest m = t.resolver.resolveFile(manifestFile);
        ResolvedBatchProject elephant = m.project("elephant");
        assertFalse(elephant.valid());
        assertTrue(elephant.errors.stream().anyMatch(e -> e.contains("not found or unreadable")), elephant.errors.toString());
        assertTrue(m.project("lion").valid());
        assertTrue(m.valid(), "manifest itself is fine; the project is flagged");
    }

    @Test
    void corruptImageIsReportedAsUnreadable() throws Exception {
        Files.writeString(t.resRoot.resolve("Leão Feliz na Savana Colorida-2.png"), "not a png");
        ResolvedBatchProject lion = t.resolver.resolveFile(manifestFile).project("lion");
        assertFalse(lion.valid());
        assertTrue(lion.errors.stream().anyMatch(e -> e.contains("Unreadable image")), lion.errors.toString());
    }

    @Test
    void missingImagePathIsAnError() throws Exception {
        ObjectNode tree = t.realManifestTree();
        firstProject(tree).remove("imagePath");
        ResolvedBatchProject p = resolveTree(tree).project("dinosaur");
        assertTrue(p.errors.stream().anyMatch(e -> e.contains("missing imagePath")), p.errors.toString());
    }

    @Test
    void imagePathTraversalIsRejected() throws Exception {
        Path secret = temp.resolve("secret.png");
        BatchTestSupport.writeArt(secret, 100, 100, 0);
        for (String bad : new String[]{"../secret.png", "..\\secret.png", secret.toString(), "sub/../../secret.png"}) {
            ObjectNode tree = t.realManifestTree();
            firstProject(tree).put("imagePath", bad);
            ResolvedBatchProject p = resolveTree(tree).project("dinosaur");
            assertFalse(p.valid(), bad);
            assertTrue(p.errors.stream().anyMatch(e -> e.contains("traversal") || e.contains("escapes")),
                    bad + " -> " + p.errors);
        }
    }

    @Test
    void outputDirectoryTraversalIsRejected() throws Exception {
        ObjectNode tree = t.realManifestTree();
        firstProject(tree).put("outputDirectory", "../../elsewhere");
        ResolvedBatchProject p = resolveTree(tree).project("dinosaur");
        assertFalse(p.valid());
        assertTrue(p.errors.stream().anyMatch(e -> e.contains("traversal")), p.errors.toString());
    }

    @Test
    void outputRootOutsideTrustedRootInvalidatesManifest() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.put("outputRoot", "../../../elsewhere");
        ResolvedManifest m = resolveTree(tree);
        assertFalse(m.valid());
        assertTrue(m.errors.stream().anyMatch(e -> e.contains("trusted")), m.errors.toString());
    }

    @Test
    void baseDirectoryOutsideTrustedRootInvalidatesManifest() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.put("baseDirectory", temp.getParent().toString());
        ResolvedManifest m = resolveTree(tree);
        assertFalse(m.valid());
    }

    @Test
    void schemaVersionAndManifestTypeAreChecked() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.remove("schemaVersion");
        assertTrue(resolveTree(tree).errors.stream().anyMatch(e -> e.contains("Missing schemaVersion")));

        tree = t.realManifestTree();
        tree.put("schemaVersion", 2);
        assertTrue(resolveTree(tree).errors.stream().anyMatch(e -> e.contains("Unsupported schemaVersion")));

        tree = t.realManifestTree();
        tree.put("manifestType", "something-else");
        ResolvedManifest wrongType = resolveTree(tree);
        assertFalse(wrongType.valid());
        assertTrue(wrongType.errors.stream().anyMatch(e -> e.contains("manifestType")));

        tree = t.realManifestTree();
        tree.remove("manifestType");
        assertFalse(resolveTree(tree).valid());
    }

    @Test
    void missingOrEmptyProjectsIsBlocking() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.remove("projects");
        assertTrue(resolveTree(tree).errors.stream().anyMatch(e -> e.contains("no projects")));
        tree.putArray("projects");
        assertTrue(resolveTree(tree).errors.stream().anyMatch(e -> e.contains("no projects")));
    }

    @Test
    void gridColorAndDurationLimitsAreEnforced() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ObjectNode p = firstProject(tree);
        ObjectNode ip = (ObjectNode) p.get("imageProcessing");
        ((ObjectNode) ip.get("grid")).put("columns", 200);
        ip.put("maxColors", 99);
        ((ObjectNode) p.get("video")).put("durationSeconds", 9_999);
        ResolvedBatchProject bad = resolveTree(tree).project("dinosaur");
        String errors = String.join("\n", bad.errors);
        assertTrue(errors.contains("Grid 200x112"), errors);
        assertTrue(errors.contains("maxColors 99"), errors);
        assertTrue(errors.contains("durationSeconds 9999"), errors);

        tree = t.realManifestTree();
        ((ObjectNode) ((ObjectNode) firstProject(tree).get("imageProcessing")).get("grid")).put("rows", 4);
        ((ObjectNode) firstProject(tree).get("video")).put("durationSeconds", 2);
        errors = String.join("\n", resolveTree(tree).project("dinosaur").errors);
        assertTrue(errors.contains("Grid 64x4"), errors);
        assertTrue(errors.contains("durationSeconds 2"), errors);
    }

    @Test
    void duplicateAndUnsafeProjectIdsAreErrors() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.get("projects").get(1).deepCopy();
        ((ObjectNode) tree.get("projects").get(1)).put("id", "dinosaur");
        ResolvedManifest m = resolveTree(tree);
        assertTrue(m.projects.get(1).errors.stream().anyMatch(e -> e.contains("Duplicate project id")));

        tree = t.realManifestTree();
        firstProject(tree).put("id", "../evil");
        assertTrue(resolveTree(tree).projects.get(0).errors.stream().anyMatch(e -> e.contains("Invalid project id")));
    }

    @Test
    void missingAnswerForALanguageIsAnError() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ((ObjectNode) firstProject(tree).get("localizations").get("pt-BR")).remove("answer");
        ResolvedBatchProject p = resolveTree(tree).project("dinosaur");
        assertTrue(p.errors.stream().anyMatch(e -> e.contains("localizations.pt-BR.answer")), p.errors.toString());
    }

    @Test
    void unknownChannelProfileFallsBackToLanguageDefault() throws Exception {
        ObjectNode tree = t.realManifestTree();
        ((ObjectNode) tree.get("defaults").get("channelProfiles")).put("pt-BR", "Canal Inexistente");
        ((ObjectNode) tree.get("defaults").get("channelProfiles")).put("en-US", "pixel-reveal-en");
        ResolvedBatchProject p = resolveTree(tree).project("dinosaur");
        assertEquals("pixel-reveal-en", p.project.languageChannelProfileIds.get("en-US"), "matched by id");
        assertEquals("pixel-reveal-br", p.project.languageChannelProfileIds.get("pt-BR"), "fallback by default language");
        assertTrue(p.warnings.stream().anyMatch(w -> w.contains("Canal Inexistente")));
    }

    // ------------------------------------------------------------ parsing

    @Test
    void parseManifestHandlesUtf8BomAndRejectsGarbage() {
        byte[] json = "{\"name\":\"Leão\"}".getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[json.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(json, 0, withBom, 3, json.length);
        assertEquals("Leão", t.resolver.parseManifest(withBom).get("name").asText());

        assertThrows(ApiException.class, () -> t.resolver.parseManifest("{ not json".getBytes(StandardCharsets.UTF_8)));
        assertThrows(ApiException.class, () -> t.resolver.parseManifest("[1,2]".getBytes(StandardCharsets.UTF_8)));
        assertThrows(ApiException.class, () -> t.resolver.parseManifest(new byte[0]));
    }

    @Test
    void manifestInSubdirectoryResolvesRelativeToItsOwnDirectory() throws Exception {
        Path sub = t.installRealManifest("pack one");
        ResolvedManifest m = t.resolver.resolveFile(sub);
        assertTrue(m.valid(), m.errors.toString());
        assertTrue(m.project("dinosaur").imagePath.startsWith(t.resRoot.resolve("pack one").toAbsolutePath().normalize()));
        assertEquals(t.resRoot.resolve("pack one").resolve("dinosaur").toAbsolutePath().normalize(),
                m.project("dinosaur").outputDirectory);
    }

    // ------------------------------------------------------------ known keys

    @Test
    void knownKeysCollectsUnsupportedAndUnknownPaths() throws Exception {
        ObjectNode tree = t.realManifestTree();
        tree.put("surprise", 1);
        ((ObjectNode) tree.get("defaults")).putObject("made-up").put("x", 1);
        firstProject(tree).put("flavour", "mint");
        var findings = ManifestKnownKeys.collectUnsupported(tree);
        var paths = findings.stream().map(ManifestKnownKeys.Finding::path).toList();
        assertTrue(paths.contains("surprise"), paths.toString());
        assertTrue(paths.contains("defaults.made-up"), paths.toString());
        assertTrue(paths.contains("projects[dinosaur].flavour"), paths.toString());
        assertFalse(paths.contains("projects[dinosaur].theme"), "theme is a supported leaf");
        assertTrue(paths.contains("defaults.audio.soundtrack.bpm"), paths.toString());
        assertFalse(paths.contains("defaults.video.width"), "supported keys are not reported");
        assertFalse(paths.stream().anyMatch(p -> p.contains("localizations.en-US.answer")));
        var unknown = findings.stream().filter(f -> f.kind() == ManifestKnownKeys.Kind.UNKNOWN).count();
        assertEquals(3, unknown);
    }
}
