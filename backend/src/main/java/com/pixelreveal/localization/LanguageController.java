package com.pixelreveal.localization;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/languages")
public class LanguageController {
    private final LocalizationService localization;

    public LanguageController(LocalizationService localization) {
        this.localization = localization;
    }

    @GetMapping
    public List<String> list() { return localization.supportedLanguages(); }

    @GetMapping("/defaults")
    public Map<String, Map<String, String>> defaults() { return localization.allDefaults(); }
}
