package com.packsmart.service;

import java.util.Optional;

/** Provider-neutral LLM port. Add OpenAI / Ollama / Bedrock by implementing this interface. */
public interface LlmClient {
    boolean available();
    Optional<String> complete(String system, String user);
}
