package com.packsmart.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.packsmart.model.Models.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Curated catalogue of foods and packaging materials (JSON), plus forgiving food-name matching:
 * exact words (incl. plurals), then typo-tolerant matching, then "did you mean" suggestions.
 */
@Component
public class KnowledgeBase {

    private record Entry(String key, Pattern pattern, Commodity commodity) {}

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBase.class);
    private static final int MAX_SAVED_NAME_WORDS = 4;
    private static final int MAX_SAVED_NAME_LENGTH = 40;

    private final ObjectMapper mapper;
    private final Path learnedFile;                                   // null = do not save new foods to disk
    private final Path catalogueFile;                                 // optional commodities.json on disk in dev
    private final List<Commodity> commodities;
    private final List<Material> materials;
    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private final List<Commodity> learned = new ArrayList<>();        // AI-profiled foods that are saved to learnedFile

    /** Without a learned-foods file: new foods are kept in memory only (used by the tests). */
    public KnowledgeBase(ObjectMapper mapper) throws IOException {
        this(mapper, null, null);
    }

    public KnowledgeBase(ObjectMapper mapper, String learnedFilePath) throws IOException {
        this(mapper, learnedFilePath, null);
    }

    @Autowired
    public KnowledgeBase(ObjectMapper mapper,
                         @Value("${packsmart.data.learned-file:data/learned-foods.json}") String learnedFilePath,
                         @Value("${packsmart.data.catalogue-file:}") String catalogueFilePath) throws IOException {
        this.mapper = mapper;
        this.learnedFile = resolveProjectPath(learnedFilePath, false);
        this.catalogueFile = resolveProjectPath(catalogueFilePath, true);
        List<Commodity> baseCommodities = (this.catalogueFile != null && Files.exists(this.catalogueFile))
                ? mapper.readValue(this.catalogueFile.toFile(), new TypeReference<List<Commodity>>() {})
                : mapper.readValue(new ClassPathResource("data/commodities.json").getInputStream(),
                new TypeReference<List<Commodity>>() {});
        this.commodities = new CopyOnWriteArrayList<>(baseCommodities);
        this.materials = mapper.readValue(new ClassPathResource("data/materials.json").getInputStream(),
                new TypeReference<List<Material>>() {});
        for (Commodity c : commodities) register(c);
        loadLearned();
    }

    private static Path resolveProjectPath(String rawPath, boolean mustExist) {
        if (rawPath == null || rawPath.isBlank()) return null;
        Path direct = Path.of(rawPath);
        if (direct.isAbsolute()) return (!mustExist || Files.exists(direct)) ? direct : null;
        Path inModule = Path.of("packsmart4").resolve(direct);
        if (Files.isDirectory(Path.of("packsmart4")) && Files.exists(Path.of("packsmart4", "pom.xml"))) {
            return (!mustExist || Files.exists(inModule)) ? inModule : null;
        }
        return (!mustExist || Files.exists(direct)) ? direct : null;
    }

    private void register(Commodity c) {
        addEntry(c.name(), c);
        c.aliases().forEach(a -> addEntry(a, c));
    }

    /** Loads foods the AI profiled in earlier sessions, so they are known from the start. */
    private void loadLearned() {
        if (learnedFile == null || !Files.exists(learnedFile)) return;
        try {
            List<Commodity> saved = mapper.readValue(learnedFile.toFile(), new TypeReference<List<Commodity>>() {});
            for (Commodity c : saved) {
                if (c.name() == null || c.name().isBlank() || known(c.name())) continue;
                learned.add(c);
                commodities.add(c);
                register(c);
            }
            log.info("Loaded {} saved food(s) from {}", learned.size(), learnedFile.toAbsolutePath());
        } catch (Exception e) {
            log.warn("Could not read {}: {}", learnedFile, e.getMessage());
        }
    }

    private boolean known(String name) {
        String key = norm(name);
        return entries.stream().anyMatch(e -> e.key().equals(key));
    }

    private void addEntry(String term, Commodity c) {
        String key = norm(term);
        if (key.isEmpty()) return;
        // whole words only; allows simple plurals (idli -> idlis, pickle -> pickles, sandwich -> sandwiches)
        entries.add(new Entry(key, Pattern.compile("\\b" + Pattern.quote(key) + "(?:e?s)?\\b"), c));
    }

    public List<Commodity> commodities() { return commodities; }
    public List<Material> materials() { return materials; }

    /** Every name and alias, sorted, for auto-complete in the UI. */
    public List<String> allTerms() {
        return entries.stream().map(Entry::key).distinct().sorted().toList();
    }

    public Optional<Commodity> find(String text) {
        String t = norm(text);
        if (t.isEmpty()) return Optional.empty();
        // 1. exact whole-word match, longest term wins ("idli batter" beats "idli")
        Entry best = null;
        for (Entry e : entries) {
            if ((best == null || e.key().length() > best.key().length()) && e.pattern().matcher(t).find()) best = e;
        }
        if (best != null) return Optional.of(best.commodity());

        // 2. typo-tolerant match ("dosaa", "biriani", "paner")
        return fuzzy(t);
    }

    /**
     * Adds a food profile that the AI built. It is used straight away and, when the name is short and clean,
     * saved to the learned-foods JSON file so it is still known after a restart. It stays flagged as AI-estimated.
     */
    public synchronized void remember(String name, Commodity c) {
        if (name == null || name.isBlank() || known(name)) return;
        String clean = name.trim().replaceAll("\\s+", " ");
        String shown = Character.toUpperCase(clean.charAt(0)) + clean.substring(1);
        Commodity food = new Commodity(shown, c.category(), c.oxygenSensitivity(), c.moistureSensitivity(), c.lightSensitivity(),
                c.respiration(), c.fragility(), c.requiredHeatC(), c.frozen(), c.liquid(), c.typicalShelfLifeDays(),
                c.aliases(), c.tip(), true);
        commodities.add(food);
        register(food);

        boolean cleanName = clean.length() <= MAX_SAVED_NAME_LENGTH && clean.split(" ").length <= MAX_SAVED_NAME_WORDS;
        if (!cleanName || learnedFile == null) return;     // long sentences are used in memory but not saved
        learned.add(food);
        try {
            Path parent = learnedFile.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            mapper.writerWithDefaultPrettyPrinter().writeValue(learnedFile.toFile(), learned);
            log.info("Saved new food '{}' to {}", shown, learnedFile.toAbsolutePath());
        } catch (IOException e) {
            log.warn("Could not save new food '{}': {}", shown, e.getMessage());
        }
        saveToCatalogueFile(food);
    }

    private void saveToCatalogueFile(Commodity food) {
        if (catalogueFile == null || !Files.exists(catalogueFile)) return;
        try {
            List<Commodity> list = new ArrayList<>(mapper.readValue(catalogueFile.toFile(), new TypeReference<List<Commodity>>() {}));
            String target = norm(food.name());
            boolean already = list.stream().anyMatch(x -> norm(x.name()).equals(target)
                    || x.aliases().stream().anyMatch(a -> norm(a).equals(target)));
            if (already) return;
            list.add(food);
            mapper.writerWithDefaultPrettyPrinter().writeValue(catalogueFile.toFile(), list);
            log.info("Added new food '{}' to {}", food.name(), catalogueFile.toAbsolutePath());
        } catch (IOException e) {
            log.warn("Could not update {}: {}", catalogueFile, e.getMessage());
        }
    }

    /** Up to three closest known foods, for "Did you mean ...?" messages. */
    public List<String> suggest(String text) {
        String t = norm(text);
        if (t.isEmpty()) return List.of();
        String[] tok = t.split(" ");
        Map<String, Double> best = new LinkedHashMap<>();
        for (Entry e : entries) {
            int n = e.key().split(" ").length;
            for (int i = 0; i + n <= tok.length; i++) {
                String phrase = String.join(" ", Arrays.copyOfRange(tok, i, i + n));
                double rel = (double) lev(phrase, e.key()) / Math.max(phrase.length(), e.key().length());
                best.merge(e.commodity().name(), rel, Math::min);
            }
        }
        return best.entrySet().stream()
                .filter(x -> x.getValue() <= 0.5)
                .sorted(Map.Entry.comparingByValue())
                .limit(3).map(Map.Entry::getKey).toList();
    }

    private Optional<Commodity> fuzzy(String t) {
        String[] tok = t.split(" ");
        Entry best = null;
        int bestD = Integer.MAX_VALUE;
        for (Entry e : entries) {
            String k = e.key();
            int allowed = k.length() <= 4 ? 0 : (k.length() <= 7 ? 1 : 2);
            if (allowed == 0) continue;
            int n = k.split(" ").length;
            for (int i = 0; i + n <= tok.length; i++) {
                String phrase = String.join(" ", Arrays.copyOfRange(tok, i, i + n));
                if (Math.abs(phrase.length() - k.length()) > allowed) continue;
                int d = lev(phrase, k);
                if (d <= allowed && (d < bestD || (d == bestD && k.length() > best.key().length()))) {
                    best = e;
                    bestD = d;
                }
            }
        }
        return best == null ? Optional.empty() : Optional.of(best.commodity());
    }

    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Classic edit distance. */
    static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return prev[b.length()];
    }
}
