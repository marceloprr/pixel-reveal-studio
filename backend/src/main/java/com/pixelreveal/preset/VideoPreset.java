package com.pixelreveal.preset;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public class VideoPreset {
    public String id;
    public String name;
    public String description;
    public int durationSeconds;
    public int challengeCount = 1;
    public boolean quizEnabled = true;
    public boolean multiLanguage = false;
    public String animationStyle = "POP";
    public String sequence = "COLOR_BY_COLOR";
    public String soundType = "BUBBLE_POP";
    public double cellsPerSecond = 12;
    public List<String> languages = new ArrayList<>(List.of("en-US"));
    public Map<String, Object> extras = new HashMap<>();
    public boolean builtin;
}
