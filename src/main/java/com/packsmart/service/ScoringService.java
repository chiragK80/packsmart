package com.packsmart.service;

import com.packsmart.model.Models.*;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Explainable multi-criteria decision engine (weighted-sum MCDA).
 *
 * 1. Hard constraints remove unusable materials (heat, freezer, liquid/solid, category, user needs).
 * 2. Each remaining material gets an "adequacy" fit per criterion: barriers are satisficing
 *    (enough is enough - surplus is not rewarded, it only costs money and sustainability).
 * 3. Criterion weights come from the commodity's sensitivities, scaled by target shelf life,
 *    plus the user's cost / sustainability priorities.
 */
@Service
public class ScoringService {

    public record Result(List<ScoredMaterial> ranked, List<Rejected> rejected, double confidence) {}

    public Result score(Commodity c, List<Material> materials, int shelfLifeDays,
                        double costWeight, double sustainabilityWeight,
                        boolean requireTransparent, boolean microwave) {

        double shelfFactor = 0.5 + Math.min(Math.max(shelfLifeDays, 1), 365) / 365.0; // 0.5 .. 1.5
        boolean respiring = c.respiration() >= 3;

        Map<String, Double> weights = new LinkedHashMap<>();
        if (!respiring) weights.put("Oxygen barrier", c.oxygenSensitivity() * shelfFactor);
        weights.put("Moisture barrier", c.moistureSensitivity() * shelfFactor);
        weights.put("Light barrier", c.lightSensitivity() * shelfFactor);
        if (respiring) weights.put("Breathability match", c.respiration());
        weights.put("Mechanical protection", c.fragility() * 0.6);
        weights.put("Cost", costWeight * 10);
        weights.put("Sustainability", sustainabilityWeight * 10);
        double total = weights.values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0) total = 1;

        List<ScoredMaterial> ranked = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();

        for (Material m : materials) {
            String veto = veto(c, m, requireTransparent, microwave);
            if (veto != null) { rejected.add(new Rejected(m.name(), veto)); continue; }

            Map<String, Double> fit = new LinkedHashMap<>();
            fit.put("Oxygen barrier", adequacy(m.oxygenBarrier(), c.oxygenSensitivity() * shelfFactor));
            fit.put("Moisture barrier", adequacy(m.moistureBarrier(), c.moistureSensitivity() * shelfFactor));
            fit.put("Light barrier", adequacy(m.lightBarrier(), c.lightSensitivity() * shelfFactor));
            fit.put("Breathability match", 1 - Math.abs(m.breathability() - c.respiration()) / 10.0);
            fit.put("Mechanical protection", adequacy(m.strength(), c.fragility()));
            fit.put("Cost", m.cost() / 10.0);
            fit.put("Sustainability", m.sustainability() / 10.0);

            Map<String, Double> contrib = new LinkedHashMap<>();
            double score = 0;
            for (var w : weights.entrySet()) {
                double part = w.getValue() * fit.get(w.getKey()) / total * 100;
                contrib.put(w.getKey(), round1(part));
                score += part;
            }
            ranked.add(new ScoredMaterial(m, round1(score), contrib));
        }
        ranked.sort(Comparator.comparingDouble(ScoredMaterial::score).reversed());
        return new Result(ranked, rejected, confidence(ranked, c));
    }

    private static String veto(Commodity c, Material m, boolean transparent, boolean microwave) {
        if (!m.suitableCategories().contains(c.category()))
            return "Not a usual packaging for this type of food";
        if (m.maxTempC() < c.requiredHeatC())
            return "Cannot withstand " + (int) c.requiredHeatC() + "°C process/reheat temperature";
        if (c.frozen() && !m.freezerSafe()) return "Not freezer-safe";
        if (c.liquid() && !m.liquidSafe()) return "Not suitable for liquids";
        if (!c.liquid() && !m.solidSafe()) return "Liquid-only format";
        if (microwave && !m.microwaveSafe()) return "Not microwave-safe";
        if (transparent && m.transparency() < 6) return "Not transparent enough";
        return null;
    }

    /** 1.0 when the material meets the need; proportionally less when it falls short. */
    private static double adequacy(double provided, double need) {
        double n = Math.min(10, need);
        return n <= 0 ? 1.0 : Math.min(1.0, provided / n);
    }

    private static double confidence(List<ScoredMaterial> ranked, Commodity c) {
        if (ranked.size() < 2) return ranked.isEmpty() ? 0 : 0.5;
        double gap = ranked.get(0).score() - ranked.get(1).score();
        double conf = Math.max(0.5, Math.min(0.95, 0.5 + gap / 20.0));
        if (c.aiInferred()) conf -= 0.15;
        return round1(conf * 100) / 100.0;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
}
