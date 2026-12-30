package com.paperagent.controller;

import com.paperagent.dto.ModelConfigRequest;
import com.paperagent.dto.ModelConfigResponse;
import com.paperagent.dto.ModelProfileUpsertRequest;
import com.paperagent.dto.ModelTestRequest;
import com.paperagent.dto.ModelTestResponse;
import com.paperagent.service.ModelConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/settings/model")
@RequiredArgsConstructor
public class ModelSettingsController {

    private final ModelConfigService modelConfigService;

    @GetMapping
    public ModelConfigResponse getModelConfig() {
        return modelConfigService.getCurrentConfig();
    }

    @PutMapping
    public ResponseEntity<?> updateModelConfig(@RequestBody ModelConfigRequest request) {
        try {
            return ResponseEntity.ok(modelConfigService.updateConfig(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/profiles")
    public ResponseEntity<?> createProfile(@RequestBody ModelProfileUpsertRequest request) {
        try {
            return ResponseEntity.ok(modelConfigService.createProfile(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PutMapping("/profiles/{id}")
    public ResponseEntity<?> updateProfile(@PathVariable String id, @RequestBody ModelProfileUpsertRequest request) {
        try {
            return ResponseEntity.ok(modelConfigService.updateProfile(id, request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/profiles/{id}/activate")
    public ResponseEntity<?> activateProfile(@PathVariable String id) {
        try {
            return ResponseEntity.ok(modelConfigService.activateProfile(id));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @DeleteMapping("/profiles/{id}")
    public ResponseEntity<?> deleteProfile(@PathVariable String id) {
        try {
            return ResponseEntity.ok(modelConfigService.deleteProfile(id));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/test")
    public ModelTestResponse testModelConnection(@RequestBody ModelTestRequest request) {
        return modelConfigService.testConnection(request);
    }

    @DeleteMapping
    public ModelConfigResponse resetModelConfig() {
        return modelConfigService.resetToDefault();
    }
}
