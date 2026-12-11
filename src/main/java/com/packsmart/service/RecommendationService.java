package com.packsmart.service;

import com.packsmart.model.Models.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Orchestrates: understand request -> resolve commodity -> score -> explain. */
@Service
public class RecommendationService {

    private static final Pattern SHELF = Pattern.compile("(\\d+)\\s*(day|week|month)s?", Pattern.CASE_INSENSITIVE);

    private final KnowledgeBase kb;
    private final ScoringService scoring;
    private final LlmService llm;

    public RecommendationService(KnowledgeBase kb, ScoringService scoring, LlmService llm) {
        this.kb = kb;
        this.scoring = scoring;
        this.llm = llm;
    }

    private static final Logger log = LoggerFactory.getLogger(RecommendationService.class);

    /** Start the AI second opinion in the background as soon as a recommendation is made. */
    private volatile boolean prefetch = true;

    @Value("${packsmart.llm.prefetch-second-opinion:true}")
    public void setPrefetch(boolean prefetch) { this.prefetch = prefetch; }

    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ai-worker");
        t.setDaemon(true);
        return t;
    });

    /** Written explanations already received, so the same request is not sent to the AI twice. */
    private final Map<String, String> explanations = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 200; }
            });

    /** One shared future per request profile (running or finished). Failed answers are removed so a retry works. */
    private final Map<String, CompletableFuture<Optional<SecondOpinion>>> opinions = new ConcurrentHashMap<>();

    public RecommendationResponse recommend(RecommendRequest req) {
        List<String> warnings = new ArrayList<>();
        boolean llmUsed = false;
        boolean hasQuery = req.query() != null && !req.query().isBlank();
        if (!hasQuery && (req.commodity() == null || req.commodity().isBlank())) {
            throw new IllegalArgumentException("Please type the food you want to pack, for example: idli, dosa, noodles, basmati rice or pickle.");
        }

        // 1. Understand the request (LLM if available, otherwise explicit fields + keyword rules)
        RecommendRequest parsed = null;
        if (hasQuery && llm.available() && needsAiParsing(req.query())) {
            parsed = llm.parseRequest(req.query()).orElse(null);
            llmUsed = parsed != null;
        }
        String commodityName = firstText(req.commodity(), parsed == null ? null : parsed.commodity());

        // 2. Resolve the commodity: catalogue -> LLM-inferred profile -> error
        Commodity c = kb.find(commodityName).or(() -> kb.find(hasQuery ? req.query() : null)).orElse(null);
        if (c == null) {
            String name = firstText(commodityName, req.query());
            if (name != null && llm.available()) {
                c = llm.inferCommodity(name).orElse(null);
                if (c != null) {
                    kb.remember(name, c);
                    llmUsed = true;
                    warnings.add("'" + name + "' is not in the catalogue; its profile was inferred by AI. Verify with lab data.");
                }
            }
        }
        if (c == null) {
            String shown = firstText(commodityName, req.query());
            List<String> sug = kb.suggest(shown);
            throw new IllegalArgumentException("Sorry, I don't know \"" + shown + "\" yet. "
                    + (sug.isEmpty() ? "Try a simpler name such as idli, dosa, noodles, basmati rice or pickle."
                    : "Did you mean: " + String.join(", ", sug) + "?"));
        }

        // 3. Merge preferences: explicit > LLM-parsed > defaults
        int shelf = pick(req.shelfLifeDays(), parsed == null ? null : parsed.shelfLifeDays(),
                hasQuery ? shelfFromText(req.query()) : null, c.typicalShelfLifeDays());
        double costW = pick(req.costWeight(), parsed == null ? null : parsed.costWeight(), null, 0.4);
        double susW = pick(req.sustainabilityWeight(), parsed == null ? null : parsed.sustainabilityWeight(), null, 0.4);
        boolean transparent = Boolean.TRUE.equals(pick(req.requireTransparent(), parsed == null ? null : parsed.requireTransparent(), null, false));
        boolean microwave = Boolean.TRUE.equals(pick(req.microwaveSafe(), parsed == null ? null : parsed.microwaveSafe(), null, false));

        // 4. Deterministic scoring
        var result = scoring.score(c, kb.materials(), shelf, costW, susW, transparent, microwave);
        if (result.ranked().isEmpty()) {
            warnings.add("No material satisfies every constraint. Relax transparency, microwave or heat requirements.");
        }

        // 5. Explanation (LLM) with deterministic fallback
        // Start the AI second opinion in the background now, so it is usually ready when the user asks for it
        if (prefetch && llm.available() && !result.ranked().isEmpty()) {
            opinionFuture(c, shelf, costW, susW, transparent, microwave);
        }
        String explanation = result.ranked().isEmpty() ? ""
                : cachedExplanation(c, shelf, costW, susW, transparent, microwave, result);
        if (explanation != null) llmUsed = true;
        if (explanation == null && !result.ranked().isEmpty()) explanation = fallbackExplanation(c, shelf, result.ranked());

        return new RecommendationResponse(c, shelf, result.ranked().stream().limit(5).toList(),
                result.rejected(), result.confidence(), explanation, llmUsed, warnings);
    }

    private static final String DISCLAIMER = "AI-generated ideas. They are not checked against food-safety rules or lab data. "
            + "The rule-based recommendation above is the verified result.";
    private static final Set<String> STOP_WORDS = Set.of("with", "and", "the", "for", "lid");

    /**
     * AI second opinion. The AI sees only the food's profile (not our ranking), so it is independent;
     * we then flag which ideas are in our catalogue and whether one matches the engine's top choice.
     * Empty when the AI is off or could not answer.
     */
    public Optional<SecondOpinion> secondOpinion(RecommendRequest req) {
        if (!llm.available()) return Optional.empty();
        String name = firstText(req.commodity(), req.query());
        if (name == null) {
            throw new IllegalArgumentException("Please tell me which food you want a second opinion for.");
        }
        Commodity c = kb.find(name).orElseThrow(() -> new IllegalArgumentException("Sorry, I don't know \"" + name + "\" yet."));
        int shelf = req.shelfLifeDays() != null ? req.shelfLifeDays() : c.typicalShelfLifeDays();
        double costW = req.costWeight() != null ? req.costWeight() : 0.4;
        double susW = req.sustainabilityWeight() != null ? req.sustainabilityWeight() : 0.4;
        boolean transparent = Boolean.TRUE.equals(req.requireTransparent());
        boolean microwave = Boolean.TRUE.equals(req.microwaveSafe());
        try {
            // Joins the background prefetch if it is still running, or returns its finished answer at once.
            return opinionFuture(c, shelf, costW, susW, transparent, microwave).get(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private CompletableFuture<Optional<SecondOpinion>> opinionFuture(Commodity c, int shelf, double costW, double susW,
                                                                    boolean transparent, boolean microwave) {
        String k = key(c, shelf, costW, susW, transparent, microwave);
        if (opinions.size() > 200) opinions.values().removeIf(CompletableFuture::isDone);
        CompletableFuture<Optional<SecondOpinion>> fresh = new CompletableFuture<>();
        CompletableFuture<Optional<SecondOpinion>> existing = opinions.putIfAbsent(k, fresh);
        if (existing != null) return existing;
        pool.execute(() -> {
            Optional<SecondOpinion> result = Optional.empty();
            try {
                result = buildOpinion(c, shelf, costW, susW, transparent, microwave);
            } catch (RuntimeException e) {
                log.warn("AI second opinion failed: {}", e.getMessage());
            }
            if (result.isEmpty()) opinions.remove(k, fresh);   // do not keep failures: the next click tries again
            fresh.complete(result);
        });
        return fresh;
    }

    private Optional<SecondOpinion> buildOpinion(Commodity c, int shelf, double costW, double susW,
                                                 boolean transparent, boolean microwave) {
        var result = scoring.score(c, kb.materials(), shelf, costW, susW, transparent, microwave);
        Material top = result.ranked().isEmpty() ? null : result.ranked().get(0).material();

        return llm.secondOpinion(c, shelf, costW, susW, transparent, microwave).map(raw -> {
            List<Suggestion> out = new ArrayList<>();
            for (LlmService.RawSuggestion r : raw) {
                boolean inCatalogue = kb.materials().stream().anyMatch(m -> sameMaterial(m.name(), r.material()));
                boolean matchesTop = top != null && sameMaterial(top.name(), r.material());
                out.add(new Suggestion(r.material(), r.why(), r.caution(), inCatalogue, matchesTop));
            }
            return new SecondOpinion(c.name(), out, DISCLAIMER);
        });
    }

    private String cachedExplanation(Commodity c, int shelf, double costW, double susW, boolean transparent, boolean microwave,
                                     ScoringService.Result result) {
        if (!llm.available()) return null;
        String k = key(c, shelf, costW, susW, transparent, microwave);
        String hit = explanations.get(k);
        if (hit != null) return hit;
        String fresh = llm.explain(c, shelf, result.ranked(), result.rejected()).orElse(null);
        if (fresh != null) explanations.put(k, fresh);
        return fresh;
    }

    /** A plain food name (up to 3 words) that the catalogue already knows needs no AI call to be understood. */
    private boolean needsAiParsing(String query) {
        return kb.find(query).isEmpty() || query.trim().split("\\s+").length > 3;
    }

    private static String key(Commodity c, int shelf, double costW, double susW, boolean transparent, boolean microwave) {
        return c.name().toLowerCase(Locale.ROOT) + "|" + shelf + "|" + costW + "|" + susW + "|" + transparent + "|" + microwave;
    }

    /** Same material if the names share all their words (at least two), e.g. "PET bottle" and "Heat-set PET bottle". */
    private static boolean sameMaterial(String a, String b) {
        Set<String> x = words(a), y = words(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        Set<String> small = x.size() <= y.size() ? x : y;
        Set<String> big = small == x ? y : x;
        return small.size() >= 2 && big.containsAll(small);
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (w.length() > 2 && !STOP_WORDS.contains(w)) out.add(w);
        }
        return out;
    }

    private static String fallbackExplanation(Commodity c, int shelf, List<ScoredMaterial> ranked) {
        ScoredMaterial top = ranked.get(0);
        String drivers = top.contributions().entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(3)
                .map(e -> e.getKey().toLowerCase()).reduce((a, b) -> a + ", " + b).orElse("");
        String runnerUp = ranked.size() > 1 ? " Runner-up: " + ranked.get(1).material().name() + "." : "";
        return top.material().name() + " is the best fit for " + c.name().toLowerCase() + " at a " + shelf
                + "-day target shelf life, driven mainly by " + drivers + ". " + top.material().notes() + runnerUp
                + (c.tip() == null || c.tip().isBlank() ? "" : " Tip: " + c.tip())
                + " Verify food-contact compliance (for example FSSAI) and run a shelf-life trial before committing. "
                + "(Rule-based explanation; add an AI API key for AI-written advice.)";
    }

    private static Integer shelfFromText(String q) {
        Matcher m = SHELF.matcher(q);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group(1));
        return switch (m.group(2).toLowerCase()) { case "week" -> n * 7; case "month" -> n * 30; default -> n; };
    }

    @SafeVarargs
    private static <T> T pick(T... options) {
        for (T o : options) if (o != null) return o;
        return null;
    }

    private static String firstText(String... s) {
        for (String x : s) if (x != null && !x.isBlank()) return x;
        return null;
    }
}
