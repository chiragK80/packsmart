package com.packsmart.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Calls the Anthropic Messages API. Active only with packsmart.llm.provider=anthropic. Never throws. */
@Component
@ConditionalOnProperty(name = "packsmart.llm.provider", havingValue = "anthropic")
public class AnthropicLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(AnthropicLlmClient.class);

    private final RestClient http;
    private final String apiKey, model, url;

    public AnthropicLlmClient(@Value("${packsmart.llm.anthropic.api-key:}") String apiKey,
                              @Value("${packsmart.llm.anthropic.model}") String model,
                              @Value("${packsmart.llm.anthropic.url}") String url,
                              @Value("${packsmart.llm.timeout-seconds:45}") int timeoutSeconds) {
        this.apiKey = apiKey;
        this.model = model;
        this.url = url;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public boolean available() { return apiKey != null && !apiKey.isBlank(); }

    @Override
    public Optional<String> complete(String system, String user) {
        if (!available()) return Optional.empty();
        try {
            JsonNode res = http.post().uri(url)
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .header("content-type", "application/json")
                    .body(Map.of("model", model, "max_tokens", 1200, "system", system,
                            "messages", List.of(Map.of("role", "user", "content", user))))
                    .retrieve().body(JsonNode.class);
            String text = res == null ? "" : res.path("content").path(0).path("text").asText("");
            return text.isBlank() ? Optional.empty() : Optional.of(text);
        } catch (Exception e) {
            log.warn("LLM call failed, falling back to rule-based mode: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
