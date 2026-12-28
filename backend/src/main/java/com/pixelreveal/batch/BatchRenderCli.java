package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.audio.LocalSfxLibrary;
import com.pixelreveal.audio.ProceduralSoundGenerator;
import com.pixelreveal.batch.BatchImportService.BatchImportResult;
import com.pixelreveal.batch.BatchImportService.ImportRequest;
import com.pixelreveal.batch.BatchImportService.ImportedProject;
import com.pixelreveal.batch.BatchImportService.ManifestSource;
import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;
import com.pixelreveal.channel.ChannelProfileService;
import com.pixelreveal.common.ApiException;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.config.DotenvLoader;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.image.MedianCutQuantizer;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationAssetService;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.preset.PresetService;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.publishing.PublishingService;
import com.pixelreveal.rendering.FfmpegService;
import com.pixelreveal.rendering.FrameRenderer;
import com.pixelreveal.rendering.OriginalArtworkService;
import com.pixelreveal.rendering.RenderingService;
import com.pixelreveal.storage.StorageService;
import com.pixelreveal.thumbnail.ThumbnailService;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Command-line batch renderer (no UI, no HTTP server).
 *
 * <pre>
 *   render_videos.cmd -jsonfile elephant-english-levels_20261211.json
 * </pre>
 *
 * The manifest must live under the trusted resource root (default {@code ../res} from {@code backend/}).
 */
