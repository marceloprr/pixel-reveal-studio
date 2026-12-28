package com.pixelreveal.theme;

import java.nio.file.Path;

/** CLI: {@code java ... ChristmasAudioAssetMain [resourceRoot]} — writes missing Christmas WAVs. */
public final class ChristmasAudioAssetMain {
    private ChristmasAudioAssetMain() {}

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : "../res").toAbsolutePath().normalize();
        var report = ChristmasAudioAssets.ensurePresent(root);
        System.out.println("Christmas audio root: " + root);
        System.out.println("created: " + report.created());
        System.out.println("reused:  " + report.reused());
    }
}
