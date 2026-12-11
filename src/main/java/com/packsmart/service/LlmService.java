package com.packsmart.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.model.Models.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The jobs the LLM does. It never makes the packaging decision: it (1) understands the request,
 * (2) fills in a profile for foods we have not catalogued, (3) explains the engine's ranking and
 * (4) offers an independent, clearly labelled "second opinion" with its own packaging ideas.
 */
@Service
public class LlmService {

    private static final Logger log = LoggerFactory.getLogger(LlmService.class);

    private static final String CATEGORIES =
            "Fresh produce, Fruits & eggs, Snacks, Bakery, Dairy, Meat & fish, Beverages, Dry staples, Oils & fats, "
            + "Frozen, Spices, Prepared foods, Fresh cooked, Batters & doughs, Sweets, Pickles & sauces, Hot drinks, Pizza, Fizzy drinks";

    private final LlmClient llm;
    private final ObjectMapper mapper;

    public LlmService(LlmClient llm, ObjectMapper mapper) {
        this.llm = llm;
        this.mapper = mapper;
    }

    public boolean available() { return llm.available(); }

    /** Natural language -> structured request. */
    public Optional<RecommendRequest> parseRequest(String query) {
        String system = """
                You extract packaging requirements from a user's message. Reply with ONE JSON object and nothing else:
                {"commodity": string|null, "shelfLifeDays": integer|null, "costWeight": number|null,
                 "sustainabilityWeight": number|null, "requireTransparent": boolean|null, "microwaveSafe": boolean|null}
                costWeight and sustainabilityWeight are 0..1 (null if the user did not express a priority).
                Convert shelf life to days. Use null for anything not stated. Never invent values.""";
        return call("understand request", system, query).flatMap(this::json).map(n -> new RecommendRequest(
                query,
                text(n, "commodity"),
                n.hasNonNull("shelfLifeDays") ? n.get("shelfLifeDays").asInt() : null,
                n.hasNonNull("costWeight") ? clamp(n.get("costWeight").asDouble(), 0, 1) : null,
                n.hasNonNull("sustainabilityWeight") ? clamp(n.get("sustainabilityWeight").asDouble(), 0, 1) : null,
                n.hasNonNull("requireTransparent") ? n.get("requireTransparent").asBoolean() : null,
                n.hasNonNull("microwaveSafe") ? n.get("microwaveSafe").asBoolean() : null));
    }

    /** Unknown food -> commodity profile on the same 0-10 scales as the catalogue. */
    public Optional<Commodity> inferCommodity(String name) {
        String system = """
                You are a food-packaging scientist. Profile the food below for packaging selection.
                Reply with ONE JSON object and nothing else, using these keys:
                {"category": one of [%s],
                 "oxygenSensitivity":0-10, "moistureSensitivity":0-10, "lightSensitivity":0-10,
                 "respiration":0-10 (0 unless it must breathe or vent: living produce, fermenting batter, steaming-hot food), "fragility":0-10,
                 "requiredHeatC": number (0 unless hot-fill/retort/reheat applies),
                 "frozen": boolean, "liquid": boolean, "typicalShelfLifeDays": integer}
                Category hints: idli/dosa/chapati/samosa straight from the stove = Fresh cooked; idli or dosa batter = Batters & doughs;
                 mithai, laddu, cakes = Sweets; pickles, chutneys, sauces, honey = Pickles & sauces; biryani, curries, cooked noodles = Prepared foods;
                 rice, flour, dal, noodles (dry), pasta, sugar = Dry staples; eggs and fruit = Fruits & eggs;
                 momos, burgers, rolls, chaat, street snacks = Fresh cooked; pizza = Pizza; chai or coffee served in cups = Hot drinks;
                 cola and soda = Fizzy drinks.
                 Be conservative and realistic.""".formatted(CATEGORIES);
        return call("profile new food", system, name).flatMap(this::json).map(n -> {
            String cat = normalizeCategory(text(n, "category"));
            return new Commodity(name, cat,
                    s(n, "oxygenSensitivity"), s(n, "moistureSensitivity"), s(n, "lightSensitivity"),
                    s(n, "respiration"), s(n, "fragility"),
                    Math.max(0, n.path("requiredHeatC").asDouble(0)),
                    n.path("frozen").asBoolean(false), n.path("liquid").asBoolean(false),
                    Math.max(1, n.path("typicalShelfLifeDays").asInt(30)), List.of(), null, true);
        });
    }

