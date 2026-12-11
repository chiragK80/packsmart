package com.packsmart.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Calls the Google Gemini API (generateContent). Active by default; select Anthropic instead with
 * packsmart.llm.provider=anthropic. Never throws: failures degrade to rule-based mode.
 *
 * For speed it asks the model to think as little as possible (thinking level MINIMAL by default). If a model
 * does not accept that setting, the call is repeated once without it and the setting is switched off.
 */
@Component
@ConditionalOnProperty(name = "packsmart.llm.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiLlmClient.class);

    private final RestClient http;
    private final String apiKey, model, baseUrl, thinkingLevel;
    private volatile boolean useThinkingLevel;

    public GeminiLlmClient(@Value("${packsmart.llm.gemini.api-key:}") String apiKey,
                           @Value("${packsmart.llm.gemini.model}") String model,
                           @Value("${packsmart.llm.gemini.base-url}") String baseUrl,
                           @Value("${packsmart.llm.timeout-seconds:45}") int timeoutSeconds,
                           @Value("${packsmart.llm.gemini.thinking-level:MINIMAL}") String thinkingLevel) {
        this.apiKey = apiKey;
        this.model = model;
        this.baseUrl = baseUrl;
        this.thinkingLevel = thinkingLevel == null ? "" : thinkingLevel.trim().toUpperCase(Locale.ROOT);
        this.useThinkingLevel = !this.thinkingLevel.isEmpty();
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
            String text;
            try {
                text = extractText(send(system, user, useThinkingLevel));
            } catch (HttpClientErrorException.BadRequest e) {
                String body = e.getResponseBodyAsString();
                if (!useThinkingLevel || body == null || !body.toLowerCase(Locale.ROOT).contains("thinking")) throw e;
                log.warn("Model '{}' does not accept the thinking-level setting; retrying without it.", model);
                useThinkingLevel = false;
                text = extractText(send(system, user, false));
            }
            return text.isBlank() ? Optional.empty() : Optional.of(text);
        } catch (Exception e) {
            log.warn("Gemini call failed, falling back to rule-based mode: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private JsonNode send(String system, String user, boolean withThinkingLevel) {
        Map<String, Object> config = new HashMap<>();
        config.put("temperature", 0.2);
        config.put("maxOutputTokens", 4096);
        if (withThinkingLevel) config.put("thinkingConfig", Map.of("thinkingLevel", thinkingLevel));
        Map<String, Object> body = Map.of(
                "system_instruction", Map.of("parts", List.of(Map.of("text", system))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", user)))),
                "generationConfig", config);
        return http.post().uri(URI.create(baseUrl + "/" + model + ":generateContent"))
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .body(body)
                .retrieve().body(JsonNode.class);
    }

    /** Joins the answer text of the first candidate, skipping any "thought" parts. */
    public static String extractText(JsonNode res) {
        if (res == null) return "";
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : res.path("candidates").path(0).path("content").path("parts")) {
            if (part.path("thought").asBoolean(false)) continue;
            sb.append(part.path("text").asText(""));
        }
        return sb.toString().trim();
    }
}
