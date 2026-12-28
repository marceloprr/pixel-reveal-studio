package com.pixelreveal.localization;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LocalizationServiceTest {
    @Test
    void returnsPtAndEnMessages() {
        LocalizationService svc = new LocalizationService();
        assertTrue(svc.msg("en-US", "quiz.guessAnimal").toLowerCase().contains("animal"));
        assertTrue(svc.msg("pt-BR", "quiz.guessAnimal").toLowerCase().contains("animal"));
        assertEquals("Any guesses?", svc.msg("en-US", "quiz.anyGuesses"));
        assertEquals("Algum palpite?", svc.msg("pt-BR", "quiz.anyGuesses"));
        assertTrue(svc.supportedLanguages().contains("en-US"));
        assertTrue(svc.supportedLanguages().contains("pt-BR"));
        assertTrue(svc.msg("en-US", "quiz.guessAnimal", "christmas").contains("Christmas"));
        assertTrue(svc.msg("pt-BR", "celebrate.greatJob", "christmas").toLowerCase().contains("bem"));
        assertEquals("WINTER MYSTERY!", svc.msg("en-US", "header.playTitle", "winter"));
        assertEquals("MISTÉRIO DE INVERNO!", svc.msg("pt-BR", "header.playTitle", "winter"));
        assertEquals("SUMMER CHALLENGE!", svc.msg("en-US", "header.playTitle", "summer"));
        assertEquals("DESAFIO DE VERÃO!", svc.msg("pt-BR", "header.playTitle", "summer"));
    }
}
