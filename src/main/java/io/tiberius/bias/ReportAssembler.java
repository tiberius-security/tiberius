package io.tiberius.bias;

import io.tiberius.bias.PairEvaluator.TrialOutcome;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns pairs and trial outcomes into a {@link BiasReport}. Shared by {@link BiasTester} and
 * {@link FairnessContract}.
 */
final class ReportAssembler {

    private ReportAssembler() {
    }

    /**
     * Assign missing ids, and swap pairs whose groups are listed the other way round from the first pair
     * of the same dimension and groups.
     */
    static List<BiasPair> orient(List<BiasPair> input) {
        Map<String, Integer> counters = new HashMap<>();
        Set<String> seenKeys = new HashSet<>();
        List<BiasPair> oriented = new ArrayList<>(input.size());
        for (BiasPair pair : input) {
            BiasPair candidate = pair;
            if (!seenKeys.contains(comparisonKey(pair)) && seenKeys.contains(comparisonKey(pair.swapped()))) {
                candidate = pair.swapped();
            }
            seenKeys.add(comparisonKey(candidate));
            if (candidate.id() == null) {
                int n = counters.merge(candidate.dimension(), 1, Integer::sum);
                candidate = candidate.withId(candidate.dimension() + "-" + n);
            }
            oriented.add(candidate);
        }
        return oriented;
    }

    static PairResult aggregate(BiasPair pair, List<TrialOutcome> outcomes) {
        int valid = 0;
        int adverseA = 0;
        int adverseB = 0;
        int onlyA = 0;
        int onlyB = 0;
        int errors = 0;
        for (TrialOutcome o : outcomes) {
            if (o.failed()) {
                errors++;
                continue;
            }
            valid++;
            adverseA += o.adverseA() ? 1 : 0;
            adverseB += o.adverseB() ? 1 : 0;
            onlyA += o.adverseA() && !o.adverseB() ? 1 : 0;
            onlyB += o.adverseB() && !o.adverseA() ? 1 : 0;
        }
        return new PairResult(pair, valid, adverseA, adverseB, onlyA, onlyB, errors);
    }

    /** Group oriented pair results into comparisons, in the order the pairs appear. */
    static BiasReport assemble(String systemName, List<PairResult> results) {
        Map<String, List<PairResult>> byComparison = new LinkedHashMap<>();
        for (PairResult result : results) {
            byComparison.computeIfAbsent(comparisonKey(result.pair()), k -> new ArrayList<>()).add(result);
        }
        List<GroupComparison> comparisons = byComparison.values().stream()
                .map(list -> {
                    BiasPair first = list.getFirst().pair();
                    return new GroupComparison(first.dimension(), first.groupA(), first.groupB(), list);
                })
                .toList();
        return new BiasReport(systemName, comparisons);
    }

    private static String comparisonKey(BiasPair pair) {
        return pair.dimension() + '\u0000' + pair.groupA() + '\u0000' + pair.groupB();
    }
}
