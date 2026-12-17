package com.superagent.observability;

import com.superagent.core.observability.ObsExperimentConfig;
import com.superagent.core.observability.ObsExperimentStore;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Stateless 50/50 assignment; callers tag spans with the key and the returned variant. */
@Service
public class ObsExperimentService {

    private ObsExperimentStore store; // null in tests / when experiments are off

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStore(ObsExperimentStore store) {
        this.store = store;
    }

    public ObsExperimentConfig config() {
        return store == null ? ObsExperimentConfig.disabled()
                : store.config().orElseGet(ObsExperimentConfig::disabled);
    }

    public ObsExperimentConfig update(ObsExperimentConfig config) {
        if (store != null) {
            store.saveConfig(config);
        }
        return config;
    }

    public String assign(String key, String unit) {
        int hash = Objects.hash(key, unit);
        hash ^= hash >>> 16;
        return Math.floorMod(hash, 2) == 0 ? "a" : "b";
    }

    /** Each variant needs this many runs before the difference between them means anything. */
    static final int MIN_RUNS = 10;
    /** A cost difference smaller than this share is noise, not a result. */
    static final double MEANINGFUL = 0.10;
    /** The cheaper variant must not be more than this many points worse at finishing. */
    static final double QUALITY_MARGIN = 0.10;

    /**
     * What the cohorts say, per experiment. A cheap variant that fails more than the other is a quality risk, not a
     * win; too few runs on either side is no verdict at all. This decides nothing by itself.
     */
    public java.util.List<com.superagent.api.observability.ObsExperimentVerdictDto> verdicts(
            java.util.List<com.superagent.api.observability.ObsExperimentRowDto> rows) {
        java.util.Map<String, java.util.Map<String, com.superagent.api.observability.ObsExperimentRowDto>> byKey =
                new java.util.LinkedHashMap<>();
        for (var row : rows) {
            byKey.computeIfAbsent(row.experiment(), k -> new java.util.LinkedHashMap<>()).put(row.variant(), row);
        }
        java.util.List<com.superagent.api.observability.ObsExperimentVerdictDto> out = new java.util.ArrayList<>();
        byKey.forEach((key, variants) -> out.add(verdict(key, variants.get("a"), variants.get("b"))));
        return out;
    }

    private static com.superagent.api.observability.ObsExperimentVerdictDto verdict(String key,
            com.superagent.api.observability.ObsExperimentRowDto a,
            com.superagent.api.observability.ObsExperimentRowDto b) {
        int aRuns = a == null ? 0 : a.runs();
        int bRuns = b == null ? 0 : b.runs();
        double aPer = perSuccess(a);
        double bPer = perSuccess(b);
        double aErr = a == null ? 0 : a.errorRate();
        double bErr = b == null ? 0 : b.errorRate();
        java.util.List<String> reasons = new java.util.ArrayList<>();
        String verdict;
        String winnerVariant = null;
        String winnerModel = null;
        if (aRuns < MIN_RUNS || bRuns < MIN_RUNS) {
            verdict = "INSUFFICIENT";
            reasons.add("THIN_SAMPLES");
        } else {
            boolean aCheaper = aPer < bPer;
            double cheaper = Math.min(aPer, bPer);
            double dearer = Math.max(aPer, bPer);
            if (dearer > 0 && (dearer - cheaper) / dearer < MEANINGFUL) {
                verdict = "TIE";
                reasons.add("SAME_COST");
            } else {
                String variant = aCheaper ? "a" : "b";
                double winErr = aCheaper ? aErr : bErr;
                double loseErr = aCheaper ? bErr : aErr;
                winnerVariant = variant;
                winnerModel = aCheaper ? a == null ? null : a.model() : b == null ? null : b.model();
                if (winErr > loseErr + QUALITY_MARGIN) {
                    verdict = "QUALITY_RISK";
                    reasons.add("QUALITY_REGRESSION");
                } else {
                    verdict = aCheaper ? "A_WINS" : "B_WINS";
                    reasons.add("CHEAPER");
                }
            }
        }
        return new com.superagent.api.observability.ObsExperimentVerdictDto(key, verdict,
                a == null ? null : a.model(), b == null ? null : b.model(), aRuns, bRuns, aPer, bPer, aErr, bErr,
                winnerVariant, winnerModel, reasons);
    }

    /** A run that never succeeded has no per-success cost: it is all cost, spread over one run so it cannot win. */
    private static double perSuccess(com.superagent.api.observability.ObsExperimentRowDto row) {
        if (row == null) {
            return Double.MAX_VALUE;
        }
        return row.done() == 0 ? row.costUsd() : row.costUsd() / row.done();
    }
}
