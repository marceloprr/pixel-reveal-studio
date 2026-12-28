package com.pixelreveal.narration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The extracted library in {@code res/audio/narration} is complete, correctly formatted and matches its report. */
class NarrationLibraryAssetsTest {
    static final Path LIBRARY = Path.of("..", "res", "audio", "narration").toAbsolutePath().normalize();

    @Test
    void everyLocaleHasAllTwentyFiveClipsAsPcm16Mono48k() throws Exception {
        for (String locale : List.of("en-US", "pt-BR")) {
            for (String clip : NarrationCatalog.MASTER_SEGMENTS) {
                Path wav = LIBRARY.resolve(locale).resolve(clip);
                assertTrue(Files.isRegularFile(wav), wav.toString());
                int[] fmt = readFmt(wav);
                assertEquals(1, fmt[0], "PCM " + wav);
                assertEquals(1, fmt[1], "mono " + wav);
                assertEquals(48_000, fmt[2], "48 kHz " + wav);
                assertEquals(16, fmt[3], "16-bit " + wav);
            }
            try (var files = Files.walk(LIBRARY.resolve(locale))) {
                long wavs = files.filter(p -> p.toString().endsWith(".wav")).count();
                // Master split is 25 clips; supplementary CTA/difficulty drops may add more.
                assertTrue(wavs >= 25, locale + " clip count was " + wavs);
            }
        }
    }

    @Test
    void reportsMatchTheUntouchedMastersAndTheCatalogOrder() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        for (String locale : List.of("en-US", "pt-BR")) {
            JsonNode report = mapper.readTree(LIBRARY.resolve(locale).resolve("extraction-report.json").toFile());
            Path master = LIBRARY.resolve("pixel-reveal-" + locale + ".mp3");
            assertEquals(NarrationExtractor.sha256(master), report.get("masterSha256").asText(), "master unchanged " + locale);
            assertEquals(25, report.get("clipCount").asInt());
            double lastEnd = 0;
            for (int i = 0; i < 25; i++) {
                JsonNode c = report.get("clips").get(i);
                assertEquals(NarrationCatalog.MASTER_SEGMENTS.get(i), c.get("file").asText());
                double start = c.get("startSec").asDouble();
                double end = c.get("endSec").asDouble();
                assertTrue(start >= lastEnd - 1e-6, "clips are ordered and disjoint " + c);
                assertTrue(end - start > 0.5 && end - start < 4.0, "plausible phrase length " + c);
                lastEnd = end;
            }
        }
    }

    @Test
    void libraryResolvesEveryClipWithDurationAndBoundedGain() {
        NarrationLibrary library = new NarrationLibrary(LIBRARY);
        for (String locale : List.of("en-US", "pt-BR")) {
            for (String clip : NarrationCatalog.MASTER_SEGMENTS) {
                var info = library.resolveClip(LIBRARY, locale, clip).orElseThrow(() -> new AssertionError(clip));
                assertTrue(info.durationMs() > 500, clip);
                assertTrue(info.gain() >= 0.5 && info.gain() <= 2.5, clip + " gain " + info.gain());
            }
        }
        assertTrue(library.resolveClip(LIBRARY, "en-US", "../pixel-reveal-en-US.mp3").isEmpty());
        assertTrue(library.resolveClip(LIBRARY, "fr-FR", "common/question.wav").isEmpty());
    }

    /** {audioFormat, channels, sampleRate, bitsPerSample} from the WAV fmt chunk. */
    private static int[] readFmt(Path wav) throws Exception {
        byte[] head;
        try (var in = Files.newInputStream(wav)) {
            head = in.readNBytes(4096);
        }
        ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        b.position(12);
        while (b.remaining() >= 8) {
            int id = b.getInt();
            int size = b.getInt();
            if (id == 0x20746d66) {
                int format = b.getShort();
                int channels = b.getShort();
                int rate = b.getInt();
                b.getInt();
                b.getShort();
                int bits = b.getShort();
                return new int[]{format, channels, rate, bits};
            }
            b.position(b.position() + size);
        }
        throw new AssertionError("no fmt chunk in " + wav);
    }
}
