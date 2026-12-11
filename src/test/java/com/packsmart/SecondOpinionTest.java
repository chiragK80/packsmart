package com.packsmart;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.model.Models.*;
import com.packsmart.service.*;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the AI second opinion with a fake LLM, so no API key or network is needed. */
class SecondOpinionTest {

    private static RecommendationService service(String llmReply, boolean aiOn) throws Exception {
        LlmClient fake = new LlmClient() {
            public boolean available() { return aiOn; }
            public Optional<String> complete(String system, String user) { return aiOn ? Optional.ofNullable(llmReply) : Optional.empty(); }
        };
        ObjectMapper mapper = new ObjectMapper();
        return new RecommendationService(new KnowledgeBase(mapper), new ScoringService(), new LlmService(fake, mapper));
    }

    private static RecommendRequest food(String name) {
        return new RecommendRequest(null, name, null, null, null, null, null);
    }

    @Test void flagsWhatMatchesTheCatalogueAndTheEngineTopChoice() throws Exception {
        String reply = """
                {"suggestions":[
                 {"material":"Metallised BOPP laminate","why":"Blocks light, air and moisture.","caution":""},
                 {"material":"Glass jar","why":"Inert and airtight.","caution":"Heavy and breakable."},
                 {"material":"Edible seaweed film","why":"Compostable.","caution":"Experimental, not widely available."}]}""";
        SecondOpinion so = service(reply, true).secondOpinion(food("potato chips")).orElseThrow();

        assertEquals(3, so.suggestions().size());
        assertTrue(so.suggestions().get(0).matchesTopChoice());
        assertTrue(so.suggestions().get(0).inCatalogue());
        assertFalse(so.suggestions().get(1).matchesTopChoice());
        assertTrue(so.suggestions().get(1).inCatalogue());
        assertFalse(so.suggestions().get(2).inCatalogue());
        assertFalse(so.disclaimer().isBlank());
    }

    @Test void matchesMaterialNamesByTheirWords() throws Exception {
        String reply = "{\"suggestions\":[{\"material\":\"PET bottle\",\"why\":\"Holds the gas.\",\"caution\":\"\"}]}";
        SecondOpinion so = service(reply, true).secondOpinion(food("cola")).orElseThrow();
        assertTrue(so.suggestions().get(0).matchesTopChoice());
    }

    @Test void keepsAtMostThreeIdeas() throws Exception {
        StringBuilder sb = new StringBuilder("{\"suggestions\":[");
        for (int i = 1; i <= 5; i++) sb.append(i > 1 ? "," : "").append("{\"material\":\"Idea ").append(i).append("\",\"why\":\"x\",\"caution\":\"\"}");
        sb.append("]}");
        assertEquals(3, service(sb.toString(), true).secondOpinion(food("idli")).orElseThrow().suggestions().size());
    }

    @Test void unreadableAiReplyGivesNoOpinion() throws Exception {
        assertTrue(service("this is not json", true).secondOpinion(food("idli")).isEmpty());
        assertTrue(service("{\"suggestions\":[]}", true).secondOpinion(food("idli")).isEmpty());
    }

    @Test void emptyWhenTheAiIsOff() throws Exception {
        assertTrue(service(null, false).secondOpinion(food("idli")).isEmpty());
    }

    @Test void unknownFoodIsRejected() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> service("{}", true).secondOpinion(food("zorblax")));
    }
}
