package com.packsmart.model;

import java.util.List;
import java.util.Map;

/** All domain records in one place. Scales are 0-10 unless stated otherwise. */
public final class Models {
    private Models() {}

    /** What the food needs from its package. Sensitivities: 0 = robust, 10 = extremely sensitive. */
    public record Commodity(
            String name, String category,
            double oxygenSensitivity, double moistureSensitivity, double lightSensitivity,
            double respiration,          // 0 = none; higher = must breathe or vent (fresh produce, fermenting batter, steaming-hot food)
            double fragility,            // need for mechanical protection
            double requiredHeatC,        // hot-fill / retort / reheating temperature the pack must survive
            boolean frozen, boolean liquid,
            int typicalShelfLifeDays,
            List<String> aliases,
            String tip,                  // practical advice shown to the user (may be null)
            boolean aiInferred) {
        public Commodity {
            aliases = aliases == null ? List.of() : aliases;
        }
        public Commodity asInferred() {
            return new Commodity(name, category, oxygenSensitivity, moistureSensitivity, lightSensitivity,
                    respiration, fragility, requiredHeatC, frozen, liquid, typicalShelfLifeDays, aliases, tip, true);
        }
    }

    /** Packaging material / format. Barrier and property scores: 0 = none, 10 = excellent. */
    public record Material(
            String id, String name,
            double oxygenBarrier, double moistureBarrier, double lightBarrier,
            double breathability, double strength,
            double maxTempC,
            double cost,             // 10 = cheapest
            double sustainability,   // 10 = best recyclability / renewability
            double transparency,
            boolean microwaveSafe, boolean freezerSafe, boolean liquidSafe, boolean solidSafe,
            List<String> suitableCategories,
            String notes,
            String example,          // everyday example people recognise
            String image) {}         // path of the illustration shown in the UI

    /** Free-text and/or structured request. All fields optional except one of query/commodity. */
    public record RecommendRequest(
            String query, String commodity, Integer shelfLifeDays,
            Double costWeight, Double sustainabilityWeight,
            Boolean requireTransparent, Boolean microwaveSafe) {}

    public record ScoredMaterial(Material material, double score, Map<String, Double> contributions) {}

    public record Rejected(String material, String reason) {}

    /** One AI-suggested packaging idea (unverified). */
    public record Suggestion(String material, String why, String caution,
                             boolean inCatalogue, boolean matchesTopChoice) {}

    /** The AI's independent second opinion, shown next to (never instead of) the engine's result. */
    public record SecondOpinion(String food, List<Suggestion> suggestions, String disclaimer) {}

    public record RecommendationResponse(
            Commodity commodity, int shelfLifeDays,
            List<ScoredMaterial> ranked, List<Rejected> rejected,
            double confidence, String explanation, boolean llmUsed, List<String> warnings) {}
}
