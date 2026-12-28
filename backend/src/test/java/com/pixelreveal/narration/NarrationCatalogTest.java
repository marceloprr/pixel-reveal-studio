package com.pixelreveal.narration;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class NarrationCatalogTest {
    @Test
    void masterOrderHasTwentyFiveUniqueCatalogClips() {
        assertEquals(25, NarrationCatalog.MASTER_SEGMENTS.size());
        assertEquals(25, new HashSet<>(NarrationCatalog.MASTER_SEGMENTS).size());
        for (String clip : NarrationCatalog.MASTER_SEGMENTS) {
            assertTrue(NarrationCatalog.isCatalogClip(clip), clip);
        }
        assertEquals("common/question.wav", NarrationCatalog.MASTER_SEGMENTS.getFirst());
        assertEquals("lion/answer.wav", NarrationCatalog.MASTER_SEGMENTS.getLast());
        for (int i = 0; i < NarrationCatalog.MASTER_COMMON_CUES.size(); i++) {
            assertEquals("common/" + NarrationCatalog.MASTER_COMMON_CUES.get(i) + ".wav", NarrationCatalog.MASTER_SEGMENTS.get(i));
        }
    }

    @Test
    void mapsCommonAndProjectCues() {
        assertEquals("common/countdown.wav", NarrationCatalog.clipPath(NarrationCatalog.COUNTDOWN, "lion"));
        assertEquals("lion/clue-02.wav", NarrationCatalog.clipPath(NarrationCatalog.clueCue(2), "lion"));
        assertEquals("turtle/answer.wav", NarrationCatalog.clipPath(NarrationCatalog.ANSWER, "turtle"));
        assertEquals("common/subscribe.wav", NarrationCatalog.clipPath(NarrationCatalog.SUBSCRIBE, null));
        assertEquals("common/difficulty-hard.wav", NarrationCatalog.clipPath(NarrationCatalog.difficultyCue("HARD"), "turtle"));
        assertNull(NarrationCatalog.clipPath(NarrationCatalog.ANSWER, null), "project cue needs a project key");
        assertNull(NarrationCatalog.clipPath("Can you guess the animal?", "lion"), "free text is never a cue");
    }

    @Test
    void rejectsPathsOutsideTheCatalog() {
        assertFalse(NarrationCatalog.isCatalogClip("../secret.wav"));
        assertFalse(NarrationCatalog.isCatalogClip("common/../../x.wav"));
        assertFalse(NarrationCatalog.isCatalogClip("common/unknown.wav"));
        assertFalse(NarrationCatalog.isCatalogClip("lion/roar.wav"));
        assertFalse(NarrationCatalog.isCatalogClip("Lion/answer.wav"));
        assertFalse(NarrationCatalog.isCatalogClip("common/question.mp3"));
        assertFalse(NarrationCatalog.isValidProjectKey("common"));
        assertFalse(NarrationCatalog.isValidLocale("../en-US"));
        assertTrue(NarrationCatalog.isValidLocale("pt-BR"));
    }
}
