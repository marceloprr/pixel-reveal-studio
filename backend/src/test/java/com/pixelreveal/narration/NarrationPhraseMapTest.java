package com.pixelreveal.narration;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class NarrationPhraseMapTest {
    static final Path REAL_LIBRARY = Path.of("..", "res", "audio", "narration").toAbsolutePath().normalize();

    @Test
    void sameWordsIgnoresPunctuationCaseAndCurlyApostrophes() {
        assertTrue(NarrationPhraseMap.sameWords("It has very big ears!", "It has very big ears."));
        assertTrue(NarrationPhraseMap.sameWords("3, 2, 1!", "3 2 1"));
        assertTrue(NarrationPhraseMap.sameWords("Don’t blink", "don't blink."));
        assertTrue(NarrationPhraseMap.sameWords("Você consegue?", "você consegue"));
        assertFalse(NarrationPhraseMap.sameWords("It has a long trunk!", "It has very big ears."));
        assertFalse(NarrationPhraseMap.sameWords("Elephant", "Elephants"));
    }

    @Test
    void englishPhraseMapMapsEveryClipToItsSentence() {
        NarrationPhraseMap map = NarrationPhraseMap.load(REAL_LIBRARY.resolve("en-US")).orElseThrow();
        assertEquals("It has very big ears.", map.textOf("elephant/clue-01.wav").orElseThrow());
        assertEquals("It has a long trunk.", map.textOf("elephant/clue-02.wav").orElseThrow());
        assertEquals("Elephant.", map.textOf("elephant/answer.wav").orElseThrow());
        assertEquals("Can you guess the animal?", map.textOf("common/question.wav").orElseThrow());
        assertTrue(map.textOf("nope/clue-09.wav").isEmpty());
    }

    @Test
    void libraryRejectsAClipForADifferentSentence() {
        NarrationLibrary library = new NarrationLibrary(REAL_LIBRARY);
        assertTrue(library.mismatch(REAL_LIBRARY, "en-US", "elephant/clue-01.wav", "It has very big ears!").isEmpty());
        assertTrue(library.mismatch(REAL_LIBRARY, "en-US", "elephant/clue-01.wav", "It has a long trunk!").isPresent());
    }
}
