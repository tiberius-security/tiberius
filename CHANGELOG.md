# Changelog

All notable changes to Tiberius are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [1.1.0] - 2026-12-12

### Added

- **Matched-pair bias detection API** (`io.tiberius.bias`). It turns the counterfactual pair-comparison
  method from the JFall 2026 "Taming Non-Determinism" workshop into a reusable API.
  - `BiasPair`: two inputs that differ only in a protected attribute. Pairs that cannot reveal bias are
    rejected when created.
  - `BiasPairs`: load pairs from JSON (`fromResource`, `fromFile`) or generate them from templates with
    group-specific placeholder values (`counterfactual(...)`).
  - `BiasTester`: fluent runner for decision functions (`forDecision`), Tiberius guardrails
    (`forGuardrail`) and LLMs (`forGenerator`). Supports repeated `trials(n)` for non-deterministic
    systems and `parallelism(n)` for slow backends.
  - `BiasReport` and `GroupComparison`: per-dimension adverse-outcome rates, disparity, disparate treatment
    rate, disadvantaged group, the disparate pairs, and a locale-independent printable summary.
  - `BiasStatistics.mcNemarExactPValue`: exact McNemar test for paired binary outcomes.
  - `BiasCriteria`: `defaults()` (10% / 10%), `strict()` (0% / 0%) and `requireSignificance(alpha)`, which
    keeps sampling noise in LLM tests from being reported as bias.
  - `TiberiusAssertions.assertNoBias(report[, criteria])`.
- Documentation: [docs/bias-detection.md](docs/bias-detection.md).

### Changed

- The README and the custom dataset scanning guide explain when to use matched-pair testing and when to
  use the dataset `biasRate()`. The existing dataset bias API is unchanged.

## [1.0.0]

- Initial release.
