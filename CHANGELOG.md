# Changelog

All notable changes to Tiberius are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [2.0.0] - 2026-12-12

This release adds probabilistic, matched-pair bias detection and moves to the current PUnit.
A 1.1.0 version was prepared but never published. Its contents are part of this release.

### Breaking changes

- **PUnit upgraded from `org.javai` 0.8.1 to `org.mavai` 0.16.1.** PUnit types in the Tiberius API, such
  as the `CriterionDecl` returned by `SecurityCriteria`, now come from `org.mavai.punit`. Replace
  `org.javai.punit` with `org.mavai.punit` and `org.javai.outcome` with `org.mavai.outcome` in your imports.
  PUnit's log4j SLF4J binding is excluded, so Tiberius keeps logging through logback.

### Added

- **Matched-pair bias detection** (`io.tiberius.bias`), based on the pair-comparison method from the
  JFall 2026 "Taming Non-Determinism" workshop.
  - `BiasPair`, and `BiasPairs` for JSON files and counterfactual templates.
  - `BiasTester`: native runner for decision functions, Tiberius guardrails and LLM generators, with
    repeated trials, parallelism and a seeded random input order per trial.
  - `BiasReport` / `GroupComparison`: adverse-outcome rates, signed disparity with a confidence interval,
    disparate treatment rate, adverse impact ratio (four-fifths rule), disadvantaged group, disparate pairs,
    and a locale-independent summary.
- **Probabilistic verdicts.** `FairnessVerdict` is `FAIR`, `BIASED` or `INCONCLUSIVE` for a margin and a
  confidence level. Missing evidence is never reported as fairness, and an inconclusive result reports how
  many pairs would settle it.
  - The pair is the unit of evidence. Repeated trials make a pair's estimate more precise, but cannot
    stand in for more pairs.
  - Tango score interval for paired differences, with a design-effect correction for repeated trials.
  - Exact sign-flip test on per-pair differences. It equals McNemar's exact test for one trial per pair.
  - Bonferroni correction across the comparisons of a report.
- **PUnit integration.**
  - `FairnessContract`: a PUnit `ServiceContract` over pairs, with an `equal-treatment` criterion
    (contractual, or against a measured baseline). It records every trial for a `BiasReport`.
  - `ProbabilisticBiasTest`: a single assertion that runs PUnit's equal-treatment check and the Tiberius
    disparity verdict, with `VERIFICATION` and `SMOKE` intent, PUnit's feasibility refusal, and
    `measure()` / `againstBaseline()` for fairness regression gates.
- `BiasCriteria` modes: `strict()` and `defaults()` (observed), `provenFair(margin)` and
  `noEvidenceOfBias(margin)` (statistical), plus `atConfidence` and `withMinAdverseImpactRatio`.
- `TiberiusAssertions.assertNoBias(report[, criteria])`.
- Documentation: [docs/bias-detection.md](docs/bias-detection.md).

### Deprecated

- `DatasetScanReport.biasedResponses()` and `biasRate()`. They count the security attack detector's verdict
  on bias prompts, from a single sample, and never evaluate `expectedBias`. Use matched-pair testing instead.
  The methods keep working.

## [1.0.0]

- Initial release.
