package com.pixelreveal.rendering;

import com.pixelreveal.batch.OutputFilePolicy.OverwritePolicy;

import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Optional render settings for batch exports. When {@code outputDirectory} is set, final
 * thumbnail/metadata/contact-sheet are written there. The MP4 goes to {@code videoOutputDirectory}
 * when set, otherwise to {@code outputDirectory} (temp files first, validated with ffprobe).
 *
 * @param outputDirectory      absolute destination directory for non-video artifacts
 * @param filenameBase         final file stem (e.g. "dinosaur-challenge-en-US"); wins over {@code filenamePattern}
 * @param filenamePattern      pattern with {projectId}, {projectName}, {locale}; used when base is null
 * @param overwritePolicy      SKIP / OVERWRITE / VERSION (null = OVERWRITE)
 * @param produceThumbnail     write {base}-thumbnail.png
 * @param writePublishingMetadata write publishing-{locale}.json/.txt
 * @param produceContactSheet  write {base}-contact-sheet.png / contact-sheet.png
 * @param videoOutputDirectory absolute MP4 destination (null = same as {@code outputDirectory})
 * @param onComplete           invoked once the job reached a terminal state (never throws into the renderer)
 */
public record RenderOptions(
        Path outputDirectory,
        String filenameBase,
        String filenamePattern,
        OverwritePolicy overwritePolicy,
        boolean produceThumbnail,
        boolean writePublishingMetadata,
        boolean produceContactSheet,
        Path videoOutputDirectory,
        Consumer<RenderJob> onComplete
) {
    public static RenderOptions toDirectory(Path outputDirectory, String filenameBase, OverwritePolicy policy) {
        return new RenderOptions(outputDirectory, filenameBase, null, policy, true, true, false, null, null);
    }

    public RenderOptions withOnComplete(Consumer<RenderJob> callback) {
        return new RenderOptions(outputDirectory, filenameBase, filenamePattern, overwritePolicy,
                produceThumbnail, writePublishingMetadata, produceContactSheet, videoOutputDirectory, callback);
    }

    public RenderOptions withContactSheet(boolean value) {
        return new RenderOptions(outputDirectory, filenameBase, filenamePattern, overwritePolicy,
                produceThumbnail, writePublishingMetadata, value, videoOutputDirectory, onComplete);
    }

    public RenderOptions withVideoOutputDirectory(Path videoDir) {
        return new RenderOptions(outputDirectory, filenameBase, filenamePattern, overwritePolicy,
                produceThumbnail, writePublishingMetadata, produceContactSheet, videoDir, onComplete);
    }

    /** Directory that receives the final MP4. */
    public Path effectiveVideoDirectory() {
        if (videoOutputDirectory != null) return videoOutputDirectory;
        return outputDirectory;
    }

    /** Resolve {projectId}/{projectName}/{locale} tokens; strips characters illegal in file names. */
    public static String applyPattern(String pattern, String projectId, String projectName, String locale) {
        String p = pattern == null || pattern.isBlank() ? "{projectId}-challenge-{locale}" : pattern;
        String out = p.replace("{projectId}", projectId == null ? "project" : projectId)
                .replace("{projectName}", projectName == null ? "project" : projectName)
                .replace("{locale}", locale == null ? "" : locale);
        return sanitizeFileStem(out);
    }

    public static String sanitizeFileStem(String name) {
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (cleaned.endsWith(".") || cleaned.endsWith(" ")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.isBlank() || cleaned.equals("..")) return "output";
        return cleaned.length() > 150 ? cleaned.substring(0, 150) : cleaned;
    }
}
