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
            if (!Files.exists(out)) {
                ImageIO.write(e.getValue(), "PNG", out.toFile());
            }
        }
        boolean hasDinosaur = projects.list().stream().anyMatch(p -> p.name.toLowerCase().contains("dinosaur"));
        if (!hasDinosaur) {
            CreateProjectRequest req = new CreateProjectRequest();
            req.name = "Dinosaur Challenge";
            req.presetId = "multi-language-shorts";
            req.channelProfileId = "pixel-reveal-en";
            req.languages = java.util.List.of("en-US", "pt-BR");
            Project project = projects.create(req);
            project.languageChannelProfileIds.put("en-US", "pixel-reveal-en");
            project.languageChannelProfileIds.put("pt-BR", "pixel-reveal-br");
            project.audience = Audience.GENERAL;
            Challenge challenge = project.challenges.getFirst();
            challenge.name = "Guess the Dinosaur";
            challenge.category = "Guess the Animal";
            challenge.gridWidth = 24;
            challenge.gridHeight = 24;
            challenge.maxColors = 8;
            challenge.animation.style = AnimationStyle.POP;
            challenge.animation.sequence = PaintSequence.COLOR_BY_COLOR;
            challenge.animation.cellsPerSecond = 12;
            challenge.audio.soundType = SoundType.BUBBLE_POP;
            challenge.audio.pitchVariation = 0.12;
            BufferedImage dino = arts.get("dinosaur");
            Path asset = storage.projectAssets(project.id).resolve("sample-dinosaur.png");
            ImageIO.write(dino, "PNG", asset.toFile());
            var result = images.generatePixelArt(dino, 24, 24, 8, new Color(15, 23, 42));
            challenge.imageAssetId = "sample-dinosaur";
            challenge.grid = result.grid();
            challenge.palette = result.palette();
            // Prefer painting large body colors first, detail later
            challenge.palette.colors.sort((a, b) -> Integer.compare(b.cellCount, a.cellCount));
            for (int i = 0; i < challenge.palette.colors.size(); i++) {
                challenge.palette.colors.get(i).priority = i;
            }
            project.localized.get("en-US").title = "Can You Guess the Animal? Dinosaur Pixel Art Challenge";
            project.localized.get("en-US").engagementMessage = "Like if you got it right!";
            project.localized.get("pt-BR").title = "Você Consegue Adivinhar o Animal? Desafio Pixel Art de Dinossauro";
            project.localized.get("pt-BR").engagementMessage = "Curta se você acertou!";
            projects.save(project);
            log.info("Seeded dinosaur sample project {}", project.id);
        }
    }
}
