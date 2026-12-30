package com.paperagent.controller;

import com.paperagent.dto.DiscoveryResult;
import com.paperagent.service.DiscoveryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/discovery")
@RequiredArgsConstructor
public class DiscoveryController {

    private final DiscoveryService discoveryService;

    @GetMapping("/search")
    public ResponseEntity<List<DiscoveryResult>> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "all") String source,
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "all") String lang
    ) {
        List<DiscoveryResult> results = (lang == null || "all".equalsIgnoreCase(lang))
                ? discoveryService.search(query, source, limit)
                : discoveryService.search(query, source, limit, lang);

        String translatedQuery = !"zh".equalsIgnoreCase(lang)
                ? discoveryService.resolveTranslatedQuery(query)
                : null;
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (translatedQuery != null && !translatedQuery.isBlank() && isAsciiHeaderSafe(translatedQuery)) {
            builder.header("X-Translated-Query", translatedQuery);
            builder.header("Access-Control-Expose-Headers", "X-Translated-Query");
        }
        return builder.body(results);
    }

    private static boolean isAsciiHeaderSafe(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return false;
            }
        }
        return true;
    }
}