    private static String normalizeCategory(String raw) {
        if (raw == null || raw.isBlank()) return "Prepared foods";
        String lower = raw.trim().toLowerCase();
        for (String valid : CATEGORIES.split(", ")) {
            if (valid.toLowerCase().equals(lower)) return valid;
        }
        if (lower.contains("snack")) return "Snacks";
        if (lower.contains("sweet") || lower.contains("dessert") || lower.contains("mithai")) return "Sweets";
        if (lower.contains("hot drink") || lower.contains("tea") || lower.contains("coffee")) return "Hot drinks";
        if (lower.contains("fizzy") || lower.contains("soda") || lower.contains("cola")) return "Fizzy drinks";
        if (lower.contains("beverage") || lower.contains("drink") || lower.contains("juice")) return "Beverages";
        if (lower.contains("dairy") || lower.contains("milk") || lower.contains("cheese")) return "Dairy";
        if (lower.contains("bakery") || lower.contains("bread") || lower.contains("cake") || lower.contains("pastry")) return "Bakery";
        if (lower.contains("meat") || lower.contains("fish") || lower.contains("seafood")) return "Meat & fish";
        if (lower.contains("frozen") || lower.contains("ice cream")) return "Frozen";
        if (lower.contains("spice") || lower.contains("masala")) return "Spices";
        if (lower.contains("oil") || lower.contains("fat") || lower.contains("ghee")) return "Oils & fats";
        if (lower.contains("pickle") || lower.contains("sauce") || lower.contains("chutney") || lower.contains("condiment")) return "Pickles & sauces";
        if (lower.contains("batter") || lower.contains("dough")) return "Batters & doughs";
        if (lower.contains("fruit") || lower.contains("egg")) return "Fruits & eggs";
        if (lower.contains("produce") || lower.contains("vegetable") || lower.contains("salad")) return "Fresh produce";
        if (lower.contains("dry") || lower.contains("grain") || lower.contains("rice") || lower.contains("flour")) return "Dry staples";
        if (lower.contains("pizza")) return "Pizza";
        if (lower.contains("fresh cooked") || lower.contains("street")) return "Fresh cooked";
        return "Prepared foods";
    }

    /** Grounded explanation of the engine's output. Numbers come from the engine, not the model. */
    public Optional<String> explain(Commodity c, int shelfLifeDays, List<ScoredMaterial> ranked, List<Rejected> rejected) {
        String system = """
                You are a senior food-packaging technologist advising a food producer.
                Explain the ranking below in plain language. Use ONLY the scores supplied; do not invent numbers.
                Structure: 1) one-sentence verdict, 2) why the top choice wins (reference the biggest score contributors),
                3) the trade-off versus the runner-up, 4) one practical tip (for example modified atmosphere, desiccant,
                oxygen scavenger, perforation, storage temperature), 5) a one-line reminder to verify food-contact compliance
                (for example FSSAI, EU 10/2011, FDA) and to run shelf-life trials. Maximum 180 words, no markdown headings.""";
        StringBuilder u = new StringBuilder();
        u.append("Commodity: ").append(c.name()).append(" (").append(c.category()).append("), target shelf life ")
                .append(shelfLifeDays).append(" days. Sensitivities 0-10: oxygen ").append(c.oxygenSensitivity())
                .append(", moisture ").append(c.moistureSensitivity()).append(", light ").append(c.lightSensitivity())
                .append(", respiration ").append(c.respiration()).append(".\n");
        if (c.tip() != null) u.append("Known practical tip: ").append(c.tip()).append('\n');
        u.append("Ranking:\n");
        ranked.stream().limit(3).forEach(r -> u.append("- ").append(r.material().name()).append(" score ")
                .append(r.score()).append(" contributions ").append(r.contributions()).append('\n'));
        u.append("Excluded: ").append(rejected.stream().limit(6)
                .map(r -> r.material() + " (" + r.reason() + ")").collect(Collectors.joining("; ")));
        return call("explanation", system, u.toString());
    }

