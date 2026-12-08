package com.pixelreveal.image;

import com.pixelreveal.storage.StorageService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api/v1/samples")
public class SampleController {
    private final StorageService storage;

    public SampleController(StorageService storage) {
        this.storage = storage;
    }

    @GetMapping
    public List<String> list() throws Exception {
        Path dir = storage.assetsDir().resolve("samples");
        if (!Files.exists(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            List<String> names = new ArrayList<>();
            files.filter(f -> f.toString().endsWith(".png"))
                    .forEach(f -> names.add(f.getFileName().toString().replace(".png", "")));
            return names;
        }
    }

    @GetMapping("/{name}")
    public ResponseEntity<Resource> get(@PathVariable String name) {
        Path path = storage.safeResolve(storage.assetsDir().resolve("samples"), name + ".png");
        // safeResolve rejects dots in weird ways - samples use simple names
        path = storage.assetsDir().resolve("samples").resolve(name.replaceAll("[^a-zA-Z0-9_-]", "") + ".png");
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(new FileSystemResource(path));
    }
}
