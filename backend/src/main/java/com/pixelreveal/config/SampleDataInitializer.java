package com.pixelreveal.config;

import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.image.SampleArtGenerator;
import com.pixelreveal.project.ProjectService;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.storage.StorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

@Component
public class SampleDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SampleDataInitializer.class);
    private static final String SAMPLE_ART_VERSION = "v6-crop-margin3";

    private final SampleArtGenerator artGenerator;
    private final StorageService storage;
    private final ProjectService projects;
    private final ImageProcessingService images;

    public SampleDataInitializer(SampleArtGenerator artGenerator, StorageService storage,
                                 ProjectService projects, ImageProcessingService images) {
        this.artGenerator = artGenerator;
        this.storage = storage;
        this.projects = projects;
        this.images = images;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Path samples = storage.assetsDir().resolve("samples");
        Files.createDirectories(samples);
        Map<String, BufferedImage> arts = artGenerator.generateAll();
        for (var e : arts.entrySet()) {
            Path out = samples.resolve(e.getKey() + ".png");
            // Always refresh procedural samples so artwork upgrades ship with the app.
            ImageIO.write(e.getValue(), "PNG", out.toFile());
        }

        Project dinosaur = projects.list().stream()
                .filter(p -> p.name.toLowerCase().contains("dinosaur"))
                .findFirst()
                .orElse(null);
        if (dinosaur == null) {
            CreateProjectRequest req = new CreateProjectRequest();
            req.name = "Dinosaur Challenge";
            req.presetId = "kids-shorts-25s";
            req.channelProfileId = "pixel-reveal-en";
            req.languages = java.util.List.of("en-US", "pt-BR");
            dinosaur = projects.create(req);
            dinosaur.languageChannelProfileIds.put("en-US", "pixel-reveal-en");
            dinosaur.languageChannelProfileIds.put("pt-BR", "pixel-reveal-br");
        }

        dinosaur.audience = Audience.MADE_FOR_KIDS;
        dinosaur.presetId = "kids-shorts-25s";
        dinosaur.video.gridScale = 0.94;
        dinosaur.video.backgroundColor = "#28C7FA";
        dinosaur.video.uncoloredBackground = "#F8FAFC";
        dinosaur.video.numberColor = "#475569";
        dinosaur.video.gridBorderColor = "#94A3B8";
        dinosaur.video.durationSeconds = 25;
        dinosaur.video.width = 1080;
        dinosaur.video.height = 1920;
        dinosaur.video.fps = 30;
        dinosaur.video.showPalette = true;
        dinosaur.video.showProgressBar = true;
        dinosaur.video.showNumbers = true;
        dinosaur.video.showGrid = true;
        ensureProjectLocalized(dinosaur, "en-US").intro = "Let's Play!";
        ensureProjectLocalized(dinosaur, "pt-BR").intro = "Vamos Brincar!";
        ensureProjectLocalized(dinosaur, "en-US").engagementMessage = "Did you get it right?";
        ensureProjectLocalized(dinosaur, "pt-BR").engagementMessage = "Você acertou?";
        ensureProjectLocalized(dinosaur, "en-US").title = "Can You Guess the Animal? Dinosaur Pixel Art Challenge";
        ensureProjectLocalized(dinosaur, "pt-BR").title = "Você Consegue Adivinhar o Animal? Desafio Pixel Art de Dinossauro";
        dinosaur.engagement.enabled = true;

        Challenge challenge = dinosaur.challenges.getFirst();
        challenge.name = "Guess the Dinosaur";
        challenge.category = "Guess the Animal";
        challenge.gridWidth = 48;
        challenge.gridHeight = 48;
        challenge.maxColors = 8;
        challenge.animation.style = AnimationStyle.POP;
        challenge.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        challenge.animation.cellsPerSecond = 28;
        challenge.animation.adaptSpeedToDuration = true;
        challenge.animation.cellDurationMs = 140;
        challenge.animation.randomWithinColorGroup = true;
        challenge.audio.soundType = SoundType.BUBBLE_POP;
        challenge.audio.pitchVariation = 0.14;
        challenge.audio.volumeVariation = 0.06;
        challenge.audio.backgroundMusicAssetId = "procedural-kids";
        challenge.audio.backgroundMusicVolume = 0.14;
        challenge.audio.volume = 0.42;
        challenge.audio.narrationEnabled = true;
        challenge.audio.throttleMs = 85;
        challenge.quiz.enabled = true;
        challenge.quiz.paintDuringMessage = false;
        challenge.quiz.pauseDurationMs = 1100;
        challenge.quiz.countdownSeconds = 2;
        challenge.quiz.milestonePercents = java.util.List.of(25, 50, 75);
        LocalizedChallengeContent en = ensureChallengeLocalized(challenge, "en-US");
        en.question = "What animal is hiding?";
        en.answer = "It's a dinosaur!";
        en.congratulations = "Great Job!";
        en.countdownMessage = "Last chance!";
        en.clueTexts = java.util.List.of("Any guesses?", "Look closely!", "Almost there!");
        LocalizedChallengeContent pt = ensureChallengeLocalized(challenge, "pt-BR");
        pt.question = "Que animal está escondido?";
        pt.answer = "É um dinossauro!";
        pt.congratulations = "Parabéns!";
        pt.countdownMessage = "Última chance!";
        pt.clueTexts = java.util.List.of("Algum palpite?", "Olhe com atenção!", "Está quase pronto!");

        String artMarker = "sample-dinosaur-" + SAMPLE_ART_VERSION;
        boolean needsRefresh = !artMarker.equals(challenge.imageAssetId)
                || challenge.grid == null
                || challenge.palette == null
                || challenge.grid.cells.stream().noneMatch(c -> !c.paintable);
        if (needsRefresh) {
            BufferedImage dino = arts.get("dinosaur");
            Path asset = storage.projectAssets(dinosaur.id).resolve("sample-dinosaur.png");
            Files.createDirectories(asset.getParent());
            ImageIO.write(dino, "PNG", asset.toFile());
            var result = images.generatePixelArt(dino, 48, 48, 8, new Color(255, 251, 235));
            challenge.imageAssetId = artMarker;
            challenge.grid = result.grid();
            challenge.palette = result.palette();
            log.info("Refreshed dinosaur sample project {} with kids-quality artwork ({})", dinosaur.id, SAMPLE_ART_VERSION);
        }

        projects.save(dinosaur);
    }

    private LocalizedContent ensureProjectLocalized(Project project, String language) {
        return project.localized.computeIfAbsent(language, lang -> new LocalizedContent());
    }

    private LocalizedChallengeContent ensureChallengeLocalized(Challenge challenge, String language) {
        return challenge.localized.computeIfAbsent(language, lang -> new LocalizedChallengeContent());
    }
}
