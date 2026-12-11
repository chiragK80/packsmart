package com.packsmart;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.model.Models.Commodity;
import com.packsmart.service.KnowledgeBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** New foods profiled by the AI are saved to a JSON file and known again after a restart. */
class KnowledgeBasePersistenceTest {

    private static Commodity profile(String name) {
        return new Commodity(name, "Beverages", 5, 1, 4, 0, 3, 0, false, true, 2, List.of(), "Keep chilled.", true);
    }

    @Test void newFoodIsSavedAndFoundAfterARestart(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("learned-foods.json");
        KnowledgeBase kb = new KnowledgeBase(new ObjectMapper(), file.toString());
        assertTrue(kb.find("zorblax smoothie").isEmpty());

        kb.remember("zorblax smoothie", profile("zorblax smoothie"));
        assertTrue(Files.exists(file));
        assertEquals("Zorblax smoothie", kb.find("zorblax smoothie").orElseThrow().name());

        KnowledgeBase restarted = new KnowledgeBase(new ObjectMapper(), file.toString());
        Commodity again = restarted.find("I want zorblax smoothies packed").orElseThrow();
        assertEquals("Zorblax smoothie", again.name());
        assertTrue(again.aiInferred());
        assertEquals("Beverages", again.category());
    }

    @Test void foodsAlreadyInTheCatalogueAreNotSavedAgain(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("learned-foods.json");
        KnowledgeBase kb = new KnowledgeBase(new ObjectMapper(), file.toString());
        kb.remember("idli", profile("idli"));
        assertFalse(Files.exists(file));
    }

    @Test void longSentencesAreUsedButNotSaved(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("learned-foods.json");
        KnowledgeBase kb = new KnowledgeBase(new ObjectMapper(), file.toString());
        String sentence = "how do I pack zorblax smoothie for my small shop please";
        kb.remember(sentence, profile(sentence));
        assertFalse(Files.exists(file));
        assertTrue(kb.find(sentence).isPresent());
    }

    @Test void nothingIsWrittenWithoutAFile() throws Exception {
        KnowledgeBase kb = new KnowledgeBase(new ObjectMapper());
        kb.remember("zorblax smoothie", profile("zorblax smoothie"));
        assertTrue(kb.find("zorblax smoothie").isPresent());
    }
}
