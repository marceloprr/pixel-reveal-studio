package com.pixelreveal.preset;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.project.model.ProjectModels;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.storage.StorageService;
import jakarta.annotation.PostConstruct;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

@Service
public class PresetService {
    private final StorageService storage;

    public PresetService(StorageService storage) {
        this.storage = storage;
    }

    @PostConstruct
    public void seed() throws IOException {
        for (VideoPreset preset : builtins()) {
            Path path = storage.presetsDir().resolve(preset.id + ".json");
            if (!Files.exists(path)) {
                save(preset);
            }
        }
    }

    public List<VideoPreset> list() {
        List<VideoPreset> list = new ArrayList<>();
        try (Stream<Path> paths = Files.list(storage.presetsDir())) {
            paths.filter(p -> p.toString().endsWith(".json")).forEach(p -> {
                try { list.add(storage.readJson(p, VideoPreset.class)); } catch (Exception ignored) {}
            });
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to list presets");
        }
        return list;
    }

    public VideoPreset get(String id) {
        Path path = storage.presetsDir().resolve(id + ".json");
        if (!Files.exists(path)) throw new ApiException(HttpStatus.NOT_FOUND, "Preset not found");
        try {
            return storage.readJson(path, VideoPreset.class);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read preset");
        }
    }

    public VideoPreset save(VideoPreset preset) {
        if (preset.id == null) preset.id = Ids.newId();
        try {
            storage.writeAtomicJson(storage.presetsDir().resolve(preset.id + ".json"), preset);
            return preset;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to save preset");
        }
    }

    public VideoPreset duplicate(String id) {
        VideoPreset src = get(id);
        src.id = Ids.newId();
        src.name = src.name + " Copy";
        src.builtin = false;
        return save(src);
    }

    public void delete(String id) {
        VideoPreset preset = get(id);
        if (preset.builtin) throw new ApiException(HttpStatus.BAD_REQUEST, "Cannot delete built-in preset");
        try {
            Files.deleteIfExists(storage.presetsDir().resolve(id + ".json"));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to delete preset");
        }
    }

    public void applyPreset(Project project, String presetId) {
        VideoPreset preset = get(presetId);
        project.video.durationSeconds = preset.durationSeconds;
        project.outputLanguages = new ArrayList<>(preset.languages);
        if (!project.challenges.isEmpty()) {
            Challenge c = project.challenges.getFirst();
            c.quiz.enabled = preset.quizEnabled;
            c.animation.style = AnimationStyle.valueOf(preset.animationStyle);
            c.animation.sequence = PaintSequence.valueOf(preset.sequence);
            c.animation.cellsPerSecond = preset.cellsPerSecond;
            c.audio.soundType = SoundType.valueOf(preset.soundType);
        }
        while (project.challenges.size() < preset.challengeCount) {
            Challenge c = new Challenge();
            c.id = Ids.newId();
            c.name = "Challenge " + (project.challenges.size() + 1);
            c.orderIndex = project.challenges.size();
            c.difficulty = project.challenges.size() == 0 ? Difficulty.EASY
                    : project.challenges.size() == 1 ? Difficulty.MEDIUM : Difficulty.HARD;
            project.challenges.add(c);
        }
    }

    private List<VideoPreset> builtins() {
        List<VideoPreset> list = new ArrayList<>();
        list.add(preset("quick-reveal", "Quick Reveal", "15s fast painting with final reveal", 15, 1, false, false, "POP", "COLOR_BY_COLOR", "BUBBLE_POP", 24, List.of("en-US")));
        list.add(preset("guess-character", "Guess the Character", "30s progressive quiz with clues", 30, 1, true, false, "POP", "COLOR_BY_COLOR", "BUBBLE_POP", 12, List.of("en-US")));
        list.add(preset("satisfying-asmr", "Satisfying ASMR", "60s smooth painting with sounds", 60, 1, false, false, "SMOOTH_FILL", "COLOR_BY_COLOR", "SOFT_PLUCK", 8, List.of("en-US")));
        list.add(preset("three-challenges", "Three Challenges", "60s easy/medium/hard set", 60, 3, true, false, "POP", "COLOR_BY_COLOR", "BUBBLE_POP", 14, List.of("en-US")));
        list.add(preset("long-coloring", "Long Coloring Video", "5 minute slower coloring", 300, 3, true, false, "SMOOTH_FILL", "COLOR_BY_COLOR", "PAINTING", 4, List.of("en-US")));
        list.add(preset("multi-language-shorts", "Multi-language Shorts", "30s EN + PT-BR localized shorts", 30, 1, true, true, "POP", "COLOR_BY_COLOR", "BUBBLE_POP", 12, List.of("en-US", "pt-BR")));
        list.add(preset("kids-shorts-25s", "Kids Shorts 25s", "25s engaging reveal with quiz pacing for YouTube Shorts", 25, 1, true, true, "POP", "ENGAGEMENT_REVEAL", "BUBBLE_POP", 28, List.of("en-US", "pt-BR")));
        return list;
    }

    private VideoPreset preset(String id, String name, String desc, int duration, int challenges, boolean quiz,
                               boolean multi, String style, String sequence, String sound, double cps, List<String> langs) {
        VideoPreset p = new VideoPreset();
        p.id = id;
        p.name = name;
        p.description = desc;
        p.durationSeconds = duration;
        p.challengeCount = challenges;
        p.quizEnabled = quiz;
        p.multiLanguage = multi;
        p.animationStyle = style;
        p.sequence = sequence;
        p.soundType = sound;
        p.cellsPerSecond = cps;
        p.languages = new ArrayList<>(langs);
        p.builtin = true;
        return p;
    }
}