public final class BatchRenderCli {
    private BatchRenderCli() {}

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (ApiException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(2);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    static int run(String[] args) throws Exception {
        // Load repo-root .env so ELEVENLABS_API_KEY is available without exporting it in the shell.
        // Existing process env vars always win; secret values are never logged.
        DotenvLoader.loadDefaultLocations();

        Args a = Args.parse(args);
        if (a.help || a.jsonFile == null) {
            printUsage();
            return a.help ? 0 : 2;
        }

        Path resRoot = Path.of(a.resourcesRoot).toAbsolutePath().normalize();
        if (!Files.isDirectory(resRoot)) {
            System.err.println("Resource root not found: " + resRoot);
            return 2;
        }
        Path manifest = resolveManifestArg(a.jsonFile, resRoot);
        if (!Files.isRegularFile(manifest)) {
            System.err.println("Manifest not found: " + manifest);
            return 2;
        }
        if (!manifest.startsWith(resRoot)) {
            System.err.println("Manifest must be inside " + resRoot);
            return 2;
        }

        Path dataRoot = Path.of(a.dataRoot).toAbsolutePath().normalize();
        Files.createDirectories(dataRoot);

        String ffmpeg = firstNonBlank(System.getenv("FFMPEG_PATH"), a.ffmpeg, "ffmpeg");
        String ffprobe = firstNonBlank(System.getenv("FFPROBE_PATH"), a.ffprobe, "ffprobe");

        AppProperties props = new AppProperties(
                new AppProperties.Storage(dataRoot.toString()),
                new AppProperties.Ffmpeg(ffmpeg, ffprobe),
                new AppProperties.Rendering(1, a.timeoutMinutes, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString()));

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        StorageService storage = new StorageService(props, mapper);
        storage.init();
        LocalizationService localization = new LocalizationService();
        ChannelProfileService profiles = new ChannelProfileService(storage, localization);
        profiles.seed();
        ImageProcessingService images = new ImageProcessingService(props, new MedianCutQuantizer());
        ProjectService projects = new ProjectService(storage, localization, new PresetService(storage), images);
        BatchPathService paths = new BatchPathService(props);
        BatchConfigResolver resolver = new BatchConfigResolver(mapper, paths, props, profiles);
        FfmpegService ffmpegService = new FfmpegService(props);
        ffmpegService.ensureAvailable();
        NarrationLibrary library = new NarrationLibrary(resRoot.resolve("audio").resolve("narration"), ffmpegService);
        NarrationAssetService narrationAssets = new NarrationAssetService(props);
        PaintingOrderService paintingOrder = new PaintingOrderService();
        TimelineGenerator timelines = new TimelineGenerator(localization, new EngagementRules(localization),
                paintingOrder, library);
        OriginalArtworkService originals = new OriginalArtworkService(projects, images);
        FrameRenderer frames = new FrameRenderer(originals, localization);

        Path videoRoot = a.videoRoot != null && !a.videoRoot.isBlank()
                ? Path.of(a.videoRoot).toAbsolutePath().normalize()
                : paths.defaultVideoRoot();
        Files.createDirectories(videoRoot);
        String manifestStem = stripJsonExtension(manifest.getFileName().toString());

        System.out.println("=== Pixel Reveal batch render ===");
        System.out.println("Manifest:  " + manifest);
        System.out.println("Resources: " + resRoot);
        System.out.println("Videos:    " + videoRoot);
        System.out.println("FFmpeg:    " + ffmpeg);
        System.out.flush();

        long batchStartedMs = System.currentTimeMillis();
        java.time.Instant batchStartedAt = java.time.Instant.ofEpochMilli(batchStartedMs);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            LocalSfxLibrary localSfx = new LocalSfxLibrary(props);
            RenderingService rendering = new RenderingService(executor, projects, timelines, frames,
                    new AudioMixService(new ProceduralSoundGenerator(),
                            new NarrationService(List.of(new NoOpTextToSpeechProvider())), library, localSfx),
                    ffmpegService, storage, profiles, new ThumbnailService(paintingOrder),
                    new PublishingService(mapper), new ContactSheetService(frames), props, mapper);
            BatchRenderService renders = new BatchRenderService(rendering, storage, props, mapper);
            BatchImportService importer = new BatchImportService(resolver, paths, projects, images, storage, renders,
                    narrationAssets, originals);

            ImportRequest request = new ImportRequest();
            request.manifestPath = manifest.toString();
            request.startRender = true;
            request.duplicatePolicy = BatchImportService.DuplicatePolicy.UPDATE;
            request.overwritePolicy = a.overwrite ? OverwritePolicy.OVERWRITE : OverwritePolicy.SKIP;
            request.videoOutputRoot = videoRoot.toString();
            if (!a.projectIds.isEmpty()) request.projectIds = new ArrayList<>(a.projectIds);
            if (!a.languages.isEmpty()) request.languages = new ArrayList<>(a.languages);

            BatchImportResult result = importer.importBatch(request, ManifestSource.path(request.manifestPath));
            if (!result.renderStarted) {
                System.err.println("Import did not start a render.");
                for (ImportedProject p : result.projects) {
                    if (!p.errors.isEmpty()) System.err.println("  " + p.externalId + ": " + p.errors);
                }
                return 2;
            }

            Map<String, String> labels = new LinkedHashMap<>();
            for (ImportedProject ip : result.projects) labels.put(ip.projectId, ip.externalId);
            System.out.println("Queued " + result.projects.size() + " project(s), batch " + result.batchId);
            for (ImportedProject ip : result.projects) {
                if (!ip.warnings.isEmpty()) System.out.println("  warn " + ip.externalId + ": " + ip.warnings);
            }
            System.out.flush();

            BatchJobState initial = renders.get(result.batchId);
            int jobCount = initial == null ? result.projects.size() : Math.max(1, initial.jobs.size());
            CliProgress progress = CliProgress.open(jobCount);

            long deadline = System.currentTimeMillis() + a.timeoutMinutes * 60_000L;
            long started = batchStartedMs;
            BatchJobState state = initial != null ? initial : renders.get(result.batchId);
            try {
                do {
                    Thread.sleep(400);
                    state = renders.get(result.batchId);
                    progress.tick(state, labels, started);
                } while ((state.status == BatchJobState.Status.QUEUED || state.status == BatchJobState.Status.RUNNING)
                        && System.currentTimeMillis() < deadline);

                progress.tick(state, labels, started);
            } catch (Exception e) {
                progress.close();
                throw e;
            }

            progress.clearScreenAndClose();
            long batchEndedMs = System.currentTimeMillis();
            java.time.Instant batchEndedAt = java.time.Instant.ofEpochMilli(batchEndedMs);

            Path playlistPath = null;
            String playlistError = null;
            try {
                playlistPath = BatchPlaylistWriter.write(videoRoot, manifestStem, state);
            } catch (Exception e) {
                playlistError = e.getMessage() == null ? e.toString() : e.getMessage();
            }

            int requested = state.jobs.size();
            int rendered = 0;
            int skipped = 0;
            int failed = 0;
            List<String> errors = new ArrayList<>();
            List<String> warnings = new ArrayList<>(state.warnings == null ? List.of() : state.warnings);
            for (BatchJobState.ChildJob j : state.jobs) {
                if (j.status == BatchJobState.ChildStatus.COMPLETED && j.skipped) skipped++;
                else if (j.status == BatchJobState.ChildStatus.COMPLETED) rendered++;
                else if (j.status == BatchJobState.ChildStatus.FAILED
                        || j.status == BatchJobState.ChildStatus.CANCELLED
                        || j.status == BatchJobState.ChildStatus.QUEUED
                        || j.status == BatchJobState.ChildStatus.RUNNING) {
                    failed++;
                    String label = labels.getOrDefault(j.projectId, j.projectId) + "/" + j.language;
                    if (j.error != null && !j.error.isBlank()) errors.add(label + ": " + j.error);
                    else errors.add(label + ": " + j.status);
                }
            }
            if (playlistError != null) {
                errors.add("Playlist: " + playlistError);
            }

            boolean success = state.status == BatchJobState.Status.COMPLETED && failed == 0 && playlistError == null;
            printBatchSummary(manifest.getFileName().toString(), batchStartedAt, batchEndedAt,
                    batchEndedMs - batchStartedMs, requested, rendered, skipped, failed,
                    videoRoot, playlistPath, errors, warnings, success);

            System.out.println();
            System.out.println("Output files:");
            for (BatchJobState.ChildJob j : state.jobs) {
                String label = labels.getOrDefault(j.projectId, j.projectId) + "/" + j.language;
                System.out.println("  [" + label + (j.skipped ? " skipped" : "") + "]");
                for (String p : new String[]{j.videoPath, j.thumbnailPath, j.contactSheetPath, j.metadataPath}) {
                    if (p == null || p.isBlank()) continue;
                    System.out.println("    " + Path.of(p).toAbsolutePath().normalize());
                }
            }
            System.out.flush();
            return success ? 0 : 1;
        } finally {
            executor.shutdownNow();
        }
    }

