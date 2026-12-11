package com.packsmart;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.model.Models.*;
import com.packsmart.service.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.core.io.ClassPathResource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the whole pipeline in offline mode (no LLM), so it needs no API key or network. */
class RecommendationEngineTest {

    static RecommendationService service;
    static KnowledgeBase kb;

    @BeforeAll
    static void setUp() throws Exception {
        kb = new KnowledgeBase(new ObjectMapper());
        LlmClient offline = new LlmClient() {
            public boolean available() { return false; }
            public Optional<String> complete(String s, String u) { return Optional.empty(); }
        };
        service = new RecommendationService(kb, new ScoringService(), new LlmService(offline, new ObjectMapper()));
    }

    private RecommendationResponse ask(String query) {
        return service.recommend(new RecommendRequest(query, null, null, null, null, null, null));
    }

    private static String top(RecommendationResponse r) { return r.ranked().get(0).material().id(); }

    // ---- food recognition: Indian foods, plurals, typos, phrases ----
    @Test void recognisesIdliAndPlurals() {
        assertEquals("Idli", ask("idli").commodity().name());
        assertEquals("Idli", ask("I want to pack 20 idlis").commodity().name());
    }

    @Test void batterIsNotTheSameAsCookedIdli() {
        assertEquals("Idli / dosa batter", ask("idli batter").commodity().name());
        assertEquals("Idli", ask("idli").commodity().name());
    }

    @Test void recognisesDosaAndToleratesTypos() {
        assertEquals("Dosa & uttapam", ask("masala dosa").commodity().name());
        assertEquals("Dosa & uttapam", ask("dosaa").commodity().name());
    }

    @Test void recognisesRiceNoodlesAndPickles() {
        assertEquals("Rice (raw grains)", ask("basmati rice").commodity().name());
        assertEquals("Instant noodles", ask("noodles").commodity().name());
        assertEquals("Pickle (achar)", ask("mango pickle").commodity().name());
        assertEquals("Rice dishes (biryani, pulao, curd rice)", ask("chicken biryani").commodity().name());
        assertEquals("Rice dishes (biryani, pulao, curd rice)", ask("curd rice").commodity().name());
    }

    // ---- sensible recommendations ----
    @Test void batterNeedsAVentedContainer() {
        var ids = ask("idli batter").ranked().stream().limit(2).map(m -> m.material().id()).toList();
        assertTrue(ids.contains("vented_tub"));
    }

    @Test void hotIdliAndDosaGetBreathableFoodPacks() {
        assertEquals("Fresh cooked", ask("idli").commodity().category());
        assertTrue(ask("dosa").ranked().stream().limit(3)
                .anyMatch(m -> m.material().id().equals("bagasse") || m.material().id().equals("grease_paper")));
    }

    @Test void instantNoodlesAndChipsGetMetallisedFilm() {
        assertEquals("met_bopp", top(ask("instant noodles")));
        assertEquals("met_bopp", top(ask("potato chips")));
    }

    @Test void leafyGreensNeedABreathingFilm() { assertEquals("perf_bopp", top(ask("lettuce for a week"))); }

    @Test void uhtMilkGetsAsepticCarton() { assertEquals("aseptic", top(ask("UHT milk"))); }

    @Test void picklesNeverGoInMetalTins() {
        var r = ask("mango pickle");
        assertTrue(r.ranked().stream().noneMatch(m -> m.material().id().equals("tinplate")));
    }

    @Test void microwaveMealsGetPpTub() {
        var r = service.recommend(new RecommendRequest("ready meal", null, null, null, null, null, true));
        assertEquals("pp_tub", top(r));
    }

    @Test void frozenFoodNeverGetsGlass() {
        assertTrue(ask("frozen peas").ranked().stream().noneMatch(m -> m.material().id().equals("glass")));
    }

    // ---- inputs ----
    @Test void shelfLifeIsParsedFromText() { assertEquals(42, ask("cheese for 6 weeks").shelfLifeDays()); }

    @Test void unknownFoodGivesAFriendlyMessage() {
        var e = assertThrows(IllegalArgumentException.class, () -> ask("zorblax"));
        assertTrue(e.getMessage().contains("zorblax"));
    }

    @Test void emptyInputAsksForAFood() {
        assertThrows(IllegalArgumentException.class, () -> ask("   "));
    }

    // ---- street food & fast food ----
    @Test void recognisesStreetFood() {
        assertEquals("Pani puri (golgappa)", ask("pani puri").commodity().name());
        assertEquals("Pani puri (golgappa)", ask("paani puri").commodity().name());
        assertEquals("Momos", ask("momos").commodity().name());
        assertEquals("Bhel puri & chaat", ask("chaat").commodity().name());
        assertEquals("Samosa, vada & fried hot snacks", ask("vada pav").commodity().name());
        assertEquals("Burger, sandwich & fries", ask("veg burger").commodity().name());
    }

    @Test void pizzaGetsAPizzaBox() { assertEquals("pizza_box", top(ask("pizza"))); }

    @Test void chaiServedHotGetsACup() {
        var r = ask("chai");
        assertEquals("Hot chai & coffee (served)", r.commodity().name());
        assertTrue(top(r).equals("kulhad") || top(r).equals("paper_cup"));
        assertEquals("Tea (leaves & powder)", ask("tea").commodity().name());
    }

    @Test void fizzyDrinksNeedGasTightPacks() { assertEquals("pet_bottle", top(ask("cola"))); }

    // ---- data quality ----
    @Test void everyFoodHasAtLeastOnePackagingOption() {
        var scoring = new ScoringService();
        for (Commodity c : kb.commodities()) {
            var r = scoring.score(c, kb.materials(), c.typicalShelfLifeDays(), 0.5, 0.5, false, false);
            assertFalse(r.ranked().isEmpty(), "No packaging option for " + c.name());
        }
    }

    @Test void everyMaterialHasAnExampleAndAnImage() throws Exception {
        for (Material m : kb.materials()) {
            assertNotNull(m.example(), m.id() + " needs an example");
            assertFalse(m.example().isBlank());
            assertTrue(new ClassPathResource("static" + m.image()).exists(), "Missing image for " + m.id());
        }
    }
}
