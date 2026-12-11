package com.packsmart.web;

import com.packsmart.model.Models.*;
import com.packsmart.service.KnowledgeBase;
import com.packsmart.service.LlmService;
import com.packsmart.service.RecommendationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class RecommendationController {

    private final RecommendationService service;
    private final KnowledgeBase kb;
    private final LlmService llm;

    public RecommendationController(RecommendationService service, KnowledgeBase kb, LlmService llm) {
        this.service = service;
        this.kb = kb;
        this.llm = llm;
    }

    @PostMapping("/recommend")
    public RecommendationResponse recommend(@RequestBody RecommendRequest request) {
        return service.recommend(request);
    }

    /** Optional AI second opinion: the AI's own packaging ideas, shown beside the verified result. */
    @PostMapping("/second-opinion")
    public ResponseEntity<?> secondOpinion(@RequestBody RecommendRequest request) {
        if (!llm.available()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "The AI second opinion needs the AI helper. Add your AI API key (GEMINI_API_KEY) and restart the app."));
        }
        var opinion = service.secondOpinion(request);
        if (opinion.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("error", "The AI helper could not answer right now. Please try again."));
        }
        return ResponseEntity.ok(opinion.get());
    }

    @GetMapping("/commodities")
    public List<String> commodities() {
        return kb.commodities().stream().map(Commodity::name).toList();
    }

    /** All food names and aliases, for the UI's auto-complete. */
    @GetMapping("/foods")
    public List<String> foods() { return kb.allTerms(); }

    @GetMapping("/materials")
    public List<Material> materials() { return kb.materials(); }

    @GetMapping("/status")
    public Map<String, Object> status() { return Map.of("llmEnabled", llm.available()); }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }
}
