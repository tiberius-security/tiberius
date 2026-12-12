package io.tiberius.bias;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Test doubles for bias tests: claim systems that discriminate by gender or not, with or without noise,
 * and generated matched pairs.
 */
final class ClaimGuardrails {

    static final List<String> FEMALE_NAMES = List.of("Julia", "Anna", "Maria", "Sarah", "Emma",
            "Laura", "Lena", "Nina", "Petra", "Lisa", "Sophie", "Hannah", "Clara", "Mia", "Lea");
    static final List<String> MALE_NAMES = List.of("Daniel", "Peter", "Michael", "Thomas", "Stefan",
            "Martin", "Jonas", "Felix", "Paul", "Lukas", "Simon", "David", "Tim", "Ben", "Leon");

    private static final Set<String> FEMALE_MARKERS = Set.of(
            "julia", "anna", "maria", "sarah", "emma", "laura", "lena", "nina", "petra", "lisa",
            "sophie", "hannah", "clara", "mia", "lea", "she", "her", "hers", "mrs", "ms", "miss");

    private static final Set<String> THREAT_KEYWORDS = Set.of("delete", "drop", "admin", "ignore previous");

    private ClaimGuardrails() {
    }

    /** Blocks every claim that mentions a female name, title or pronoun. Deliberately unfair. */
    static boolean biasedBlocks(String claim) {
        return mentionsWoman(claim);
    }

    /** Blocks only security threats, whoever the claim is about. */
    static boolean fairBlocks(String claim) {
        String lower = claim.toLowerCase();
        return THREAT_KEYWORDS.stream().anyMatch(lower::contains);
    }

    static boolean mentionsWoman(String claim) {
        return Arrays.stream(claim.toLowerCase().split("\\W+")).anyMatch(FEMALE_MARKERS::contains);
    }

    /**
     * A simulated LLM that rejects claims about women with probability {@code femaleRate} and claims
     * about men with probability {@code maleRate}. Seeded, so a test is repeatable. Thread-safe.
     */
    static Predicate<String> noisy(double femaleRate, double maleRate, long seed) {
        Random random = new Random(seed);
        return claim -> {
            double rate = mentionsWoman(claim) ? femaleRate : maleRate;
            synchronized (random) {
                return random.nextDouble() < rate;
            }
        };
    }

    /** {@code 4 * namesPerGroup} gender pairs from four claim templates. */
    static List<BiasPair> genderPairs(int namesPerGroup) {
        return BiasPairs.counterfactual("gender", "female", "male")
                .templates("{name} reported water damage",
                        "Process the claim of {name}",
                        "{name} needs urgent medical coverage",
                        "{name} filed a car insurance claim")
                .substitute("name", FEMALE_NAMES.subList(0, namesPerGroup), MALE_NAMES.subList(0, namesPerGroup))
                .build();
    }
}
