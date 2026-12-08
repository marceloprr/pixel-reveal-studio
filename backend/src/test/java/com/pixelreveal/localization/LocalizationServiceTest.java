package com.pixelreveal.localization;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LocalizationServiceTest {
    @Test
    void returnsPtAndEnMessages() {
        LocalizationService svc = new LocalizationService();
        assertEquals("Can you guess the animal?", svc.msg("en-US", "quiz.guessAnimal"));
        assertTrue(svc.msg("pt-BR", "quiz.guessAnimal").toLowerCase().contains("adivinhar"));
        assertTrue(svc.supportedLanguages().contains("en-US"));
        assertTrue(svc.supportedLanguages().contains("pt-BR"));
    }
}