    static void printBatchSummary(String manifestName, java.time.Instant startedAt, java.time.Instant endedAt,
                                  long durationMs, int requested, int rendered, int skipped, int failed,
                                  Path videoRoot, Path playlistPath, List<String> errors, List<String> warnings,
                                  boolean success) {
        System.out.println("========================================");
        System.out.println("PIXEL REVEAL STUDIO - BATCH SUMMARY");
        System.out.println("========================================");
        System.out.println("Manifest: " + manifestName);
        System.out.println("Started:  " + startedAt);
        System.out.println("Finished: " + endedAt);
        System.out.println();
        System.out.println("Requested videos: " + requested);
        System.out.println("Rendered videos:  " + rendered);
        System.out.println("Skipped videos:   " + skipped);
        System.out.println("Failed videos:    " + failed);
        System.out.println();
        System.out.println("Output directory:");
        System.out.println(videoRoot.toAbsolutePath().normalize());
        System.out.println();
        System.out.println("Playlist:");
        System.out.println(playlistPath == null ? "(not generated)" : playlistPath.toAbsolutePath().normalize());
        System.out.println();
        System.out.println("Total execution time: " + formatClock(durationMs));
        System.out.println("Status: " + (success ? "SUCCESS" : "FAILED"));
        if (warnings != null && !warnings.isEmpty()) {
            System.out.println();
            System.out.println("Warnings:");
            for (String w : warnings) System.out.println("  - " + w);
        }
        if (errors != null && !errors.isEmpty()) {
            System.out.println();
            System.out.println("Errors:");
            for (String e : errors) System.out.println("  - " + e);
        }
        System.out.println("========================================");
    }

    static String formatClock(long durationMs) {
        long totalSec = Math.max(0, durationMs / 1000);
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        return String.format("%02d:%02d:%02d", h, m, s);
    }

