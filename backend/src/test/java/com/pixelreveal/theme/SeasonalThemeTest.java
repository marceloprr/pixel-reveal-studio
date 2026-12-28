package com.pixelreveal.theme;

import com.pixelreveal.localization.LocalizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SeasonalThemeTest {

    @Test
    void parsesKnownThemesAndFallsBack() {
        assertEquals(SeasonalThemeId.DEFAULT, SeasonalThemeId.parse(null));
        assertEquals(SeasonalThemeId.DEFAULT, SeasonalThemeId.parse("classic"));
        assertEquals(SeasonalThemeId.CHRISTMAS, SeasonalThemeId.parse("Christmas"));
        assertEquals(SeasonalThemeId.CHRISTMAS, SeasonalThemeId.parse("natal"));
        assertEquals(SeasonalThemeId.WINTER, SeasonalThemeId.parse("Winter"));
        assertEquals(SeasonalThemeId.WINTER, SeasonalThemeId.parse("inverno"));
        assertEquals(SeasonalThemeId.SUMMER, SeasonalThemeId.parse("Summer"));
        assertEquals(SeasonalThemeId.SUMMER, SeasonalThemeId.parse("verao"));
        assertEquals(SeasonalThemeId.SUMMER, SeasonalThemeId.parse("verão"));
        assertNull(SeasonalThemeId.parse("jungle-adventure"));
        assertTrue(SeasonalThemes.unrecognizedThemeWarning("jungle-adventure").isPresent());
        assertTrue(SeasonalThemes.unrecognizedThemeWarning("christmas").isEmpty());
        assertTrue(SeasonalThemes.unrecognizedThemeWarning("winter").isEmpty());
        assertTrue(SeasonalThemes.unrecognizedThemeWarning("summer").isEmpty());
        assertEquals(SeasonalThemeId.DEFAULT, SeasonalThemes.resolve("ocean-adventure").id());
        assertEquals(SeasonalThemeId.CHRISTMAS, SeasonalThemes.resolve("xmas").id());
        assertEquals(SeasonalThemeId.WINTER, SeasonalThemes.resolve("winter").id());
        assertEquals(SeasonalThemeId.SUMMER, SeasonalThemes.resolve("summer").id());
    }

    @Test
    void christmasLocalizationOverrides() {
        LocalizationService loc = new LocalizationService();
        assertTrue(loc.msg("en-US", "quiz.guessAnimal", "christmas").toLowerCase().contains("christmas"));
        assertTrue(loc.msg("pt-BR", "quiz.guessAnimal", "christmas").toLowerCase().contains("natal"));
        assertEquals("Here's your next clue!", loc.msg("en-US", "quiz.clue", "christmas"));
        assertEquals("Lá vai mais uma pista!", loc.msg("pt-BR", "quiz.clue", "christmas"));
        assertEquals("Merry Christmas!", loc.msg("en-US", "outro.default", "christmas"));
        assertEquals("Feliz Natal!", loc.msg("pt-BR", "outro.default", "christmas"));
        assertEquals("Can you guess the animal?", loc.msg("en-US", "quiz.guessAnimal", "default"));
        assertEquals("WINTER MYSTERY!", loc.msg("en-US", "header.playTitle", "winter"));
        assertEquals("MISTÉRIO DE INVERNO!", loc.msg("pt-BR", "header.playTitle", "winter"));
        assertEquals("SUMMER CHALLENGE!", loc.msg("en-US", "header.playTitle", "summer"));
        assertEquals("DESAFIO DE VERÃO!", loc.msg("pt-BR", "header.playTitle", "summer"));
        assertEquals("GUESS THE ANIMAL!", loc.msg("en-US", "header.playTitle", "default"));
    }

    @Test
    void christmasBackgroundPaintsWithoutThrowing() {
        SeasonalTheme theme = ChristmasSceneTheme.INSTANCE;
        BufferedImage img = new BufferedImage(1080, 1920, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D g = img.createGraphics();
        var layout = com.pixelreveal.rendering.VideoSceneTheme.studioLayout(1080, 1920);
        theme.paintBackground(g, layout, 1_200);
        theme.paintAmbientOverlays(g, layout, layout.board(), 1_200);
        theme.decorateBoardFrame(g, 40, 200, 1000, 1400, 16, 1_200);
        theme.decorateCountdown(g, layout, 3, 0.2, 1_200);
        g.dispose();
        assertEquals(SeasonalThemes.PROCEDURAL_CHRISTMAS_BGM, theme.proceduralSoundtrackAssetId());
        assertEquals("magical-pop", theme.preferredPaintingSfxPack());
    }

    @Test
    void materializesChristmasAudioAssets(@TempDir Path root) throws Exception {
        var report = ChristmasAudioAssets.ensurePresent(root);
        assertFalse(report.created().isEmpty());
        Path bed = root.resolve("audio/music/christmas-cheer.wav");
        assertTrue(Files.isRegularFile(bed));
        assertTrue(Files.size(bed) > 1000);
        var again = ChristmasAudioAssets.ensurePresent(root);
        assertTrue(again.created().isEmpty());
        assertFalse(again.reused().isEmpty());
    }
}
