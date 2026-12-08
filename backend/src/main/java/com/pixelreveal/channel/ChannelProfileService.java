package com.pixelreveal.channel;

import com.pixelreveal.common.ApiException;
import com.pixelreveal.common.Ids;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.project.model.ProjectModels.Audience;
import com.pixelreveal.storage.StorageService;
import jakarta.annotation.PostConstruct;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

@Service
public class ChannelProfileService {
    private final StorageService storage;
    private final LocalizationService localization;

    public ChannelProfileService(StorageService storage, LocalizationService localization) {
        this.storage = storage;
        this.localization = localization;
    }

    @PostConstruct
    public void seed() throws IOException {
        if (list().isEmpty()) {
            save(defaultEn());
            save(defaultPt());
        }
    }

    public List<ChannelProfile> list() {
        List<ChannelProfile> list = new ArrayList<>();
        try (Stream<Path> paths = Files.list(storage.profilesDir())) {
            paths.filter(p -> p.toString().endsWith(".json")).forEach(p -> {
                try { list.add(storage.readJson(p, ChannelProfile.class)); } catch (Exception ignored) {}
            });
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to list profiles");
        }
        return list;
    }

    public ChannelProfile get(String id) {
        Path path = storage.profilesDir().resolve(id + ".json");
        if (!Files.exists(path)) throw new ApiException(HttpStatus.NOT_FOUND, "Profile not found");
        try {
            return storage.readJson(path, ChannelProfile.class);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read profile");
        }
    }

    public ChannelProfile save(ChannelProfile profile) {
        if (profile.id == null) profile.id = Ids.newId();
        if (profile.createdAt == null) profile.createdAt = Instant.now();
        profile.updatedAt = Instant.now();
        try {
            storage.writeAtomicJson(storage.profilesDir().resolve(profile.id + ".json"), profile);
            return profile;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to save profile");
        }
    }

    public ChannelProfile duplicate(String id) {
        ChannelProfile src = get(id);
        src.id = Ids.newId();
        src.name = src.name + " Copy";
        src.createdAt = Instant.now();
        return save(src);
    }

    public void delete(String id) {
        try {
            Files.deleteIfExists(storage.profilesDir().resolve(id + ".json"));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to delete profile");
        }
    }

    public ChannelProfile defaultForLanguage(String language) {
        return list().stream()
                .filter(p -> language.equals(p.defaultLanguage))
                .findFirst()
                .orElseGet(() -> list().isEmpty() ? defaultEn() : list().getFirst());
    }

    private ChannelProfile defaultEn() {
        ChannelProfile p = new ChannelProfile();
        p.id = "pixel-reveal-en";
        p.name = "Pixel Reveal";
        p.handle = "@PixelReveal";
        p.defaultLanguage = "en-US";
        p.primaryColor = "#38BDF8";
        p.secondaryColor = "#F472B6";
        p.audience = Audience.GENERAL;
        p.defaultEngagementMessages.put("en-US", localization.msg("en-US", "engage.likeIfRight"));
        return p;
    }

    private ChannelProfile defaultPt() {
        ChannelProfile p = new ChannelProfile();
        p.id = "pixel-reveal-br";
        p.name = "Pixel Reveal Brasil";
        p.handle = "@PixelRevealBrasil";
        p.defaultLanguage = "pt-BR";
        p.primaryColor = "#34D399";
        p.secondaryColor = "#FBBF24";
        p.audience = Audience.GENERAL;
        p.defaultEngagementMessages.put("pt-BR", localization.msg("pt-BR", "engage.likeIfRight"));
        return p;
    }
}