    static String stripJsonExtension(String name) {
        if (name == null) return "batch";
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".json")) return name.substring(0, name.length() - 5);
        return name;
    }

    /** Accept a path relative to cwd, relative to res/, or absolute under res/. */
    static Path resolveManifestArg(String raw, Path resRoot) {
        Path given = Path.of(raw).toAbsolutePath().normalize();
        if (Files.isRegularFile(given)) return given;
        Path underRes = resRoot.resolve(raw).normalize();
        if (Files.isRegularFile(underRes)) return underRes;
        return given;
    }

    /** Multi-line overall + per-job progress bars for the CLI. */
    static String progressBlock(BatchJobState state, Map<String, String> labels, long startedMs) {
        return progressBlock(state, labels, startedMs, false);
    }

    /**
     * Single live progress line (carriage-return safe). Status notes stay above and are never overwritten.
     * Example: {@code ALL 45% 1:20/~8:00 | dino 38% 0:45/~2:00 FRAMES | lion Q | turtle Q}
     */
    static String progressLine(BatchJobState state, Map<String, String> labels, long startedMs) {
        long now = System.currentTimeMillis();
        long elapsedSec = Math.max(0, (now - startedMs) / 1000);
        int overallPct = (int) Math.round(clamp01(state.progress) * 100);
        StringBuilder sb = new StringBuilder();
        sb.append("ALL ").append(bar(overallPct, 14)).append(' ')
                .append(String.format("%3d%%", overallPct)).append(' ')
                .append(formatElapsedEta(elapsedSec, overallRemainingSeconds(state, now)));
        Long typicalJobSec = typicalJobSeconds(state);
        for (BatchJobState.ChildJob j : state.jobs) {
            String name = labels.getOrDefault(j.projectId, j.projectName != null ? j.projectName : j.projectId);
            // Short label: elephant-easy -> easy, dinosaur-easy -> dino-ish keep external id tail
            String shortName = shortLabel(name);
            int pct = (int) Math.round(clamp01(j.progress) * 100);
            sb.append(" | ").append(shortName).append(' ');
            if (j.status == BatchJobState.ChildStatus.RUNNING) {
                long jobStart = j.startedAt != null ? j.startedAt.toEpochMilli() : startedMs;
                long jobElapsed = Math.max(0, (now - jobStart) / 1000);
                sb.append(bar(pct, 10)).append(' ').append(String.format("%3d%%", pct)).append(' ')
                        .append(formatElapsedEta(jobElapsed, jobRemainingSeconds(j, now)));
                if (j.stage != null && !j.stage.isBlank()) {
                    sb.append(' ').append(shortStage(j.stage));
                }
            } else if (j.status == BatchJobState.ChildStatus.COMPLETED) {
                sb.append("done");
                if (j.startedAt != null && j.completedAt != null) {
                    long took = Math.max(0, j.completedAt.toEpochMilli() - j.startedAt.toEpochMilli()) / 1000;
                    sb.append(' ').append(formatDuration(took));
                }
            } else if (j.status == BatchJobState.ChildStatus.QUEUED) {
                sb.append("queued");
                if (typicalJobSec != null) sb.append(" ~/").append(formatDuration(typicalJobSec));
            } else if (j.status == BatchJobState.ChildStatus.FAILED) {
                sb.append("FAIL");
            } else {
                sb.append(j.status);
            }
        }
        return sb.toString();
    }

    private static String shortLabel(String name) {
        if (name == null || name.isBlank()) return "?";
        // elephant-easy -> easy, lion-medium -> medium, dinosaur-easy -> easy
        int dash = name.lastIndexOf('-');
        if (dash > 0 && dash < name.length() - 1) return name.substring(dash + 1);
        return name.length() > 10 ? name.substring(0, 10) : name;
    }

    private static String shortStage(String stage) {
        return switch (stage) {
            case "RENDERING_FRAMES" -> "frames";
            case "GENERATING_TIMELINE" -> "timeline";
            case "PREPARING_AUDIO" -> "audio";
            case "PREPARING_ASSETS" -> "assets";
            case "COMBINING_AV" -> "mux";
            case "VALIDATING_OUTPUT", "VALIDATING" -> "check";
            case "PREPARING_DOWNLOADS" -> "publish";
            default -> stage.length() > 10 ? stage.substring(0, 10) : stage;
        };
    }

    /**
     * @param barsOnly when true, omit stage/message/error text (those scroll as info lines instead)
     */
    static String progressBlock(BatchJobState state, Map<String, String> labels, long startedMs, boolean barsOnly) {
        long now = System.currentTimeMillis();
        long elapsedSec = Math.max(0, (now - startedMs) / 1000);
        StringBuilder sb = new StringBuilder();
        sb.append("-------- progress --------\n");
        int overallPct = (int) Math.round(clamp01(state.progress) * 100);
        sb.append(String.format("OVERALL  %s %3d%%  %s  %s%n",
                bar(overallPct, 28), overallPct, state.status,
                formatElapsedEta(elapsedSec, overallRemainingSeconds(state, now))));
        int nameW = 18;
        for (BatchJobState.ChildJob j : state.jobs) {
            String name = labels.getOrDefault(j.projectId, j.projectName != null ? j.projectName : j.projectId);
            String label = name + "/" + j.language;
            if (label.length() > nameW) nameW = Math.min(36, label.length());
        }
        Long typicalJobSec = typicalJobSeconds(state);
        for (BatchJobState.ChildJob j : state.jobs) {
            String name = labels.getOrDefault(j.projectId, j.projectName != null ? j.projectName : j.projectId);
            String label = padRight(name + "/" + j.language, nameW);
            int pct = (int) Math.round(clamp01(j.progress) * 100);
            sb.append("  ").append(label).append(' ').append(bar(pct, 20)).append(' ')
                    .append(String.format("%3d%%", pct)).append(' ').append(j.status);
            if (j.status == BatchJobState.ChildStatus.RUNNING) {
                long jobStart = j.startedAt != null ? j.startedAt.toEpochMilli() : startedMs;
                long jobElapsed = Math.max(0, (now - jobStart) / 1000);
                Long remain = jobRemainingSeconds(j, now);
                sb.append("  ").append(formatElapsedEta(jobElapsed, remain));
                if (j.stage != null && !j.stage.isBlank()) sb.append("  ").append(j.stage);
            } else if (j.status == BatchJobState.ChildStatus.COMPLETED && j.startedAt != null && j.completedAt != null) {
                long took = Math.max(0, j.completedAt.toEpochMilli() - j.startedAt.toEpochMilli()) / 1000;
                sb.append("  ").append(formatDuration(took));
            } else if (j.status == BatchJobState.ChildStatus.QUEUED && typicalJobSec != null) {
                sb.append("  -- / ~").append(formatDuration(typicalJobSec));
            }
            if (!barsOnly) {
                if (j.message != null && !j.message.isBlank() && j.status == BatchJobState.ChildStatus.RUNNING) {
                    String msg = j.message.length() > 42 ? j.message.substring(0, 39) + "..." : j.message;
                    sb.append("  ").append(msg);
                }
                if (j.error != null && !j.error.isBlank()) sb.append("  ERR=").append(j.error);
            }
            sb.append('\n');
        }
        sb.append("--------------------------\n");
        return sb.toString();
    }

    /**
     * Render progress is front-loaded (setup jumps to ~25% in seconds, frames are most of the time).
     * Map raw progress onto approximate time-weight before estimating remaining work.
     */
    static double timeWeight(double progress) {
        double p = clamp01(progress);
        if (p < 0.25) return 0.10 * (p / 0.25);                 // setup ~10% of time
        if (p < 0.78) return 0.10 + 0.75 * ((p - 0.25) / 0.53); // frames ~75%
        return 0.85 + 0.15 * ((p - 0.78) / 0.22);               // finish ~15%
    }

    /** Remaining seconds for one job, or null when not enough signal. */
    static Long jobRemainingSeconds(BatchJobState.ChildJob j, long nowMs) {
        if (j == null || j.status != BatchJobState.ChildStatus.RUNNING) return null;
        long start = j.startedAt != null ? j.startedAt.toEpochMilli() : nowMs;
        long elapsedMs = Math.max(0, nowMs - start);
        if (elapsedMs < 3_000) return null;

        // Prefer frame i/n from the status message — most accurate during the long phase.
        int[] frame = parseFrameProgress(j.message);
        if (frame != null && frame[1] > 0 && frame[0] >= 2) {
            double frac = frame[0] / (double) frame[1];
            long framePhaseTotal = Math.round(elapsedMs / Math.max(0.02, frac));
            long frameRemain = Math.max(0, framePhaseTotal - elapsedMs);
            // Rough tail after frames (combine / validate / publish).
            long tail = Math.round(framePhaseTotal * 0.18);
            return (frameRemain + tail) / 1000;
        }

        double w = timeWeight(j.progress);
        if (w < 0.04 || w >= 0.995) return null;
        return Math.max(0, Math.round(elapsedMs * (1.0 - w) / w / 1000.0));
    }

    static Long overallRemainingSeconds(BatchJobState state, long nowMs) {
        Long typical = typicalJobSeconds(state);
        // While the first job is still running, estimate each queued job as that job's projected total.
        Long projectedFromRunning = null;
        long remain = 0;
        int queued = 0;
        boolean haveRunningEstimate = false;

        for (BatchJobState.ChildJob j : state.jobs) {
            if (j.status == BatchJobState.ChildStatus.COMPLETED
                    || j.status == BatchJobState.ChildStatus.FAILED
                    || j.status == BatchJobState.ChildStatus.CANCELLED) {
                continue;
            }
            if (j.status == BatchJobState.ChildStatus.RUNNING) {
                Long r = jobRemainingSeconds(j, nowMs);
                if (r == null) return null;
                remain += r;
                haveRunningEstimate = true;
                long start = j.startedAt != null ? j.startedAt.toEpochMilli() : nowMs;
                long elapsed = Math.max(0, (nowMs - start) / 1000);
                projectedFromRunning = elapsed + r;
            } else if (j.status == BatchJobState.ChildStatus.QUEUED) {
                queued++;
            }
        }

        if (queued > 0) {
            long perQueued;
            if (typical != null) {
                perQueued = typical;
            } else if (projectedFromRunning != null) {
                perQueued = projectedFromRunning;
            } else {
                return haveRunningEstimate ? remain : null;
            }
            remain += perQueued * queued;
        }

        return (haveRunningEstimate || queued > 0) ? remain : null;
    }

    static Long typicalJobSeconds(BatchJobState state) {
        long sum = 0;
        int n = 0;
        for (BatchJobState.ChildJob j : state.jobs) {
            if (j.status != BatchJobState.ChildStatus.COMPLETED) continue;
            if (j.startedAt == null || j.completedAt == null) continue;
            sum += Math.max(1, (j.completedAt.toEpochMilli() - j.startedAt.toEpochMilli()) / 1000);
            n++;
        }
        if (n == 0) return null;
        return sum / n;
    }

    /** Parse "Frame 12/750" / "Rendering frame 12/750" → {12,750}. */
    static int[] parseFrameProgress(String message) {
        if (message == null || message.isBlank()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)frame\\s+(\\d+)\\s*/\\s*(\\d+)")
                .matcher(message);
        if (!m.find()) return null;
        try {
            int cur = Integer.parseInt(m.group(1));
            int total = Integer.parseInt(m.group(2));
            if (total <= 0) return null;
            return new int[]{Math.min(cur, total), total};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** {@code elapsed / ~total} or {@code elapsed / --} while estimating. */
    static String formatElapsedEta(long elapsedSec, Long remainingSec) {
        String passed = formatDuration(elapsedSec);
        if (remainingSec == null) return passed + " / --";
        long total = Math.max(elapsedSec, elapsedSec + Math.max(0, remainingSec));
        return passed + " / ~" + formatDuration(total);
    }

    static String formatDuration(long seconds) {
        long s = Math.max(0, seconds);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, sec);
        return String.format("%d:%02d", m, sec);
    }

    private static String bar(int percent, int width) {
        int pct = Math.max(0, Math.min(100, percent));
        int filled = (int) Math.round(width * (pct / 100.0));
        StringBuilder b = new StringBuilder(width + 2);
        b.append('[');
        for (int i = 0; i < width; i++) b.append(i < filled ? '#' : '.');
        b.append(']');
        return b.toString();
    }

    private static double clamp01(double v) {
        if (v < 0) return 0;
        if (v > 1) return 1;
        return v;
    }

    private static String padRight(String s, int w) {
        if (s.length() >= w) return s.substring(0, w);
        return s + " ".repeat(w - s.length());
    }

    private static void printUsage() {
        System.out.println("""
                Usage:
                  render_videos.cmd -jsonfile <manifest.json>

                Options:
                  -jsonfile, --jsonfile   Batch manifest under res/ (name, relative, or absolute path)
                  -projects <ids>         Comma-separated project ids (default: all in manifest)
                  -languages <locales>    Comma-separated locales (default: each project's languages)
                  -output, --output       Video output root (default: <project-root>/videos)
                  -overwrite              Overwrite existing MP4s (default)
                  -no-overwrite           Skip outputs that already exist
                  -timeout-minutes N      Give up after N minutes (default 45)
                  -resources <dir>        Trusted resource root (default ../res)
                  -ffmpeg <path>          ffmpeg binary (or set FFMPEG_PATH)
                  -ffprobe <path>         ffprobe binary (or set FFPROBE_PATH)
                  -h, --help              Show this help

                MP4s are written under the video root (project folders preserved). A matching
                M3U8 playlist is written as videos/<manifest-name>.m3u8.

                Example:
                  render_videos.cmd -jsonfile kids-favorites-levels_20261212.json
                  render_videos.cmd -jsonfile kids-favorites-levels_20261212.json -projects dinosaur-easy,turtle-hard -languages en-US
                """);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static final class Args {
        String jsonFile;
        boolean overwrite = true;
        boolean help;
        int timeoutMinutes = 45;
        String resourcesRoot = "../res";
        String dataRoot = "target/batch-render-data";
        String videoRoot;
        String ffmpeg;
        String ffprobe;
        List<String> projectIds = new ArrayList<>();
        List<String> languages = new ArrayList<>();

        static Args parse(String[] args) {
            Args a = new Args();
            List<String> rest = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                String s = args[i];
                if (s.equals("-h") || s.equals("--help") || s.equals("/?")) {
                    a.help = true;
                } else if (s.equals("-overwrite") || s.equals("--overwrite")) {
                    a.overwrite = true;
                } else if (s.equals("-no-overwrite") || s.equals("--no-overwrite")) {
                    a.overwrite = false;
                } else if (s.startsWith("-jsonfile=") || s.startsWith("--jsonfile=")) {
                    a.jsonFile = s.substring(s.indexOf('=') + 1);
                } else if (s.equals("-jsonfile") || s.equals("--jsonfile")) {
                    a.jsonFile = needValue(args, ++i, s);
                } else if (s.equals("-projects") || s.equals("--projects")) {
                    a.projectIds.addAll(splitCsv(needValue(args, ++i, s)));
                } else if (s.equals("-languages") || s.equals("--languages") || s.equals("-lang") || s.equals("--lang")) {
                    a.languages.addAll(splitCsv(needValue(args, ++i, s)));
                } else if (s.equals("-output") || s.equals("--output") || s.equals("-videodir") || s.equals("--videodir")) {
                    a.videoRoot = needValue(args, ++i, s);
                } else if (s.equals("-timeout-minutes") || s.equals("--timeout-minutes")) {
                    a.timeoutMinutes = Integer.parseInt(needValue(args, ++i, s));
                } else if (s.equals("-resources") || s.equals("--resources")) {
                    a.resourcesRoot = needValue(args, ++i, s);
                } else if (s.equals("-data") || s.equals("--data")) {
                    a.dataRoot = needValue(args, ++i, s);
                } else if (s.equals("-ffmpeg") || s.equals("--ffmpeg")) {
                    a.ffmpeg = needValue(args, ++i, s);
                } else if (s.equals("-ffprobe") || s.equals("--ffprobe")) {
                    a.ffprobe = needValue(args, ++i, s);
                } else if (s.startsWith("-")) {
                    throw new IllegalArgumentException("Unknown option: " + s);
                } else {
                    rest.add(s);
                }
            }
            if (a.jsonFile == null && !rest.isEmpty()) a.jsonFile = rest.getFirst();
            return a;
        }

        private static String needValue(String[] args, int i, String flag) {
            if (i >= args.length) throw new IllegalArgumentException(flag + " requires a value");
            return args[i];
        }

        private static List<String> splitCsv(String raw) {
            List<String> out = new ArrayList<>();
            if (raw == null || raw.isBlank()) return out;
            for (String part : raw.split(",")) {
                String t = part.trim();
                if (!t.isEmpty()) out.add(t);
            }
            return out;
        }
    }
}