    /** One raw idea from the AI, before it is compared with the catalogue. */
    public record RawSuggestion(String material, String why, String caution) {}

    /** Independent second opinion: up to three packaging ideas, possibly outside the catalogue. */
    public Optional<List<RawSuggestion>> secondOpinion(Commodity c, int shelfLifeDays, double costWeight,
                                                       double sustainabilityWeight, boolean transparent, boolean microwave) {
        String system = """
                You are a senior food-packaging technologist giving an independent second opinion.
                Suggest up to 3 packaging materials or formats that could suit the food described. You may include newer,
                regional or alternative options, but only real, food-safe materials that are used in practice. Use concrete names
                (for example "Bagasse (sugarcane) clamshell box"), not vague words like "plastic". Do not invent numbers or test data.
                Reply with ONE JSON object and nothing else:
                {"suggestions":[{"material": string, "why": string (max 25 words), "caution": string (max 20 words, empty if none)}]}""";
        StringBuilder u = new StringBuilder();
        u.append("Food: ").append(c.name()).append(" (").append(c.category()).append("). Target shelf life ").append(shelfLifeDays)
                .append(" days. Sensitivity 0-10: oxygen ").append(c.oxygenSensitivity()).append(", moisture ").append(c.moistureSensitivity())
                .append(", light ").append(c.lightSensitivity()).append(". Needs to breathe or vent (0-10): ").append(c.respiration())
                .append(". Fragility 0-10: ").append(c.fragility()).append(".\n");
        if (c.requiredHeatC() > 0) u.append("Packed hot or heat-treated: must withstand ").append((int) c.requiredHeatC()).append(" C.\n");
        u.append("Frozen storage: ").append(c.frozen() ? "yes" : "no").append(". Liquid or pourable: ").append(c.liquid() ? "yes" : "no")
                .append(". Customer wants to see the food: ").append(transparent ? "yes" : "no")
                .append(". Customer will microwave it: ").append(microwave ? "yes" : "no")
                .append(". Priorities (0-10): low cost ").append(Math.round(costWeight * 10))
                .append(", eco-friendly ").append(Math.round(sustainabilityWeight * 10)).append('.');
        return call("second opinion", system, u.toString()).flatMap(this::json).map(n -> {
            List<RawSuggestion> out = new ArrayList<>();
            for (JsonNode s : n.path("suggestions")) {
                String material = clip(text(s, "material"), 80);
                if (material.isBlank()) continue;
                out.add(new RawSuggestion(material, clip(text(s, "why"), 220), clip(text(s, "caution"), 180)));
                if (out.size() == 3) break;
            }
            return out.isEmpty() ? null : out;
        });
    }

    // ---- helpers ----
    /** Calls the AI and logs how long it took, so slow answers are easy to spot in the console. */
    private Optional<String> call(String label, String system, String user) {
        long start = System.nanoTime();
        Optional<String> reply = llm.complete(system, user);
        log.info("AI call '{}' took {} ms ({})", label, (System.nanoTime() - start) / 1_000_000, reply.isPresent() ? "answered" : "no answer");
        return reply;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) + "..." : t;
    }

    private Optional<JsonNode> json(String raw) {
        try {
            int a = raw.indexOf('{'), b = raw.lastIndexOf('}');
            if (a < 0 || b <= a) return Optional.empty();
            return Optional.of(mapper.readTree(raw.substring(a, b + 1)));
        } catch (Exception e) {
            log.warn("Could not parse LLM JSON: {}", e.getMessage());
            return Optional.empty();
        }
    }
    private static String text(JsonNode n, String f) { return n.hasNonNull(f) ? n.get(f).asText() : null; }
    private static double s(JsonNode n, String f) { return clamp(n.path(f).asDouble(0), 0, 10); }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
