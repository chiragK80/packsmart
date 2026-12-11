package com.packsmart;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.model.Models.*;
import com.packsmart.service.*;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Checks that the app makes as few AI calls as possible, using a fake AI that counts its calls. */
class AiSpeedTest {

    private static final String OPINION = "{\"suggestions\":[{\"material\":\"Glass jar\",\"why\":\"Airtight.\",\"caution\":\"\"}]}";

    private static class CountingAi implements LlmClient {
        final AtomicInteger calls = new AtomicInteger();
        final ConcurrentLinkedDeque<String> queue = new ConcurrentLinkedDeque<>();   // "NONE" = no answer
        final String fallback;
        CountingAi(String fallback) { this.fallback = fallback; }
        public boolean available() { return true; }
        public Optional<String> complete(String system, String user) {
            calls.incrementAndGet();
            String reply = queue.poll();
            if (reply == null) reply = fallback;
            return "NONE".equals(reply) ? Optional.empty() : Optional.of(reply);
        }
    }

    private static RecommendationService service(CountingAi ai, boolean prefetch) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        RecommendationService s = new RecommendationService(new KnowledgeBase(mapper), new ScoringService(), new LlmService(ai, mapper));
        s.setPrefetch(prefetch);
        return s;
    }

    private static RecommendRequest query(String q) { return new RecommendRequest(q, null, null, null, null, null, null); }
    private static RecommendRequest food(String n) { return new RecommendRequest(null, n, null, null, null, null, null); }

    @Test void aPlainFoodNameMakesOnlyOneAiCall() throws Exception {
        CountingAi ai = new CountingAi("A short explanation.");
        service(ai, false).recommend(query("idli"));
        assertEquals(1, ai.calls.get());                    // only the explanation, no "understand request" call
    }

    @Test void aLongSentenceStillUsesTheAiToUnderstandIt() throws Exception {
        CountingAi ai = new CountingAi("A short explanation.");
        service(ai, false).recommend(query("20 idlis for 1 day with an eco friendly choice"));
        assertEquals(2, ai.calls.get());                    // understand request + explanation
    }

    @Test void theSameRequestIsExplainedOnlyOnce() throws Exception {
        CountingAi ai = new CountingAi("A short explanation.");
        RecommendationService s = service(ai, false);
        s.recommend(query("idli"));
        s.recommend(query("idli"));
        assertEquals(1, ai.calls.get());
    }

    @Test void theSecondOpinionIsComputedOnlyOnce() throws Exception {
        CountingAi ai = new CountingAi(OPINION);
        RecommendationService s = service(ai, false);
        assertTrue(s.secondOpinion(food("potato chips")).isPresent());
        assertTrue(s.secondOpinion(food("potato chips")).isPresent());
        assertEquals(1, ai.calls.get());
    }

    @Test void aFailedSecondOpinionIsNotRememberedSoTheNextTryWorks() throws Exception {
        CountingAi ai = new CountingAi(OPINION);
        ai.queue.add("NONE");
        RecommendationService s = service(ai, false);
        assertTrue(s.secondOpinion(food("potato chips")).isEmpty());
        assertTrue(s.secondOpinion(food("potato chips")).isPresent());
        assertEquals(2, ai.calls.get());
    }

    @Test void theBackgroundPrefetchMeansTheClickNeedsNoNewAiCall() throws Exception {
        CountingAi ai = new CountingAi(OPINION);
        RecommendationService s = service(ai, true);
        s.recommend(query("potato chips"));                 // explanation (1) + background second opinion (1)
        assertTrue(s.secondOpinion(food("Potato chips")).isPresent());
        assertEquals(2, ai.calls.get());
    }
}
