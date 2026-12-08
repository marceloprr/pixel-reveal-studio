package com.pixelreveal.preset;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/presets")
public class PresetController {
    private final PresetService presets;

    public PresetController(PresetService presets) {
        this.presets = presets;
    }

    @GetMapping
    public List<VideoPreset> list() { return presets.list(); }

    @GetMapping("/{id}")
    public VideoPreset get(@PathVariable String id) { return presets.get(id); }

    @PostMapping
    public VideoPreset create(@RequestBody VideoPreset preset) {
        preset.builtin = false;
        return presets.save(preset);
    }

    @PutMapping("/{id}")
    public VideoPreset update(@PathVariable String id, @RequestBody VideoPreset preset) {
        preset.id = id;
        return presets.save(preset);
    }

    @PostMapping("/{id}/duplicate")
    public VideoPreset duplicate(@PathVariable String id) { return presets.duplicate(id); }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        presets.delete(id);
        return ResponseEntity.noContent().build();
    }
}
