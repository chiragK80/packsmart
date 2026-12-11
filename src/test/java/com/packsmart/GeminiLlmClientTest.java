package com.packsmart;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.service.GeminiLlmClient;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the Gemini reply parsing and key handling without calling the network. */
class GeminiLlmClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test void readsTheAnswerTextAndSkipsThoughtParts() throws Exception {
        var res = MAPPER.readTree("""
                {"candidates":[{"content":{"parts":[
                  {"text":"private reasoning","thought":true},
                  {"text":"{\\"suggestions\\":"},
                  {"text":"[]}"}]}}]}""");
        assertEquals("{\"suggestions\":[]}", GeminiLlmClient.extractText(res));
    }

    @Test void blockedOrEmptyRepliesGiveEmptyText() throws Exception {
        assertEquals("", GeminiLlmClient.extractText(MAPPER.readTree("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}")));
        assertEquals("", GeminiLlmClient.extractText(null));
    }

    @Test void isOnlyAvailableWithAKey() {
        assertFalse(new GeminiLlmClient("", "model", "http://localhost", 5, "MINIMAL").available());
        assertFalse(new GeminiLlmClient("   ", "model", "http://localhost", 5, "MINIMAL").available());
        assertTrue(new GeminiLlmClient("some-key", "model", "http://localhost", 5, "MINIMAL").available());
    }
}
