package com.pixelreveal.narration;

import com.pixelreveal.narration.NarrationExtractor.Interval;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NarrationExtractorTest {
    private static final String LOG = """
            [silencedetect @ 0x1] silence_start: 1.398730
            [silencedetect @ 0x1] silence_end: 2.726916 | silence_duration: 1.328186
            [silencedetect @ 0x1] silence_start: 4.004875
            [silencedetect @ 0x1] silence_end: 5.261678 | silence_duration: 1.256803
            [silencedetect @ 0x1] silence_start: 7.1
            """;

    @Test
    void parsesSilencesIncludingOpenTrailingSilence() {
        List<Interval> silences = NarrationExtractor.parseSilences(LOG, 8.0);
        assertEquals(3, silences.size());
        assertEquals(1.39873, silences.get(0).start(), 1e-6);
        assertEquals(2.726916, silences.get(0).end(), 1e-6);
        assertEquals(8.0, silences.get(2).end(), 1e-9, "open silence runs to the end");
    }

    @Test
    void speechIsTheComplementOfSilence() {
        List<Interval> speech = NarrationExtractor.speechSegments(NarrationExtractor.parseSilences(LOG, 8.0), 8.0);
        assertEquals(3, speech.size());
        assertEquals(0.0, speech.get(0).start(), 1e-9);
        assertEquals(1.39873, speech.get(0).end(), 1e-6);
        assertEquals(5.261678, speech.get(2).start(), 1e-6);
        assertEquals(7.1, speech.get(2).end(), 1e-6);
    }

    @Test
    void ignoresTinyBlipsBetweenSilences() {
        List<Interval> silences = List.of(new Interval(1.0, 2.0), new Interval(2.05, 3.0));
        List<Interval> speech = NarrationExtractor.speechSegments(silences, 4.0);
        assertEquals(2, speech.size(), "the 50 ms blip is not a segment");
    }

    @Test
    void cutWindowsPadButNeverReachIntoTheNeighbour() {
        List<Interval> speech = List.of(new Interval(0.0, 1.0), new Interval(1.3, 2.0), new Interval(3.0, 4.0));
        List<Interval> cuts = NarrationExtractor.cutWindows(speech, 4.2);
        // short 0.3 s pause: neither side reaches past its midpoint
        assertEquals(1.15, cuts.get(0).end(), 1e-9);
        assertEquals(Math.max(1.15, 1.3 - NarrationExtractor.LEAD_PAD_SEC), cuts.get(1).start(), 1e-9);
        // long pause: full padding
        assertEquals(2.0 + NarrationExtractor.TAIL_PAD_SEC, cuts.get(1).end(), 1e-9);
        assertEquals(3.0 - NarrationExtractor.LEAD_PAD_SEC, cuts.get(2).start(), 1e-9);
        assertEquals(4.2, cuts.get(2).end(), 1e-9, "clamped to the file end");
        for (int i = 1; i < cuts.size(); i++) {
            assertTrue(cuts.get(i).start() >= cuts.get(i - 1).end(), "no overlapping clips");
        }
    }

    @Test
    void candidateParametersStartWithTheRequestedValues() {
        List<double[]> c = NarrationExtractor.candidateParameters(-40, 0.8);
        assertArrayEquals(new double[]{-40, 0.8}, c.getFirst());
        assertTrue(c.stream().anyMatch(p -> p[0] == -40 && p[1] == 0.6));
        assertTrue(c.stream().allMatch(p -> p[1] >= 0.3));
    }

    @Test
    void reportJsonContainsEveryClip() {
        var report = new NarrationExtractor.Report("en-US", "pixel-reveal-en-US.mp3", "abc", 3.0, -40, 0.8,
                List.of(new NarrationExtractor.Attempt(-40, 0.8, 2)),
                List.of(new NarrationExtractor.Clip(1, "common/question.wav", 0, 1.2, 0, 1.0, "Can you \"guess\"?"),
                        new NarrationExtractor.Clip(2, "common/start-painting.wav", 1.5, 3.0, 1.6, 2.8, null)));
        String json = NarrationExtractor.toJson(report);
        assertTrue(json.contains("\"clipCount\": 2"));
        assertTrue(json.contains("\"file\": \"common/question.wav\", \"startSec\": 0.000, \"endSec\": 1.200, \"durationSec\": 1.200"));
        assertTrue(json.contains("Can you \\\"guess\\\"?"));
        String md = NarrationExtractor.toMarkdown(List.of(report));
        assertTrue(md.contains("| 02 | `common/start-painting.wav` | 1.500 | 3.000 | 1.500 |"));
    }
}
