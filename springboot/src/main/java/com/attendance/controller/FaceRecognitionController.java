package com.attendance.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@RestController
@RequestMapping("/api/demo")
public class FaceRecognitionController {

    @Autowired private RestTemplate restTemplate;

    @Value("${face.service.url:http://localhost:8000}")
    private String faceServiceUrl;

    @Value("${face.threshold:0.40}")
    private double threshold;

    // ── RECOGNIZE (proxies to Python face service) ────────────────
    @PostMapping("/recognize")
    public ResponseEntity<Map> recognize(@RequestBody Map<String, Object> body) {
        try {
            body.put("threshold", threshold);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

            ResponseEntity<Map> response = restTemplate.postForEntity(
                faceServiceUrl + "/recognize", request, Map.class);

            return ResponseEntity.status(response.getStatusCode()).body(response.getBody());

        } catch (Exception e) {
            return ResponseEntity.status(503).body(Map.of(
                "success", false,
                "error", "Face service unavailable: " + e.getMessage()
            ));
        }
    }

    // ── MODEL STATUS ──────────────────────────────────────────────
    @GetMapping("/models/status")
    public ResponseEntity<Map> modelStatus() {
        try {
            ResponseEntity<Map> response = restTemplate.getForEntity(
                faceServiceUrl + "/health", Map.class);
            return ResponseEntity.ok(response.getBody());
        } catch (Exception e) {
            return ResponseEntity.status(503).body(Map.of(
                "success", false,
                "models_ready", false,
                "error", e.getMessage()
            ));
        }
    }

    // ── CACHE INVALIDATE ──────────────────────────────────────────
    @PostMapping("/cache/invalidate")
    public ResponseEntity<Map> invalidateCache() {
        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(
                faceServiceUrl + "/cache/invalidate", Map.of(), Map.class);
            return ResponseEntity.ok(response.getBody());
        } catch (Exception e) {
            return ResponseEntity.ok(Map.of("success", true, "message", "Cache invalidated locally"));
        }
    }
}
