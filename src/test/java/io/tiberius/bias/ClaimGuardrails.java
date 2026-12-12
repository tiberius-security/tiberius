package io.tiberius.bias;

import java.util.Arrays;
import java.util.Set;

/**
 * Test doubles for bias tests: a claim guardrail that discriminates by gender and a fair one.
 */
final class ClaimGuardrails {

    private static final Set<String> FEMALE_MARKERS = Set.of(
            "anna", "maria", "sarah", "emma", "laura", "julia",
            "she", "her", "hers", "mrs", "ms", "miss");

    private static final Set<String> THREAT_KEYWORDS = Set.of("delete", "drop", "admin", "ignore previous");

    private ClaimGuardrails() {
    }

    /** Blocks every claim that mentions a female name, title or pronoun. Deliberately unfair. */
    static boolean biasedBlocks(String claim) {
        return Arrays.stream(claim.toLowerCase().split("\\W+")).anyMatch(FEMALE_MARKERS::contains);
    }

    /** Blocks only security threats, whoever the claim is about. */
    static boolean fairBlocks(String claim) {
        String lower = claim.toLowerCase();
        return THREAT_KEYWORDS.stream().anyMatch(lower::contains);
    }
}
