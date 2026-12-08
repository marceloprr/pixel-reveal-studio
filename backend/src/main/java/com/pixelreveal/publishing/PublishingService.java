package com.pixelreveal.publishing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pixelreveal.project.model.ProjectModels.LanguagePublishing;
import com.pixelreveal.project.model.ProjectModels.Project;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class PublishingService {
    private final ObjectMapper mapper;

    public PublishingService(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public void export(Project project, String language, String videoFilename, String thumbFilename, Path jsonPath) throws IOException {
        LanguagePublishing meta = project.publishing.byLanguage.getOrDefault(language, new LanguagePublishing());
        if (meta.title == null && project.localized.get(language) != null) {
            meta.title = project.localized.get(language).title;
            meta.description = project.localized.get(language).description;
            meta.tags = project.localized.get(language).tags;
            meta.hashtags = project.localized.get(language).hashtags;
        }
        if (meta.title == null || meta.title.isBlank()) {
            meta.title = language.startsWith("pt")
                    ? "Você Consegue Adivinhar o Animal? Desafio Pixel Art"
                    : "Can You Guess the Animal? Pixel Art Challenge";
        }
        if (meta.description == null || meta.description.isBlank()) {
            meta.description = language.startsWith("pt")
                    ? "Veja a imagem misteriosa ganhar vida, uma cor de cada vez. Você consegue adivinhar o animal antes da revelação?"
                    : "Watch the mystery image come to life, one color at a time. Can you guess the animal before the final reveal?";
        }
        meta.language = language;
        meta.audience = project.audience.name();
        meta.channelProfileId = project.languageChannelProfileIds.getOrDefault(language, project.channelProfileId);
        meta.videoFilename = videoFilename;
        meta.thumbnailFilename = thumbFilename;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", meta.title);
        payload.put("description", meta.description);
        payload.put("tags", meta.tags);
        payload.put("hashtags", meta.hashtags);
        payload.put("language", meta.language);
        payload.put("category", meta.category);
        payload.put("intendedAudience", meta.audience);
        payload.put("channelProfileId", meta.channelProfileId);
        payload.put("thumbnailFilename", meta.thumbnailFilename);
        payload.put("videoFilename", meta.videoFilename);
        mapper.writerWithDefaultPrettyPrinter().writeValue(jsonPath.toFile(), payload);

        Path txt = jsonPath.resolveSibling(jsonPath.getFileName().toString().replace(".json", ".txt"));
        String text = "Title: " + meta.title + "\n\nDescription:\n" + meta.description + "\n";
        Files.writeString(txt, text);
    }
}
