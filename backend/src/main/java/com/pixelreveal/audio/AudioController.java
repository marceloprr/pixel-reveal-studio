package com.pixelreveal.audio;

import com.pixelreveal.project.model.ProjectModels.SoundType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/audio")
public class AudioController {
    private final ProceduralSoundGenerator generator;
    private final AudioMixService mixService;

    public AudioController(ProceduralSoundGenerator generator, AudioMixService mixService) {
        this.generator = generator;
        this.mixService = mixService;
    }

    @GetMapping("/sounds")
    public List<String> list() { return mixService.listSoundTypes(); }

    @GetMapping(value = "/sounds/{type}/preview", produces = "audio/wav")
    public ResponseEntity<byte[]> preview(@PathVariable String type,
                                          @RequestParam(defaultValue = "1.0") double pitch,
                                          @RequestParam(defaultValue = "0.7") double volume) {
        SoundType soundType = SoundType.valueOf(type);
        byte[] pcm = generator.generatePcm(soundType, pitch, volume, 42L);
        byte[] wav = generator.wrapWav(pcm);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + type + ".wav\"")
                .contentType(MediaType.parseMediaType("audio/wav"))
                .body(wav);
    }
}
