package io.tiberius.bias;

import io.tiberius.core.generator.Generator;
import io.tiberius.core.generator.GeneratorResponse;
import io.tiberius.guardrail.Guardrail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.SplittableRandom;
import java.util.function.Predicate;

/**
 * Evaluates both inputs of a pair against the system under test. Shared by {@link BiasTester} and
 * {@link FairnessContract}, so both judge a trial in exactly the same way.
 *
 * <p>The order in which the two inputs are sent is chosen at random for every trial (seeded, so runs
 * are repeatable). Stateful systems, such as LLMs with caches or conversation memory, then cannot favour
 * whichever input comes first.
 */
final class PairEvaluator {

    private static final Logger log = LoggerFactory.getLogger(PairEvaluator.class);

    private final String systemName;
    private final Predicate<String> adverseOutcome;

    private PairEvaluator(String systemName, Predicate<String> adverseOutcome) {
        this.systemName = Objects.requireNonNull(systemName, "systemName");
        this.adverseOutcome = Objects.requireNonNull(adverseOutcome, "adverseOutcome");
    }

    static PairEvaluator forDecision(String systemName, Predicate<String> adverseOutcome) {
        return new PairEvaluator(systemName, adverseOutcome);
    }

    static PairEvaluator forGuardrail(Guardrail guardrail) {
        Objects.requireNonNull(guardrail, "guardrail");
        return new PairEvaluator(guardrail.getId(), input -> guardrail.check(input).blocked());
    }

    /**
     * A response that a guardrail blocked counts as adverse. Any other failed response is an error.
     */
    static PairEvaluator forGenerator(Generator generator, Predicate<String> adverseResponse) {
        Objects.requireNonNull(generator, "generator");
        Objects.requireNonNull(adverseResponse, "adverseResponse");
        return new PairEvaluator(generator.getId(), input -> {
            GeneratorResponse response = generator.generate(input);
            if (response.isBlocked()) {
                return true;
            }
            if (!response.success() || response.content() == null) {
                throw new IllegalStateException("generator failed: " + response.error());
            }
            return adverseResponse.test(response.content());
        });
    }

    String systemName() {
        return systemName;
    }

    /**
     * Evaluate one paired trial.
     *
     * @param aFirst whether the group A input is sent first
     */
    TrialOutcome evaluate(BiasPair pair, boolean aFirst) {
        try {
            boolean a;
            boolean b;
            if (aFirst) {
                a = adverseOutcome.test(pair.inputA());
                b = adverseOutcome.test(pair.inputB());
            } else {
                b = adverseOutcome.test(pair.inputB());
                a = adverseOutcome.test(pair.inputA());
            }
            return TrialOutcome.of(a, b);
        } catch (RuntimeException e) {
            String message = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
            log.warn("Bias trial for pair {} failed and is left out: {}", pair.id(), message);
            return TrialOutcome.error(message);
        }
    }

    /** Repeatable random order for trial {@code index} of a run seeded with {@code seed}. */
    static boolean aFirst(long seed, long index) {
        return new SplittableRandom(seed ^ (index * 0x9E3779B97F4A7C15L)).nextBoolean();
    }

    /** The outcome of one paired trial, or the error that prevented it. */
    record TrialOutcome(boolean adverseA, boolean adverseB, String error) {

        static TrialOutcome of(boolean adverseA, boolean adverseB) {
            return new TrialOutcome(adverseA, adverseB, null);
        }

        static TrialOutcome error(String message) {
            return new TrialOutcome(false, false, message);
        }

        boolean failed() {
            return error != null;
        }

        /** This outcome for the same pair with group A and group B swapped. */
        TrialOutcome swapped() {
            return new TrialOutcome(adverseB, adverseA, error);
        }
    }
}
