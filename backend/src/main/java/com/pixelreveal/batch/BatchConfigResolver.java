package com.pixelreveal.batch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pixelreveal.audio.WavPcm;
import com.pixelreveal.batch.BatchManifestModels.*;
import com.pixelreveal.channel.ChannelProfile;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationAssetService;
import com.pixelreveal.narration.NarrationCatalog;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.project.DifficultyPreset;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.rendering.RenderOptions;
import com.pixelreveal.theme.SeasonalTheme;
import com.pixelreveal.theme.SeasonalThemes;
import com.pixelreveal.theme.ThemeAudioHints;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Parses a batch manifest and resolves every project into a fully merged config
 * (defaults ← project ← language overrides) plus a mapped {@link Project}, warnings and errors.
 */
@Service
public class BatchConfigResolver {
    public static final String PROCEDURAL_BGM = SeasonalThemes.PROCEDURAL_KIDS_BGM;
    public static final String PROCEDURAL_CHRISTMAS_BGM = SeasonalThemes.PROCEDURAL_CHRISTMAS_BGM;
    public static final String DEFAULT_FILENAME_PATTERN = "{projectId}-challenge-{locale}";
    private static final Pattern SAFE_ID = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N}._-]{0,79}$");
    private static final Set<String> LANGUAGE_TEXT_KEYS = Set.of(
            "answer", "question", "clues", "congratulations", "outroMessage", "title", "narration");

    private final ObjectMapper mapper;
    private final BatchPathService paths;
    private final AppProperties props;
    private final ChannelProfileService channelProfiles;
    private final NarrationAssetService narrationAssets;
    private final LocalizationService localization = new LocalizationService();

    public BatchConfigResolver(ObjectMapper mapper, BatchPathService paths, AppProperties props,
                               ChannelProfileService channelProfiles) {
        this(mapper, paths, props, channelProfiles, new NarrationAssetService(props));
    }

    @Autowired
    public BatchConfigResolver(ObjectMapper mapper, BatchPathService paths, AppProperties props,
                               ChannelProfileService channelProfiles, NarrationAssetService narrationAssets) {
        this.mapper = mapper;
        this.paths = paths;
        this.props = props;
        this.channelProfiles = channelProfiles;
        this.narrationAssets = narrationAssets;
    }

    // ---------------------------------------------------------------- result types

    public static class ResolvedManifest {
        public int schemaVersion;
        public String manifestType;
        public String name;
        public Path manifestFile;
        public Path manifestDir;
        public Path baseDirectory;
        public Path outputRoot;
        public String rawOutputRoot;
        public final List<String> warnings = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();
        public final List<ResolvedBatchProject> projects = new ArrayList<>();

        public boolean valid() {
            return errors.isEmpty();
        }

        public ResolvedBatchProject project(String id) {
            return projects.stream().filter(p -> id.equals(p.id)).findFirst().orElse(null);
        }
    }

    public static class ResolvedBatchProject {
        public int index;
        public String id;
        public String name;
        public Path imagePath;
        public Path outputDirectory;
        public int imageWidth;
        public int imageHeight;
        public List<String> languages = new ArrayList<>();
        public JsonNode mergedConfig;
        public Map<String, JsonNode> languageConfigs = new LinkedHashMap<>();
        public ManifestProject config;
        public Project project;
        public ExportConfig export = new ExportConfig();
        public Map<String, String> filenameBase = new LinkedHashMap<>();
        public final List<String> warnings = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();

        public boolean valid() {
            return errors.isEmpty();
        }
    }

    // ---------------------------------------------------------------- parsing

    public JsonNode parseManifest(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Manifest is empty");
        }
        int offset = bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF ? 3 : 0;
        try {
            JsonNode root = mapper.readTree(new String(bytes, offset, bytes.length - offset, StandardCharsets.UTF_8));
            if (root == null || !root.isObject()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Manifest must be a JSON object");
            }
            return root;
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid manifest JSON: " + e.getOriginalMessage());
        }
    }

    public ResolvedManifest resolveFile(Path manifestFile) {
        try {
            JsonNode root = parseManifest(Files.readAllBytes(manifestFile));
            ResolvedManifest resolved = resolve(root, manifestFile.toAbsolutePath().normalize().getParent());
            resolved.manifestFile = manifestFile;
            return resolved;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cannot read manifest: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- manifest resolution

    /** @param manifestDir directory relative paths resolve against (trusted root for uploaded manifests) */
    public ResolvedManifest resolve(JsonNode root, Path manifestDir) {
        ResolvedManifest out = new ResolvedManifest();
        out.manifestDir = manifestDir.toAbsolutePath().normalize();
        out.schemaVersion = root.path("schemaVersion").asInt(0);
        out.manifestType = root.path("manifestType").asText(null);
        out.name = root.path("name").asText("Batch");

        if (!root.hasNonNull("schemaVersion")) {
            out.errors.add("Missing schemaVersion");
        } else if (out.schemaVersion != BatchManifestModels.SCHEMA_VERSION) {
            out.errors.add("Unsupported schemaVersion " + root.get("schemaVersion").asText()
                    + " (expected " + BatchManifestModels.SCHEMA_VERSION + ")");
        }
        if (out.manifestType == null || !BatchManifestModels.MANIFEST_TYPE.equals(out.manifestType)) {
            out.errors.add("manifestType must be \"" + BatchManifestModels.MANIFEST_TYPE + "\""
                    + (out.manifestType == null ? " (missing)" : " (found \"" + out.manifestType + "\")"));
        }
        JsonNode projectsNode = root.get("projects");
        if (projectsNode == null || !projectsNode.isArray() || projectsNode.isEmpty()) {
            out.errors.add("Manifest has no projects");
        }

        try {
            out.baseDirectory = paths.resolveBaseDirectory(out.manifestDir, text(root, "baseDirectory"));
        } catch (ApiException e) {
            out.errors.add(e.getMessage());
        }
        out.rawOutputRoot = text(root, "outputRoot");
        try {
            out.outputRoot = paths.resolveOutputRoot(out.manifestDir, out.rawOutputRoot);
        } catch (ApiException e) {
            out.errors.add(e.getMessage());
        }

        // Unsupported / unknown properties → warnings (defaults-level reported once, project-level per project).
        List<ManifestKnownKeys.Finding> findings = ManifestKnownKeys.collectUnsupported(root);
        Set<String> seen = new LinkedHashSet<>();
        for (ManifestKnownKeys.Finding f : findings) {
            if (seen.add(f.message())) out.warnings.add(f.message());
        }

        if (out.baseDirectory == null || out.outputRoot == null || projectsNode == null || !projectsNode.isArray()) {
            return out;
        }

        JsonNode defaults = root.path("defaults").isObject() ? root.get("defaults") : mapper.createObjectNode();
        List<ChannelProfile> profiles = safeProfiles();
        Set<String> ids = new HashSet<>();
        int index = 0;
        for (JsonNode projectNode : projectsNode) {
            ResolvedBatchProject rp = resolveProject(index++, defaults, projectNode, out, profiles);
            if (rp.id != null && !ids.add(rp.id)) {
                rp.errors.add("Duplicate project id: " + rp.id);
            }
            out.projects.add(rp);
        }
        // Surface per-project findings that are specific to that project.
        for (ResolvedBatchProject rp : out.projects) {
            String prefix = "projects[" + (rp.id == null ? rp.index : rp.id) + "]";
            for (ManifestKnownKeys.Finding f : findings) {
                if (f.path().startsWith(prefix)) rp.warnings.add(f.message());
            }
        }
        // Avoid repeating project-scoped findings at manifest level.
        out.warnings.removeIf(w -> w.contains(" projects["));
        return out;
    }

    private List<ChannelProfile> safeProfiles() {
        try {
            return channelProfiles.list();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // ---------------------------------------------------------------- project resolution

    private ResolvedBatchProject resolveProject(int index, JsonNode defaults, JsonNode projectNode,
                                                ResolvedManifest manifest, List<ChannelProfile> profiles) {
        ResolvedBatchProject rp = new ResolvedBatchProject();
        rp.index = index;
        if (projectNode == null || !projectNode.isObject()) {
            rp.errors.add("Project #" + index + " must be an object");
            return rp;
        }
        rp.id = text(projectNode, "id");
        if (rp.id == null) {
            rp.errors.add("Project #" + index + " is missing id");
        } else if (!SAFE_ID.matcher(rp.id).matches()) {
            rp.errors.add("Invalid project id \"" + rp.id + "\" (letters, digits, '.', '_' and '-' only)");
        }
        String label = rp.id == null ? "#" + index : rp.id;

        ObjectNode projectBase = projectNode.deepCopy();
        projectBase.remove("localizations");
        ObjectNode merged = ConfigMergeUtil.mergeAll(defaults, projectBase);
        rp.mergedConfig = merged;
        try {
            rp.config = mapper.treeToValue(merged, ManifestProject.class);
        } catch (JsonProcessingException e) {
            rp.errors.add("Invalid configuration for " + label + ": " + e.getOriginalMessage());
            return rp;
        }
        ManifestProject cfg = rp.config;
        rp.name = cfg.name == null || cfg.name.isBlank() ? rp.id : cfg.name;

        // languages
        LinkedHashSet<String> langs = new LinkedHashSet<>();
        if (cfg.languages != null) {
            for (String l : cfg.languages) {
                if (l != null && !l.isBlank()) langs.add(l.trim());
            }
        }
        if (langs.isEmpty()) {
            langs.addAll(List.of("en-US", "pt-BR"));
            rp.warnings.add("No languages configured; defaulting to en-US, pt-BR");
        }
        rp.languages = new ArrayList<>(langs);

        // image
        resolveImage(rp, manifest);
        // output directory
        try {
            rp.outputDirectory = paths.resolveOutputDirectory(manifest.manifestDir, manifest.rawOutputRoot,
                    cfg.outputDirectory, rp.id == null ? "project-" + index : rp.id);
        } catch (ApiException e) {
            rp.errors.add(e.getMessage());
        }

        // language configs
        JsonNode localizations = projectNode.path("localizations");
        for (String lang : rp.languages) {
            JsonNode langNode = localizations.path(lang);
            ObjectNode langMerged = ConfigMergeUtil.mergeAll(merged, langNode.isObject() ? langNode : null);
            rp.languageConfigs.put(lang, langMerged);
            if (langNode.isObject()) {
                for (Iterator<String> it = langNode.fieldNames(); it.hasNext(); ) {
                    String key = it.next();
                    if (!LANGUAGE_TEXT_KEYS.contains(key)) {
                        rp.warnings.add("localizations." + lang + "." + key
                                + " override is not applied (only text overrides are supported per language)");
                    }
                }
            }
        }

        validateAndMap(rp, manifest, profiles);
        return rp;
    }

    private void resolveImage(ResolvedBatchProject rp, ResolvedManifest manifest) {
        ManifestProject cfg = rp.config;
        if (cfg.imagePath == null || cfg.imagePath.isBlank()) {
            rp.errors.add("Project " + label(rp) + " is missing imagePath");
            return;
        }
        try {
            rp.imagePath = paths.resolveImage(manifest.baseDirectory, cfg.imagePath);
        } catch (ApiException e) {
            rp.errors.add("Project " + label(rp) + ": " + e.getMessage());
            return;
        }
        if (!Files.isRegularFile(rp.imagePath) || !Files.isReadable(rp.imagePath)) {
            rp.errors.add("Image not found or unreadable: " + cfg.imagePath);
            return;
        }
        try (ImageInputStream in = ImageIO.createImageInputStream(rp.imagePath.toFile())) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) {
                rp.errors.add("Unreadable image (unsupported format): " + cfg.imagePath);
                return;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                rp.imageWidth = reader.getWidth(0);
                rp.imageHeight = reader.getHeight(0);
            } finally {
                reader.dispose();
            }
            int max = props.limits().maxImageDimension();
            if (rp.imageWidth > max || rp.imageHeight > max) {
                rp.errors.add("Image " + cfg.imagePath + " is " + rp.imageWidth + "x" + rp.imageHeight
                        + "; max dimension is " + max);
            }
        } catch (IOException | RuntimeException e) {
            rp.errors.add("Unreadable image: " + cfg.imagePath + " (" + e.getMessage() + ")");
        }
    }

    private static String label(ResolvedBatchProject rp) {
        return rp.id == null ? "#" + rp.index : rp.id;
    }

    private void validateAndMap(ResolvedBatchProject rp, ResolvedManifest manifest, List<ChannelProfile> profiles) {
        ManifestProject cfg = rp.config;
        AppProperties.Limits limits = props.limits();

        // --- image processing limits
        ImageProcessingConfig ip = cfg.imageProcessing == null ? new ImageProcessingConfig() : cfg.imageProcessing;
        int cols = 48;
        int rows = 48;
        if (ip.grid == null || ip.grid.columns == null || ip.grid.rows == null) {
            rp.warnings.add("imageProcessing.grid missing; using 48x48");
        } else {
            cols = ip.grid.columns;
            rows = ip.grid.rows;
        }
        if (cols < limits.minGridSize() || cols > limits.maxGridSize()
                || rows < limits.minGridSize() || rows > limits.maxGridSize()) {
            rp.errors.add("Grid " + cols + "x" + rows + " is outside the allowed range "
                    + limits.minGridSize() + ".." + limits.maxGridSize());
        }
        int maxColors = 16;
        if (ip.maxColors == null) {
            rp.warnings.add("imageProcessing.maxColors missing; using 16");
        } else {
            maxColors = ip.maxColors;
        }
        if (maxColors < 2 || maxColors > limits.maxColors()) {
            rp.errors.add("maxColors " + maxColors + " is outside the allowed range 2.." + limits.maxColors());
        }
        if (Boolean.FALSE.equals(ip.preserveAspectRatio)) {
            rp.warnings.add("imageProcessing.preserveAspectRatio=false is not supported; aspect ratio is always preserved");
        }
        if (Boolean.TRUE.equals(ip.dithering)) {
            rp.warnings.add("imageProcessing.dithering=true is not supported; dithering is off");
        }

        // --- difficulty preset (only for projects that opt into reveal modes / the original-art finale)
        AnimationConfig an = cfg.animation == null ? new AnimationConfig() : cfg.animation;
        boolean studio = an.revealMode != null || cfg.finalReveal != null;
        Difficulty difficulty = parseDifficulty(cfg.difficulty, rp);
        DifficultyPreset preset = studio ? DifficultyPreset.of(difficulty) : null;

        // --- video
        VideoConfig v = cfg.video == null ? new VideoConfig() : cfg.video;
        int duration = v.durationSeconds != null ? v.durationSeconds : preset != null ? preset.durationSeconds() : 30;
        if (v.durationSeconds == null && preset == null) rp.warnings.add("video.durationSeconds missing; using 30");
        if (duration < 5 || duration > limits.maxDurationSeconds()) {
            rp.errors.add("video.durationSeconds " + duration + " is outside the allowed range 5.."
                    + limits.maxDurationSeconds());
        }
        int width = v.width == null ? 1080 : v.width;
        int height = v.height == null ? 1920 : v.height;
        int fps = v.fps == null ? props.rendering().defaultFps() : v.fps;
        if (width < 64 || height < 64 || width > 4096 || height > 4096) {
            rp.errors.add("video size " + width + "x" + height + " is outside 64..4096");
        }
        if (fps < 1 || fps > 60) {
            rp.errors.add("video.fps " + fps + " is outside 1..60");
        }
        if (v.videoCodec != null && !v.videoCodec.equalsIgnoreCase("h264")) {
            rp.warnings.add("video.videoCodec=" + v.videoCodec + " ignored; output is h264");
        }
        if (v.audioCodec != null && !v.audioCodec.equalsIgnoreCase("aac")) {
            rp.warnings.add("video.audioCodec=" + v.audioCodec + " ignored; output is aac");
        }
        AspectRatio aspect = parseAspect(v.aspectRatio, width, height, rp);

        // --- export
        ExportConfig ex = cfg.export == null ? new ExportConfig() : cfg.export;
        rp.export.video = ex.video == null || ex.video;
        rp.export.thumbnail = ex.thumbnail == null || ex.thumbnail;
        rp.export.publishingMetadata = ex.publishingMetadata == null || ex.publishingMetadata;
        rp.export.contactSheet = ex.contactSheet != null && ex.contactSheet;
        rp.export.overwriteExisting = ex.overwriteExisting != null && ex.overwriteExisting;
        rp.export.filenamePattern = ex.filenamePattern == null || ex.filenamePattern.isBlank()
                ? DEFAULT_FILENAME_PATTERN : ex.filenamePattern;
        if (Boolean.FALSE.equals(ex.video)) {
            rp.warnings.add("export.video=false is not supported; the video is always rendered");
        }
        if (rp.languages.size() > 1 && !rp.export.filenamePattern.contains("{locale}")) {
            rp.errors.add("export.filenamePattern must contain {locale} when rendering several languages");
        }
        for (String lang : rp.languages) {
            rp.filenameBase.put(lang, RenderOptions.applyPattern(rp.export.filenamePattern, rp.id, rp.name, lang));
        }

        // --- Project
        Project p = new Project();
        rp.project = p;
        p.id = rp.id;
        p.externalId = rp.id;
        p.name = rp.name;
        p.createdAt = Instant.now();
        p.updatedAt = p.createdAt;
        p.outputLanguages = new ArrayList<>(rp.languages);
        p.sourceImagePath = rp.imagePath == null ? null : rp.imagePath.toString();
        p.outputDirectory = rp.outputDirectory == null ? null : rp.outputDirectory.toString();
        p.audience = parseAudience(cfg.audience, rp);
        p.video.width = width;
        p.video.height = height;
        p.video.fps = fps;
        p.video.durationSeconds = duration;
        p.video.aspectRatio = aspect;
        SeasonalThemes.unrecognizedThemeWarning(cfg.theme).ifPresent(rp.warnings::add);
        p.sceneTheme = SeasonalThemes.normalizeWire(cfg.theme);

        String unpainted = an.unpaintedCellColor;
        if (unpainted != null && isHex(unpainted)) {
            p.video.uncoloredBackground = unpainted.length() > 7 ? unpainted.substring(0, 7) : unpainted;
        } else if (unpainted != null) {
            rp.warnings.add("animation.unpaintedCellColor \"" + unpainted + "\" is not a #RRGGBB color; ignored");
        }

        EngagementConfig en = cfg.engagement == null ? new EngagementConfig() : cfg.engagement;
        p.engagement.enabled = en.enabled == null || en.enabled;
        p.engagement.commentPrompt = en.allowCommentRequests == null || en.allowCommentRequests;
        // Optional like prompt is disabled by default for content directed at young children (Requirement 6).
        if (en.likePromptEnabled != null) {
            p.engagement.thumbsUp = en.likePromptEnabled;
        } else if (p.audience == Audience.MADE_FOR_KIDS) {
            p.engagement.thumbsUp = false;
        }
        if (en.subscribeAfterClue != null) p.engagement.subscribeAfterClue = Math.max(0, en.subscribeAfterClue);
        if (en.likeAfterClue != null) p.engagement.likeAfterClue = Math.max(0, en.likeAfterClue);
        if (en.endAfterCelebration != null) p.engagement.endAfterCelebration = en.endAfterCelebration;
        if (p.audience == Audience.MADE_FOR_KIDS) p.engagement.commentPrompt = false;

        // --- Challenge
        Challenge ch = new Challenge();
        p.challenges.add(ch);
        ch.id = rp.id + "-challenge";
        ch.name = rp.name;
        ch.category = humanize(cfg.category, "Guess the Animal");
        ch.difficulty = difficulty;
        ch.gridWidth = cols;
        ch.gridHeight = rows;
        ch.maxColors = maxColors;
        if (ip.contentMarginCells != null) {
            if (ip.contentMarginCells < 0 || ip.contentMarginCells > 10) {
                rp.errors.add("imageProcessing.contentMarginCells must be 0..10");
            }
            ch.contentMarginCells = ip.contentMarginCells;
        } else if (studio) {
            ch.contentMarginCells = 1;
        }
        PaletteConfig pal = cfg.palette == null ? new PaletteConfig() : cfg.palette;
        ch.maxVisibleSwatches = pal.maxVisibleSwatches == null ? 0 : pal.maxVisibleSwatches;
        if (ch.maxVisibleSwatches < 0) {
            rp.errors.add("palette.maxVisibleSwatches must be >= 0");
        }
        ch.animation.style = parseEnum(AnimationStyle.class, an.style, AnimationStyle.POP, "animation.style", rp);
        ch.animation.sequence = parseEnum(PaintSequence.class, an.paintingOrder, PaintSequence.COLOR_BY_COLOR,
                "animation.paintingOrder", rp);
        if (an.randomSeed != null) ch.animation.randomSeed = an.randomSeed;
        ch.animation.adaptSpeedToDuration = true;
        if (studio) mapRevealSettings(rp, cfg, an, v, preset, ch);
        mapRecognitionSettings(rp, cfg, ch);

        QuizConfig qz = cfg.quiz == null ? new QuizConfig() : cfg.quiz;
        ch.quiz.enabled = qz.enabled == null || qz.enabled;
        ch.quiz.category = ch.category;
        if (qz.countdownSeconds != null) ch.quiz.countdownSeconds = Math.max(1, qz.countdownSeconds);
        ch.quiz.milestonePercents = new ArrayList<>(List.of(25, 75));
        CelebrationConfig ce = cfg.celebration == null ? new CelebrationConfig() : cfg.celebration;
        if (Boolean.FALSE.equals(ce.enabled)) {
            rp.warnings.add("celebration.enabled=false is not supported; the celebration always plays");
        }
        ch.quiz.celebration = Boolean.FALSE.equals(ce.confetti) && Boolean.TRUE.equals(ce.stars)
                ? CelebrationEffect.STARS : CelebrationEffect.CONFETTI;
        p.engagement.celebration = ch.quiz.celebration;

        int every = qz.clueEveryCompletedColors == null ? 3 : qz.clueEveryCompletedColors;
        if (every < 1) {
            rp.warnings.add("quiz.clueEveryCompletedColors must be >= 1; using 3");
            every = 3;
        }

        // --- localized content (+ clues by index across languages)
        int clueCount = 0;
        for (String lang : rp.languages) {
            ProjectConfig lc = langConfig(rp, lang);
            if (lc == null) continue;
            clueCount = Math.max(clueCount, lc.clues == null ? 0 : lc.clues.size());
        }
        List<QuizClue> clues = new ArrayList<>();
        for (int i = 0; i < clueCount; i++) {
            QuizClue c = new QuizClue();
            c.id = "clue-" + (i + 1);
            c.afterColorsCompleted = every * (i + 1);
            clues.add(c);
        }
        ch.quiz.clues = clues;
        mapClueMilestones(rp, qz, preset, ch);
        mapAudio(rp, manifest, ch, cfg.audio == null ? new AudioConfig() : cfg.audio);
        applySeasonalThemeAudio(rp, manifest, p, ch, cfg.audio == null ? new AudioConfig() : cfg.audio);

        for (String lang : rp.languages) {
            ProjectConfig lc = langConfig(rp, lang);
            if (lc == null) {
                rp.errors.add("Invalid localization for " + lang);
                continue;
            }
            if (isBlank(lc.answer)) {
                rp.errors.add("localizations." + lang + ".answer is required");
            }
            if (isBlank(lc.question)) {
                rp.warnings.add("localizations." + lang + ".question missing; built-in question is used");
            }
            LocalizedChallengeContent content = new LocalizedChallengeContent();
            // Theme-aware built-ins fill gaps so Christmas batches need not repeat copy on every video.
            content.question = blankToNull(lc.question);
            if (content.question == null) {
                content.question = localization.msg(lang, "quiz.guessAnimal", p.sceneTheme);
            }
            content.answer = blankToNull(lc.answer);
            content.congratulations = blankToNull(lc.congratulations);
            if (content.congratulations == null) {
                content.congratulations = localization.msg(lang, "celebrate.greatJob", p.sceneTheme);
            }
            content.clueTexts = new ArrayList<>();
            if (lc.narration != null) {
                content.narrationQuestion = blankToNull(lc.narration.question);
                content.narrationReveal = blankToNull(lc.narration.reveal);
                content.narrationCongratulations = blankToNull(lc.narration.congratulations);
                content.narrationOutro = blankToNull(lc.narration.outro);
                if (lc.narration.clues != null) {
                    for (String c : lc.narration.clues) {
                        if (!isBlank(c)) content.narrationClues.add(c);
                    }
                }
            }
            ch.localized.put(lang, content);
            for (int i = 0; i < clues.size(); i++) {
                if (lc.clues != null && i < lc.clues.size() && !isBlank(lc.clues.get(i))) {
                    clues.get(i).text.put(lang, lc.clues.get(i));
                }
            }

            LocalizedContent loc = new LocalizedContent();
            loc.title = blankToNull(lc.title);
            loc.engagementMessage = blankToNull(lc.outroMessage);
            if (loc.engagementMessage == null && SeasonalThemes.isChristmas(p.sceneTheme)) {
                loc.engagementMessage = localization.msg(lang, "outro.default", p.sceneTheme);
            }
            loc.tags = new ArrayList<>();
            loc.hashtags = new ArrayList<>();
            p.localized.put(lang, loc);
            if (loc.engagementMessage != null) p.engagement.messages.put(lang, loc.engagementMessage);

            LanguagePublishing pub = new LanguagePublishing();
            pub.title = loc.title;
            pub.category = ch.category;
            pub.audience = p.audience.name();
            pub.tags = new ArrayList<>();
            if (content.answer != null) pub.tags.add(content.answer);
            pub.tags.add(ch.category);
            pub.tags.add("Pixel Reveal");
            pub.hashtags = new ArrayList<>(List.of("#PixelReveal", "#Shorts"));
            pub.language = lang;
            p.publishing.byLanguage.put(lang, pub);
        }

        mapChannelProfiles(rp, cfg, profiles);
    }

    /** Reveal mode, feature timing, silhouette hint, badge and final reveal; preset values fill the gaps. */
    private void mapRevealSettings(ResolvedBatchProject rp, ManifestProject cfg, AnimationConfig an, VideoConfig v,
                                   DifficultyPreset preset, Challenge ch) {
        if (an.revealMode != null) {
            ch.revealMode = tryEnum(RevealMode.class, an.revealMode);
            if (ch.revealMode == null) {
                rp.errors.add("animation.revealMode \"" + an.revealMode
                        + "\" must be color-by-number, hidden-grid or mystery-reveal");
            }
        } else {
            ch.revealMode = preset.revealMode();
        }
        if (an.revealBias != null) {
            ch.revealBias = tryEnum(RevealBias.class, an.revealBias);
            if (ch.revealBias == null) {
                rp.errors.add("animation.revealBias \"" + an.revealBias + "\" must be features-early, balanced or features-late");
            }
        } else {
            ch.revealBias = preset.revealBias();
        }
        if (ch.animation.sequence != PaintSequence.ENGAGEMENT_REVEAL) {
            rp.warnings.add("animation.revealBias only shapes the engagement-reveal painting order; "
                    + ch.animation.sequence.name().toLowerCase(Locale.ROOT).replace('_', '-') + " is used as configured");
        }
        if (an.silhouetteHint != null) {
            if (an.silhouetteHint < 0 || an.silhouetteHint > 1) rp.errors.add("animation.silhouetteHint must be 0..1");
            ch.silhouetteHint = clamp01(an.silhouetteHint);
            if (ch.revealMode != RevealMode.COLOR_BY_NUMBER && an.silhouetteHint > 0) {
                rp.warnings.add("animation.silhouetteHint only applies to color-by-number; ignored for "
                        + an.revealMode);
            }
        } else if (ch.revealMode == RevealMode.COLOR_BY_NUMBER) {
            ch.silhouetteHint = DifficultyPreset.COLOR_BY_NUMBER_HINT;
        }
        ch.showDifficultyBadge = v.showDifficultyBadge == null || v.showDifficultyBadge;

        FinalRevealConfig f = cfg.finalReveal;
        if (f == null) return;
        FinalRevealSettings fr = new FinalRevealSettings();
        if (f.imageSource != null) {
            String src = f.imageSource.trim().toLowerCase(Locale.ROOT);
            if (!src.equals("original") && !src.equals("pixelated")) {
                rp.errors.add("finalReveal.imageSource \"" + f.imageSource + "\" must be original or pixelated");
            }
            fr.imageSource = src;
        }
        if (f.transition != null) {
            FinalRevealTransition t = tryEnum(FinalRevealTransition.class, f.transition);
            if (t == null) {
                rp.errors.add("finalReveal.transition \"" + f.transition + "\" must be instant, crossfade or magical-reveal");
            } else {
                fr.transition = t;
            }
        }
        if (f.transitionDurationSeconds != null) {
            if (f.transitionDurationSeconds < 0.2 || f.transitionDurationSeconds > 4) {
                rp.errors.add("finalReveal.transitionDurationSeconds must be 0.2..4");
            }
            fr.transitionDurationSeconds = f.transitionDurationSeconds;
        }
        if (f.displayDurationSeconds != null) {
            if (f.displayDurationSeconds < 1 || f.displayDurationSeconds > 15) {
                rp.errors.add("finalReveal.displayDurationSeconds must be 1..15");
            }
            fr.displayDurationSeconds = f.displayDurationSeconds;
        }
        CelebrationConfig ce = cfg.celebration == null ? new CelebrationConfig() : cfg.celebration;
        fr.hidePalette = f.hidePalette != null ? f.hidePalette : ce.hidePalette == null || ce.hidePalette;
        fr.hideProgressBar = f.hideProgressBar == null || f.hideProgressBar;
        fr.enlargeArtwork = f.enlargeArtwork != null ? f.enlargeArtwork : ce.enlargeArtwork == null || ce.enlargeArtwork;
        fr.sparkles = f.sparkles == null || f.sparkles;
        fr.celebrationSound = f.celebrationSound == null || f.celebrationSound;
        fr.confetti = ce.confetti == null || ce.confetti;
        if (f.askFinalGuess != null) fr.askFinalGuess = f.askFinalGuess;
        if (f.likePromptEnabled != null) fr.likePromptEnabled = f.likePromptEnabled;
        if (f.letsRevealEnabled != null) fr.letsRevealEnabled = f.letsRevealEnabled;
        if (f.countdownAfterPaint != null) fr.countdownAfterPaint = f.countdownAfterPaint;
        if (f.separateCountdownClips != null) fr.separateCountdownClips = f.separateCountdownClips;
        if (f.naturalPauseMs != null) fr.naturalPauseMs = clampInt(f.naturalPauseMs, 0, 2000);
        if (f.celebrationDurationSeconds != null) {
            fr.celebrationDurationSeconds = Math.max(0.5, Math.min(15.0, f.celebrationDurationSeconds));
        }
        if (f.outroDurationSeconds != null) {
            fr.outroDurationSeconds = Math.max(0.3, Math.min(15.0, f.outroDurationSeconds));
        }
        ch.finalReveal = fr;
    }

    /** Optional semantic recognition regions (inline and/or {@code analysisFile} under {@code res/}). */
    private void mapRecognitionSettings(ResolvedBatchProject rp, ManifestProject cfg, Challenge ch) {
        RecognitionConfig rec = cfg.recognition;
        if (rec == null) return;
        RecognitionSettings settings = new RecognitionSettings();
        settings.subject = rec.subject;
        settings.analysisFile = rec.analysisFile;
        if (rec.regions != null) {
            for (RecognitionRegionConfig r : rec.regions) {
                if (r == null) continue;
                RecognitionRegion region = new RecognitionRegion();
                region.name = r.name;
                region.importance = r.importance == null ? 50 : clampInt(r.importance, 0, 100);
                region.x = r.x;
                region.y = r.y;
                region.w = r.w;
                region.h = r.h;
                if (region.x != null && (region.x < 0 || region.x > 1)
                        || region.y != null && (region.y < 0 || region.y > 1)
                        || region.w != null && (region.w < 0 || region.w > 1)
                        || region.h != null && (region.h < 0 || region.h > 1)) {
                    rp.errors.add("recognition.regions coordinates must be normalized 0..1");
                }
                settings.regions.add(region);
            }
        }
        if (rec.analysisFile != null && !rec.analysisFile.isBlank()) {
            try {
                Path file = paths.resolveImage(paths.trustedRoot(), rec.analysisFile.trim());
                if (!Files.isRegularFile(file)) {
                    rp.errors.add("recognition.analysisFile not found: " + rec.analysisFile);
                } else {
                    JsonNode root = mapper.readTree(file.toFile());
                    if (settings.subject == null || settings.subject.isBlank()) {
                        settings.subject = root.path("subject").asText(null);
                    }
                    JsonNode regions = root.path("regions");
                    if (regions.isArray() && settings.regions.isEmpty()) {
                        for (JsonNode n : regions) {
                            RecognitionRegion region = new RecognitionRegion();
                            region.name = n.path("name").asText(null);
                            region.importance = clampInt(n.path("importance").asInt(50), 0, 100);
                            if (n.has("x")) region.x = n.get("x").asDouble();
                            if (n.has("y")) region.y = n.get("y").asDouble();
                            if (n.has("w")) region.w = n.get("w").asDouble();
                            if (n.has("h")) region.h = n.get("h").asDouble();
                            settings.regions.add(region);
                        }
                    }
                }
            } catch (ApiException e) {
                rp.errors.add("recognition.analysisFile: " + e.getMessage());
            } catch (IOException e) {
                rp.errors.add("recognition.analysisFile unreadable: " + rec.analysisFile);
            }
        }
        ch.recognition = settings;
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * {@code quiz.clueMilestonesPercent} (or the difficulty preset when no color-based clue spacing is configured):
     * values 1..99, strictly increasing, at most one per clue.
     */
    private void mapClueMilestones(ResolvedBatchProject rp, QuizConfig qz, DifficultyPreset preset, Challenge ch) {
        List<Integer> marks = qz.clueMilestonesPercent;
        boolean explicit = marks != null;
        if (!explicit) {
            if (preset == null || qz.clueEveryCompletedColors != null) return;
            marks = preset.clueMilestonesPercent();
        }
        List<Integer> clean = new ArrayList<>();
        Integer prev = null;
        for (Integer m : marks) {
            if (m == null || m < 1 || m > 99) {
                rp.errors.add("quiz.clueMilestonesPercent values must be 1..99 (found " + m + ")");
                return;
            }
            if (prev != null && m <= prev) {
                rp.errors.add("quiz.clueMilestonesPercent must be strictly increasing without duplicates " + marks);
                return;
            }
            clean.add(m);
            prev = m;
        }
        if (explicit && qz.clueEveryCompletedColors != null) {
            rp.warnings.add("quiz.clueMilestonesPercent takes precedence over quiz.clueEveryCompletedColors");
        }
        for (String lang : rp.languages) {
            ProjectConfig lc = langConfig(rp, lang);
            int n = lc == null || lc.clues == null ? 0 : (int) lc.clues.stream().filter(c -> !isBlank(c)).count();
            if (clean.size() > n) {
                rp.errors.add("quiz.clueMilestonesPercent has " + clean.size() + " milestones but localizations."
                        + lang + ".clues has " + n + " clue(s)");
            } else if (clean.size() < n) {
                rp.warnings.add("localizations." + lang + ".clues has " + n + " clues but only " + clean.size()
                        + " milestone(s); extra clues are not shown");
            }
        }
        ch.quiz.clueMilestonesPercent = clean;
        for (int i = 0; i < ch.quiz.clues.size(); i++) {
            QuizClue c = ch.quiz.clues.get(i);
            c.afterColorsCompleted = 0;
            c.atPercent = i < clean.size() ? clean.get(i) : null;
        }
    }

    private ProjectConfig langConfig(ResolvedBatchProject rp, String lang) {
        JsonNode node = rp.languageConfigs.get(lang);
        if (node == null) return null;
        try {
            return mapper.treeToValue(node, ProjectConfig.class);
        } catch (JsonProcessingException e) {
            rp.errors.add("Invalid configuration for language " + lang + ": " + e.getOriginalMessage());
            return null;
        }
    }

    private void mapAudio(ResolvedBatchProject rp, ResolvedManifest manifest, Challenge ch, AudioConfig audio) {
        SoundtrackConfig st = audio.soundtrack;
        ch.audio.backgroundMusicFile = null;
        if (st != null && Boolean.TRUE.equals(st.enabled)) {
            // Built-in procedural music unless the manifest points at a local soundtrack file.
            ch.audio.backgroundMusicAssetId = PROCEDURAL_BGM;
            if (st.filePath != null && !st.filePath.isBlank()) {
                ch.audio.backgroundMusicFile = resolveSoundtrack(rp, manifest, st.filePath);
            }
            if (st.volume != null) {
                if (st.volume < 0 || st.volume > 1) {
                    rp.warnings.add("audio.soundtrack.volume " + st.volume + " clamped to 0..1");
                }
                ch.audio.backgroundMusicVolume = clamp01(st.volume);
            }
            if (st.loop != null) ch.audio.backgroundMusicLoop = st.loop;
            if (st.fadeInSeconds != null) ch.audio.backgroundMusicFadeInSeconds = Math.max(0, st.fadeInSeconds);
            if (st.fadeOutSeconds != null) ch.audio.backgroundMusicFadeOutSeconds = Math.max(0, st.fadeOutSeconds);
        } else {
            ch.audio.backgroundMusicAssetId = null;
        }
        var localSfx = new com.pixelreveal.audio.LocalSfxLibrary(paths.trustedRoot(),
                props.ffmpeg() == null ? "ffmpeg" : props.ffmpeg().path());
        SoundConfig painting = audio.painting;
        ch.audio.soundType = SoundType.BUBBLE_POP;
        ch.audio.paintingSfxPack = null;
        String paintingChoice = audio.sfx != null && audio.sfx.painting != null && !audio.sfx.painting.isBlank()
                ? audio.sfx.painting : (painting == null ? null : painting.sound);
        if (paintingChoice != null && !paintingChoice.isBlank()) {
            String pack = com.pixelreveal.audio.LocalSfxLibrary.normalizePack(paintingChoice);
            if (pack != null && localSfx.hasPack(pack)) {
                ch.audio.paintingSfxPack = pack;
                ch.audio.soundType = SoundType.BUBBLE_POP;
            } else if (!paintingChoice.equalsIgnoreCase("bubble-pop")) {
                SoundType mapped = tryEnum(SoundType.class, paintingChoice);
                if (mapped == null) {
                    rp.warnings.add("audio.painting.sound / audio.sfx.painting \"" + paintingChoice
                            + "\" is not a recorded pack under audio/sfx/painting/ or a built-in type; using BUBBLE_POP");
                } else {
                    ch.audio.soundType = mapped;
                }
            }
        }
        if (painting != null) {
            if (painting.volume != null) ch.audio.volume = clamp01(painting.volume);
            if (painting.pitchVariation != null) {
                // Linear pitch rise across the paint (first → last cell). Random jitter is separate.
                ch.audio.pitchVariation = painting.pitchVariation ? 0.14 : 0.0;
                ch.audio.paintingPitchRandomVariation = painting.pitchVariation ? 0.06 : 0.0;
            }
            if (painting.pitchVariationPercent != null) {
                ch.audio.paintingPitchRandomVariation = normalizeVariationFraction(painting.pitchVariationPercent, 0.25);
            }
            if (painting.volumeVariationPercent != null) {
                ch.audio.paintingVolumeRandomVariation = normalizeVariationFraction(painting.volumeVariationPercent, 0.35);
            }
            if (painting.throttleOverlappingEvents != null) {
                ch.audio.throttleMs = painting.throttleOverlappingEvents ? 85 : 0;
            }
            if (painting.throttleMs != null) {
                ch.audio.throttleMs = Math.max(0, painting.throttleMs);
            }
            if (painting.avoidConsecutiveRepeats != null) {
                ch.audio.avoidConsecutivePaintingSounds = painting.avoidConsecutiveRepeats;
            }
            if (painting.variations != null && !painting.variations.isEmpty()) {
                List<String> validPacks = new ArrayList<>();
                for (String rawPack : painting.variations) {
                    if ("all".equalsIgnoreCase(rawPack) && localSfx.hasPack("all")) {
                        validPacks.add("all");
                        continue;
                    }
                    String norm = com.pixelreveal.audio.LocalSfxLibrary.normalizePack(rawPack);
                    if (norm != null && localSfx.hasPack(norm)) {
                        validPacks.add(norm);
                    } else if (rawPack != null && !rawPack.isBlank()) {
                        rp.warnings.add("audio.painting.variations \"" + rawPack + "\" has no files under audio/sfx/painting/");
                    }
                }
                if (!validPacks.isEmpty()) {
                    ch.audio.paintingSfxPacks = validPacks;
                    if (ch.audio.paintingSfxPack == null) ch.audio.paintingSfxPack = validPacks.getFirst();
                }
            }
        }
        if (audio.quiz != null && audio.quiz.volume != null) ch.audio.quizSoundVolume = clamp01(audio.quiz.volume);
        if (audio.celebration != null && audio.celebration.volume != null) {
            ch.audio.celebrationVolume = clamp01(audio.celebration.volume);
        }
        if (audio.countdown != null && audio.countdown.volume != null) ch.audio.countdownVolume = clamp01(audio.countdown.volume);
        if (audio.finalReveal != null && audio.finalReveal.volume != null) ch.audio.finalRevealVolume = clamp01(audio.finalReveal.volume);
        if (audio.confetti != null && audio.confetti.volume != null) ch.audio.confettiVolume = clamp01(audio.confetti.volume);
        if (audio.transition != null && audio.transition.volume != null) ch.audio.transitionVolume = clamp01(audio.transition.volume);
        if (audio.colorSelection != null) {
            if (audio.colorSelection.volume != null) ch.audio.colorSelectionVolume = clamp01(audio.colorSelection.volume);
            if (audio.colorSelection.enabled != null) ch.audio.colorSelectionSound = audio.colorSelection.enabled;
        }
        if (audio.colorCompletion != null && audio.colorCompletion.volume != null) {
            ch.audio.colorCompletionVolume = clamp01(audio.colorCompletion.volume);
        }
        // Apply audio.mixing block (Requirement 10: explicit mixing & ducking parameters).
        if (audio.mixing != null) {
            AudioMixingConfig mix = audio.mixing;
            if (mix.narrationVolume != null) ch.audio.narrationVolume = clamp01(mix.narrationVolume);
            if (mix.musicVolume != null) ch.audio.backgroundMusicVolume = clamp01(mix.musicVolume);
            if (mix.musicDuringNarration != null && ch.audio.backgroundMusicVolume > 0) {
                ch.audio.narrationDuckLevel = clamp01(mix.musicDuringNarration / ch.audio.backgroundMusicVolume);
            }
            if (mix.paintingVolume != null) ch.audio.volume = clamp01(mix.paintingVolume);
            if (mix.paintingDuringNarration != null && ch.audio.volume > 0) {
                ch.audio.narrationEffectsDuckLevel = clamp01(mix.paintingDuringNarration / ch.audio.volume);
            }
            if (mix.quizVolume != null) ch.audio.quizSoundVolume = clamp01(mix.quizVolume);
            if (mix.celebrationVolume != null) ch.audio.celebrationVolume = clamp01(mix.celebrationVolume);
            if (mix.duckAttackMs != null) ch.audio.duckAttackMs = clampInt(mix.duckAttackMs, 10, 2000);
            if (mix.duckReleaseMs != null) ch.audio.duckReleaseMs = clampInt(mix.duckReleaseMs, 20, 3000);
        }
        // Apply audio.generation block (Requirement 12: never stores API keys).
        if (audio.generation != null) {
            AudioGenerationConfig gen = audio.generation;
            if (gen.provider != null && !gen.provider.isBlank()) ch.audio.audioGenerationProvider = gen.provider.trim().toLowerCase(Locale.ROOT);
            if (gen.enabled != null) ch.audio.audioGenerationEnabled = gen.enabled;
            if (gen.mode != null && !gen.mode.isBlank()) ch.audio.audioGenerationMode = gen.mode.trim().toLowerCase(Locale.ROOT);
            if (gen.narrationModel != null && !gen.narrationModel.isBlank()) ch.audio.elevenLabsNarrationModel = gen.narrationModel.trim();
            if (gen.sfxModel != null && !gen.sfxModel.isBlank()) ch.audio.elevenLabsSfxModel = gen.sfxModel.trim();
            if (gen.voices != null) ch.audio.elevenLabsVoices.putAll(gen.voices);
        }
        boolean studio = ch.revealMode != null || ch.finalReveal != null;
        ch.audio.colorCompletionSound = audio.colorCompletion != null && audio.colorCompletion.enabled != null
                ? audio.colorCompletion.enabled : studio;
        mapEventSfx(rp, manifest, ch, audio, localSfx);
        // Catalog entries for painting packs must exist when listed in audio.sfx.
        if (audio.sfx != null) {
            for (var entry : List.of(
                    Map.entry("bubblePop", audio.sfx.bubblePop),
                    Map.entry("jellyPop", audio.sfx.jellyPop),
                    Map.entry("magicalPop", audio.sfx.magicalPop),
                    Map.entry("paintDrop", audio.sfx.paintDrop),
                    Map.entry("waterDrop", audio.sfx.waterDrop))) {
                if (entry.getValue() == null || entry.getValue().isBlank()) continue;
                String pack = com.pixelreveal.audio.LocalSfxLibrary.normalizePack(entry.getValue());
                if (pack == null || !localSfx.hasPack(pack)) {
                    rp.warnings.add("audio.sfx." + entry.getKey() + " \"" + entry.getValue()
                            + "\" has no files under audio/sfx/painting/");
                }
            }
        }
        ch.audio.narrationEnabled = audio.narration != null && Boolean.TRUE.equals(audio.narration.enabled);
        ch.audio.muted = false;
        if (ch.audio.narrationEnabled) mapNarration(rp, manifest, ch, audio.narration);
    }

    /** Resolve one-shot SFX file paths from {@code audio.sfx.*} and/or per-role {@code filePath}. */
    private void mapEventSfx(ResolvedBatchProject rp, ResolvedManifest manifest, Challenge ch, AudioConfig audio,
                             com.pixelreveal.audio.LocalSfxLibrary localSfx) {
        SfxConfig sfx = audio.sfx == null ? new SfxConfig() : audio.sfx;
        ch.audio.sfxQuizClueFile = resolveSfxFile(rp, manifest, firstNonBlank(sfx.quizClue, pathOf(audio.quiz)),
                "audio.sfx.quizClue");
        ch.audio.sfxColorCompletionFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.colorCompletion, pathOf(audio.colorCompletion)), "audio.sfx.colorCompletion");
        ch.audio.sfxColorSelectionFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.colorSelection, pathOf(audio.colorSelection)), "audio.sfx.colorSelection");
        ch.audio.sfxCountdownFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.countdown, pathOf(audio.countdown)), "audio.sfx.countdown");
        ch.audio.sfxCelebrationFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.celebration, pathOf(audio.celebration)), "audio.sfx.celebration");
        ch.audio.sfxFinalRevealFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.finalReveal, pathOf(audio.finalReveal)), "audio.sfx.finalReveal");
        ch.audio.sfxConfettiFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.confetti, pathOf(audio.confetti)), "audio.sfx.confetti");
        ch.audio.sfxTransitionFile = resolveSfxFile(rp, manifest,
                firstNonBlank(sfx.transition, pathOf(audio.transition)), "audio.sfx.transition");
        // Keep a resolved file path for opt-in use, but never force the old color-done chime back on
        // when the manifest explicitly sets audio.colorCompletion.enabled=false.
        if (ch.audio.sfxColorCompletionFile != null
                && (audio.colorCompletion == null || audio.colorCompletion.enabled == null)) {
            ch.audio.colorCompletionSound = true;
        }
    }

    private static String pathOf(SoundConfig cfg) {
        if (cfg == null) return null;
        if (cfg.filePath != null && !cfg.filePath.isBlank()) return cfg.filePath;
        if (cfg.sound != null && (cfg.sound.contains("/") || cfg.sound.contains("\\") || cfg.sound.contains("."))) {
            return cfg.sound;
        }
        return null;
    }

    /**
     * Applies seasonal soundtrack / SFX defaults after the generic audio map.
     * Christmas prefers local theme assets when present; otherwise warns and uses the procedural bed + SFX.
     * Non-Christmas projects are left unchanged.
     */
    private void applySeasonalThemeAudio(ResolvedBatchProject rp, ResolvedManifest manifest, Project project,
                                         Challenge ch, AudioConfig audio) {
        SeasonalTheme theme = SeasonalThemes.resolve(project.sceneTheme);
        // Only Christmas replaces soundtrack/SFX. Winter keeps the configured kids bed and painting cues.
        if (theme.id() != com.pixelreveal.theme.SeasonalThemeId.CHRISTMAS) return;

        ch.audio.seasonalSfxProfile = theme.id().wireName();
        ThemeAudioHints hints = theme.audioHints();
        var localSfx = new com.pixelreveal.audio.LocalSfxLibrary(paths.trustedRoot(),
                props.ffmpeg() == null ? "ffmpeg" : props.ffmpeg().path());

        // Soundtrack: prefer optional local seasonal WAV. Inherited non-seasonal beds (e.g. kids theme
        // from defaults) are replaced so a batch-level theme: christmas applies without per-video edits.
        boolean soundtrackOn = audio.soundtrack != null && Boolean.TRUE.equals(audio.soundtrack.enabled);
        if (soundtrackOn) {
            String configured = audio.soundtrack.filePath;
            boolean seasonalExplicit = configured != null && !configured.isBlank()
                    && configured.toLowerCase(Locale.ROOT).contains(theme.id().wireName());
            String themed = softResolveAudioFile(rp, manifest, hints.soundtrackFile(),
                    "theme." + theme.id().wireName() + ".soundtrack");
            if (seasonalExplicit) {
                // Keep the explicitly configured seasonal file (already resolved in mapAudio).
            } else if (themed != null) {
                ch.audio.backgroundMusicFile = themed;
                ch.audio.backgroundMusicAssetId = theme.proceduralSoundtrackAssetId();
            } else {
                ch.audio.backgroundMusicFile = null;
                ch.audio.backgroundMusicAssetId = theme.proceduralSoundtrackAssetId();
                rp.warnings.add("theme " + theme.id().wireName()
                        + ": optional soundtrack asset missing ("
                        + (hints.soundtrackFile() == null ? "n/a" : hints.soundtrackFile())
                        + "); using built-in procedural " + theme.id().wireName() + " music");
            }
        }

        String preferredPack = theme.preferredPaintingSfxPack();
        if (preferredPack != null && ch.audio.paintingSfxPack == null && localSfx.hasPack(preferredPack)) {
            ch.audio.paintingSfxPack = preferredPack;
        }

        // Prefer theme SFX files when present; otherwise clear generic one-shots (no procedural seasonal fallback).
        ch.audio.sfxQuizClueFile = preferThemeSfx(rp, manifest, hints.quizClueSfx(), ch.audio.sfxQuizClueFile,
                "quiz-clue", theme.id().wireName());
        ch.audio.sfxColorCompletionFile = preferThemeSfx(rp, manifest, hints.colorCompletionSfx(),
                ch.audio.sfxColorCompletionFile, "color-completion", theme.id().wireName());
        ch.audio.sfxCountdownFile = preferThemeSfx(rp, manifest, hints.countdownSfx(), ch.audio.sfxCountdownFile,
                "countdown", theme.id().wireName());
        ch.audio.sfxCelebrationFile = preferThemeSfx(rp, manifest, hints.celebrationSfx(), ch.audio.sfxCelebrationFile,
                "celebration", theme.id().wireName());
        ch.audio.sfxFinalRevealFile = preferThemeSfx(rp, manifest, hints.finalRevealSfx(), ch.audio.sfxFinalRevealFile,
                "final-reveal", theme.id().wireName());
        ch.audio.sfxConfettiFile = preferThemeSfx(rp, manifest, hints.confettiSfx(), ch.audio.sfxConfettiFile,
                "confetti", theme.id().wireName());
    }

    private String preferThemeSfx(ResolvedBatchProject rp, ResolvedManifest manifest, String themeRel,
                                  String existing, String role, String themeName) {
        String themed = softResolveAudioFile(rp, manifest, themeRel, "theme." + themeName + ".sfx." + role);
        if (themed != null) return themed;
        if (themeRel != null && !themeRel.isBlank()) {
            rp.warnings.add("theme " + themeName + ": optional SFX asset missing (" + themeRel
                    + "); " + role + " cue will be silent (ElevenLabs asset required)");
        }
        // Drop generic non-theme files so missing seasonal assets stay silent instead of wrong cues.
        return null;
    }

    /** Resolve an optional audio asset; missing files are warnings only (never hard errors). */
    private String softResolveAudioFile(ResolvedBatchProject rp, ResolvedManifest manifest, String filePath, String field) {
        if (filePath == null || filePath.isBlank()) return null;
        try {
            Path file = paths.resolveImage(manifest.baseDirectory, filePath);
            if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
                return null;
            }
            return file.toAbsolutePath().normalize().toString();
        } catch (ApiException e) {
            rp.warnings.add(field + ": " + e.getMessage());
            return null;
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a;
        if (b != null && !b.isBlank()) return b;
        return null;
    }

    private String resolveSfxFile(ResolvedBatchProject rp, ResolvedManifest manifest, String filePath, String field) {
        if (filePath == null || filePath.isBlank()) return null;
        // Pack names are not one-shot files.
        if (com.pixelreveal.audio.LocalSfxLibrary.normalizePack(filePath) != null
                && !filePath.contains("/") && !filePath.contains("\\") && !filePath.contains(".")) {
            return null;
        }
        try {
            Path file = paths.resolveImage(manifest.baseDirectory, filePath);
            if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
                rp.errors.add(field + " not found or unreadable: " + filePath);
                return null;
            }
            return file.toAbsolutePath().normalize().toString();
        } catch (ApiException e) {
            rp.errors.add(field + ": " + e.getMessage());
            return null;
        }
    }

    /** Cues the current timeline narrates; the remaining library phrases stay available for future events. */
    static final List<String> TIMELINE_NARRATION_CUES = List.of(
            NarrationCatalog.QUESTION, NarrationCatalog.KEEP_GUESSING, NarrationCatalog.ALMOST_THERE,
            NarrationCatalog.COUNTDOWN, NarrationCatalog.CONGRATULATIONS, NarrationCatalog.OUTRO,
            NarrationCatalog.ANSWER);

    private void mapNarration(ResolvedBatchProject rp, ResolvedManifest manifest, Challenge ch, NarrationConfig cfg) {
        String source = cfg.source == null || cfg.source.isBlank() ? "tts" : cfg.source.trim().toLowerCase(Locale.ROOT);
        if (cfg.volume != null) ch.audio.narrationVolume = clamp01(cfg.volume);
        if (cfg.modelId != null && !cfg.modelId.isBlank()) ch.audio.elevenLabsNarrationModel = cfg.modelId.trim();
        if (cfg.voices != null) ch.audio.elevenLabsVoices.putAll(cfg.voices);
        boolean localOrElevenLabs = source.equals(NarrationLibrary.SOURCE_LOCAL)
                || source.equals(NarrationLibrary.SOURCE_ELEVENLABS);
        if (!localOrElevenLabs) {
            if (!source.equals("tts")) rp.warnings.add("audio.narration.source \"" + cfg.source + "\" unknown; using tts");
            ch.audio.narrationSource = "tts";
            return;
        }
        ch.audio.narrationSource = source;
        if (cfg.duckMusicTo != null) ch.audio.narrationDuckLevel = clamp01(cfg.duckMusicTo);
        if (cfg.duckEffectsTo != null) ch.audio.narrationEffectsDuckLevel = clamp01(cfg.duckEffectsTo);
        boolean explicitKey = cfg.projectKey != null && !cfg.projectKey.isBlank();
        String key = explicitKey ? cfg.projectKey.trim() : rp.id;
        if (!NarrationCatalog.isValidProjectKey(key)) {
            rp.errors.add("audio.narration.projectKey \"" + key + "\" must be lowercase letters, digits or '-'");
            return;
        }
        Path root;
        try {
            root = paths.resolveImage(manifest.baseDirectory,
                    cfg.libraryPath == null || cfg.libraryPath.isBlank() ? "audio/narration" : cfg.libraryPath);
        } catch (ApiException e) {
            rp.errors.add("audio.narration.libraryPath: " + e.getMessage());
            return;
        }
        if (!Files.isDirectory(root)) {
            if (source.equals(NarrationLibrary.SOURCE_ELEVENLABS) || ch.audio.audioGenerationEnabled) {
                rp.warnings.add("Narration library folder will be created when audio is generated: " + root);
            } else {
                rp.errors.add("Narration library not found: " + root);
                return;
            }
        }
        ch.audio.narrationLibraryDir = root.toString();
        if (!explicitKey) key = fallbackProjectKey(rp, root, key);
        ch.audio.narrationProjectKey = key;
        mapNarrationMaster(rp, manifest, ch, cfg, root);

        boolean studio = ch.revealMode != null || ch.finalReveal != null;
        List<String> cues = new ArrayList<>(studio ? STUDIO_NARRATION_CUES : TIMELINE_NARRATION_CUES);
        if (studio) {
            cues.add(NarrationCatalog.LIKE_IF_RIGHT);
            cues.add(NarrationCatalog.SUBSCRIBE);
            if (ch.showDifficultyBadge && ch.difficulty != null) {
                String diffCue = NarrationCatalog.difficultyCue(ch.difficulty.name());
                if (diffCue != null) cues.add(diffCue);
            }
        }
        int clueCount = studio && !ch.quiz.clueMilestonesPercent.isEmpty()
                ? Math.min(ch.quiz.clues.size(), ch.quiz.clueMilestonesPercent.size()) : ch.quiz.clues.size();
        for (int i = 1; i <= clueCount; i++) cues.add(NarrationCatalog.clueCue(i));
        NarrationLibrary library = new NarrationLibrary(root);
        for (String lang : rp.languages) {
            List<String> missing = library.missingClips(root, lang, key, cues);
            if (!missing.isEmpty()) {
                rp.warnings.add("Narration clips missing (those events stay silent): " + String.join(", ", missing));
            }
            verifyPhrases(rp, library, root, lang, key, clueCount);
        }
    }

    /** Studio timelines (milestone clues + finale) narrate these cues besides the clues. */
    static final List<String> STUDIO_NARRATION_CUES = List.of(
            NarrationCatalog.QUESTION, NarrationCatalog.COUNTDOWN, NarrationCatalog.ANSWER,
            NarrationCatalog.CONGRATULATIONS, NarrationCatalog.OUTRO);

    /** {@code elephant-easy} → {@code elephant} when only the shared animal folder exists. */
    private static String fallbackProjectKey(ResolvedBatchProject rp, Path root, String id) {
        int dash = id.indexOf('-');
        if (dash <= 0) return id;
        String prefix = id.substring(0, dash);
        for (String lang : rp.languages) {
            if (Files.isDirectory(root.resolve(lang).resolve(id))) return id;
        }
        for (String lang : rp.languages) {
            if (NarrationCatalog.isValidProjectKey(prefix) && Files.isDirectory(root.resolve(lang).resolve(prefix))) {
                rp.warnings.add("audio.narration.projectKey missing; using clips from \"" + prefix + "\" (set projectKey to silence this)");
                return prefix;
            }
        }
        return id;
    }

    /**
     * {@code audio.narration.filePath}: the recorded master per language ({@code {locale}} token for several languages).
     * Missing masters block import; clips cut from an older master are re-extracted on import.
     */
    private void mapNarrationMaster(ResolvedBatchProject rp, ResolvedManifest manifest, Challenge ch,
                                    NarrationConfig cfg, Path libraryRoot) {
        if (cfg.filePath == null || cfg.filePath.isBlank()) return;
        String template = cfg.filePath.trim();
        if (rp.languages.size() > 1 && !template.contains("{locale}")) {
            rp.errors.add("audio.narration.filePath must contain {locale} when a project has several languages");
            return;
        }
        for (String lang : rp.languages) {
            Path master;
            try {
                master = paths.resolveImage(manifest.baseDirectory, template.replace("{locale}", lang));
            } catch (ApiException e) {
                rp.errors.add("audio.narration.filePath: " + e.getMessage());
                return;
            }
            if (!Files.isRegularFile(master)) {
                String hint = "";
                String name = master.getFileName().toString();
                int dot = name.lastIndexOf('.');
                if (dot > 0) {
                    for (String ext : List.of(".mp3", ".wav", ".m4a")) {
                        Path sibling = master.resolveSibling(name.substring(0, dot) + ext);
                        if (!sibling.equals(master) && Files.isRegularFile(sibling)) {
                            hint = " (found " + sibling.getFileName() + " — did you mean that file?)";
                            break;
                        }
                    }
                }
                rp.errors.add("Narration master not found: " + template.replace("{locale}", lang) + hint);
                continue;
            }
            NarrationAssetService.Status st = narrationAssets.check(master, libraryRoot, lang);
            st.problems().forEach(p -> rp.errors.add(p));
            if (st.ok() && !st.clipsCurrent()) {
                rp.warnings.add("Narration clips for " + lang + " were not cut from " + master.getFileName()
                        + (st.missingMasterClips().isEmpty() ? "" : " (missing " + String.join(", ", st.missingMasterClips()) + ")")
                        + "; they are re-extracted on import");
            }
        }
        try {
            ch.audio.narrationMasterFile = paths.resolveImage(manifest.baseDirectory, template).toString();
        } catch (ApiException e) {
            rp.errors.add("audio.narration.filePath: " + e.getMessage());
        }
    }

    /** Each narrated sentence must be the exact phrase recorded in the clip; mismatches stay silent at render time. */
    private void verifyPhrases(ResolvedBatchProject rp, NarrationLibrary library, Path root, String lang, String key,
                               int clueCount) {
        ProjectConfig lc = langConfig(rp, lang);
        if (lc == null) return;
        Map<String, String> shown = new LinkedHashMap<>();
        shown.put(NarrationCatalog.clipPath(NarrationCatalog.QUESTION, key), lc.question);
        // Match each on-screen clue to the recording that speaks those words (order-independent).
        if (lc.clues != null) {
            var map = library.phraseMap(root, lang);
            for (String text : lc.clues) {
                if (isBlank(text)) continue;
                String matched = null;
                if (map.isPresent()) {
                    for (int i = 1; i <= Math.max(clueCount + 2, 4); i++) {
                        String path = NarrationCatalog.clipPath(NarrationCatalog.clueCue(i), key);
                        if (path == null) continue;
                        var spoken = map.get().textOf(path);
                        if (spoken.isPresent() && com.pixelreveal.narration.NarrationPhraseMap.sameWords(text, spoken.get())) {
                            matched = path;
                            break;
                        }
                    }
                }
                if (matched == null) {
                    // Fall back to index when phrase map is unavailable.
                    int idx = lc.clues.indexOf(text) + 1;
                    matched = NarrationCatalog.clipPath(NarrationCatalog.clueCue(idx), key);
                }
                if (matched != null) shown.put(matched, text);
            }
        }
        shown.put(NarrationCatalog.clipPath(NarrationCatalog.ANSWER, key), lc.answer);
        shown.put(NarrationCatalog.clipPath(NarrationCatalog.CONGRATULATIONS, key), lc.congratulations);
        // Closing CTA copy is spoken by subscribe.wav when it matches the subscribe phrase; otherwise outro.wav.
        String closing = lc.outroMessage;
        String closingCue = isSubscribeOutro(closing) ? NarrationCatalog.SUBSCRIBE : NarrationCatalog.OUTRO;
        shown.put(NarrationCatalog.clipPath(closingCue, key), closing);
        for (var e : shown.entrySet()) {
            if (e.getKey() == null || isBlank(e.getValue())) continue;
            if (library.resolveClip(root, lang, e.getKey()).isEmpty()) continue;
            library.mismatch(root, lang, e.getKey(), e.getValue())
                    .ifPresent(reason -> rp.warnings.add("Narration not played: " + reason));
        }
    }

    /** Resolve a soundtrack path like images (relative to baseDirectory, trusted root only); errors block import. */
    private String resolveSoundtrack(ResolvedBatchProject rp, ResolvedManifest manifest, String filePath) {
        Path file;
        try {
            file = paths.resolveImage(manifest.baseDirectory, filePath);
        } catch (ApiException e) {
            rp.errors.add("audio.soundtrack.filePath: " + e.getMessage());
            return null;
        }
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            rp.errors.add("Soundtrack not found or unreadable: " + filePath);
            return null;
        }
        String lower = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".wav")) {
            try {
                WavPcm.requirePcm16(file);
            } catch (IOException e) {
                rp.errors.add("Soundtrack " + filePath + " is not usable: " + e.getMessage());
                return null;
            }
        } else if (!(lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".ogg"))) {
            rp.errors.add("Soundtrack " + filePath + " has unsupported format (expected .wav or .mp3)");
            return null;
        }
        return file.toString();
    }

    private void mapChannelProfiles(ResolvedBatchProject rp, ManifestProject cfg, List<ChannelProfile> profiles) {
        Map<String, String> requested = cfg.channelProfiles == null ? Map.of() : cfg.channelProfiles;
        for (String lang : rp.languages) {
            String want = requested.get(lang);
            ChannelProfile match = null;
            if (want != null && !want.isBlank()) {
                for (ChannelProfile cp : profiles) {
                    if (want.equals(cp.id)) { match = cp; break; }
                }
                if (match == null) {
                    for (ChannelProfile cp : profiles) {
                        if (cp.name != null && cp.name.equalsIgnoreCase(want.trim())) { match = cp; break; }
                    }
                }
                if (match == null) {
                    rp.warnings.add("Channel profile \"" + want + "\" for " + lang
                            + " not found; using the default profile for the language");
                }
            }
            if (match == null) {
                for (ChannelProfile cp : profiles) {
                    if (lang.equals(cp.defaultLanguage)) { match = cp; break; }
                }
            }
            if (match != null) {
                rp.project.languageChannelProfileIds.put(lang, match.id);
            }
        }
    }

    // ---------------------------------------------------------------- small helpers

    private AspectRatio parseAspect(String value, int w, int h, ResolvedBatchProject rp) {
        AspectRatio fromSize = w == h ? AspectRatio.SQUARE_1_1 : (h > w ? AspectRatio.VERTICAL_9_16 : AspectRatio.HORIZONTAL_16_9);
        if (value == null || value.isBlank()) return fromSize;
        AspectRatio parsed = switch (value.trim()) {
            case "9:16" -> AspectRatio.VERTICAL_9_16;
            case "16:9" -> AspectRatio.HORIZONTAL_16_9;
            case "1:1" -> AspectRatio.SQUARE_1_1;
            default -> null;
        };
        if (parsed == null) {
            rp.warnings.add("video.aspectRatio \"" + value + "\" is not supported; derived from width/height");
            return fromSize;
        }
        if (parsed != fromSize) {
            rp.warnings.add("video.aspectRatio " + value + " does not match " + w + "x" + h);
        }
        return parsed;
    }

    private Audience parseAudience(String value, ResolvedBatchProject rp) {
        if (value == null || value.isBlank()) return Audience.GENERAL;
        String n = value.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (n.equals("made-for-kids") || n.equals("kids")) return Audience.MADE_FOR_KIDS;
        if (n.equals("general") || n.equals("not-made-for-kids")) return Audience.GENERAL;
        rp.warnings.add("audience \"" + value + "\" not recognised; using general");
        return Audience.GENERAL;
    }

    private Difficulty parseDifficulty(String value, ResolvedBatchProject rp) {
        if (value == null || value.isBlank()) return Difficulty.EASY;
        Difficulty d = tryEnum(Difficulty.class, value);
        if (d == null) {
            rp.warnings.add("difficulty \"" + value + "\" cannot be mapped (easy|medium|hard); using MEDIUM");
            return Difficulty.MEDIUM;
        }
        return d;
    }

    private <E extends Enum<E>> E parseEnum(Class<E> type, String value, E fallback, String field, ResolvedBatchProject rp) {
        if (value == null || value.isBlank()) return fallback;
        E e = tryEnum(type, value);
        if (e == null) {
            rp.warnings.add(field + " \"" + value + "\" cannot be mapped; using " + fallback.name());
            return fallback;
        }
        return e;
    }

    static <E extends Enum<E>> E tryEnum(Class<E> type, String value) {
        if (value == null) return null;
        String key = value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return Enum.valueOf(type, key);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String humanize(String slug, String fallback) {
        if (slug == null || slug.isBlank()) return fallback;
        if (slug.contains(" ")) return slug;
        StringBuilder sb = new StringBuilder();
        String[] parts = slug.split("[-_]+");
        for (int i = 0; i < parts.length; i++) {
            String w = parts[i];
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            boolean small = i > 0 && (w.equals("the") || w.equals("a") || w.equals("of") || w.equals("and"));
            sb.append(small ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return sb.length() == 0 ? fallback : sb.toString();
    }

    private static boolean isHex(String s) {
        return s.matches("^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$");
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    /**
     * Accepts either a fraction ({@code 0.06}) or a percent ({@code 6}) and clamps to {@code [0, maxFraction]}.
     */
    private static double normalizeVariationFraction(double raw, double maxFraction) {
        double fraction = raw > 1.0 ? raw / 100.0 : raw;
        return Math.max(0.0, Math.min(maxFraction, fraction));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** True when outro/CTA copy matches the subscribe phrase (spoken by subscribe.wav, not outro.wav). */
    private static boolean isSubscribeOutro(String text) {
        if (text == null || text.isBlank()) return false;
        String n = text.toLowerCase(Locale.ROOT)
                .replace('’', '\'')
                .replaceAll("[\\p{Punct}]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return n.contains("subscribe") || n.contains("inscreva") || n.contains("inscrever");
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }
}
