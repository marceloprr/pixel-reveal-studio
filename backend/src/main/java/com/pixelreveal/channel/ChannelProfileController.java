package com.pixelreveal.channel;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/profiles")
public class ChannelProfileController {
    private final ChannelProfileService profiles;

    public ChannelProfileController(ChannelProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping
    public List<ChannelProfile> list() { return profiles.list(); }

    @GetMapping("/{id}")
    public ChannelProfile get(@PathVariable String id) { return profiles.get(id); }

    @PostMapping
    public ChannelProfile create(@RequestBody ChannelProfile profile) { return profiles.save(profile); }

    @PutMapping("/{id}")
    public ChannelProfile update(@PathVariable String id, @RequestBody ChannelProfile profile) {
        profile.id = id;
        return profiles.save(profile);
    }

    @PostMapping("/{id}/duplicate")
    public ChannelProfile duplicate(@PathVariable String id) { return profiles.duplicate(id); }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        profiles.delete(id);
        return ResponseEntity.noContent().build();
    }
}
