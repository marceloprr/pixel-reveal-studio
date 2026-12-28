package com.pixelreveal.channel;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.pixelreveal.project.model.ProjectModels.Audience;
import com.pixelreveal.project.model.ProjectModels.AspectRatio;
import com.pixelreveal.project.model.ProjectModels.SoundType;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public class ChannelProfile {
    public String id;
    public String name;
    public String handle;
    public String defaultLanguage = "en-US";
    public String logoAssetId;
    public String mascotAssetId;
    public String watermarkAssetId;
    public String primaryColor = "#38BDF8";
    public String secondaryColor = "#F472B6";
    public String fontFamily = "Fredoka";
    public Audience audience = Audience.GENERAL;
    public AspectRatio defaultAspectRatio = AspectRatio.VERTICAL_9_16;
    public SoundType defaultSound = SoundType.BUBBLE_POP;
    public Map<String, String> defaultEngagementMessages = new HashMap<>();
    public Map<String, String> introConfig = new HashMap<>();
    public Map<String, String> outroConfig = new HashMap<>();
    public Map<String, String> publishingDefaults = new HashMap<>();
    public Instant createdAt;
    public Instant updatedAt;
}
