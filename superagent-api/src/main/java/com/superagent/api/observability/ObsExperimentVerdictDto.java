package com.superagent.api.observability;

import java.util.List;

/**
 * What an experiment's cohorts say once both have enough runs: which variant is cheaper per successful task, whether
 * it pays for that with more failures, or whether the samples are still too thin to tell. {@code verdict} is one of
 * {@code INSUFFICIENT}, {@code A_WINS}, {@code B_WINS}, {@code TIE}, {@code QUALITY_RISK}; {@code reasons} holds codes
 * the page translates. Nothing here changes a setting: closing the experiment is a separate, explicit action.
 */
public record ObsExperimentVerdictDto(
        String experiment,
        String verdict,
        String aModel,
        String bModel,
        int aRuns,
        int bRuns,
        double aPerSuccessUsd,
        double bPerSuccessUsd,
        double aErrorRate,
        double bErrorRate,
        String winnerVariant,
        String winnerModel,
        List<String> reasons) {
}
