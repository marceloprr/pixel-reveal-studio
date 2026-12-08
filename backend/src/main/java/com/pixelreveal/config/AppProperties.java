package com.pixelreveal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "pixelreveal")
public record AppProperties(
        Storage storage,
        Ffmpeg ffmpeg,
        Rendering rendering,
        Limits limits
) {
    public record Storage(String root) {}
    public record Ffmpeg(String path, String ffprobePath) {}
    public record Rendering(int maxConcurrentJobs, int timeoutMinutes, int defaultFps) {}
    public record Limits(
            int maxGridSize,
            int minGridSize,
            int maxColors,
            int maxChallenges,
            int maxDurationSeconds,
            int maxImageDimension
    ) {}
}
