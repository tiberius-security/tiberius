package io.tiberius.bias;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.OptionalInt;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BiasStatisticsTest {

    private static final double Z95 = 1.959963984540054;

    @Nested
    @DisplayName("Normal and t quantiles")
    class Quantiles {

        @Test
        void normalQuantileAndCdfAreInverse() {
            assertEquals(Z95, BiasStatistics.normalQuantile(0.975), 1e-8);
            assertEquals(-Z95, BiasStatistics.normalQuantile(0.025), 1e-8);
            assertEquals(0.975, BiasStatistics.normalCdf(Z95), 1e-7);
            assertEquals(0.5, BiasStatistics.normalCdf(0.0), 1e-7);
        }

        @Test
        void studentQuantileMatchesTables() {
            assertEquals(2.228, BiasStatistics.studentQuantile(Z95, 10), 0.005);
            assertEquals(2.042, BiasStatistics.studentQuantile(Z95, 30), 0.005);
        }
    }

    @Nested
    @DisplayName("McNemar and sign-flip tests")
    class SignificanceTests {

        @Test
        @DisplayName("McNemar's exact test matches binomial values")
        void mcNemar() {
            assertEquals(1.0, BiasStatistics.mcNemarExactPValue(0, 0));
            assertEquals(1.0, BiasStatistics.mcNemarExactPValue(4, 4));
            assertEquals(2.0 / 256, BiasStatistics.mcNemarExactPValue(8, 0), 1e-12);
            assertEquals(2.0 * 7 / 64, BiasStatistics.mcNemarExactPValue(5, 1), 1e-12);
            assertThrows(IllegalArgumentException.class, () -> BiasStatistics.mcNemarExactPValue(-1, 2));
        }

        @Test
        @DisplayName("With one trial per pair the sign-flip test equals McNemar's exact test")
        void signFlipEqualsMcNemar() {
            for (int onlyA = 0; onlyA <= 12; onlyA++) {
                for (int onlyB = 0; onlyB <= 12; onlyB++) {
                    double[] d = new double[onlyA + onlyB + 5];   // 5 concordant pairs (0)
                    for (int i = 0; i < onlyA; i++) d[i] = 1;
                    for (int i = onlyA; i < onlyA + onlyB; i++) d[i] = -1;
                    assertEquals(BiasStatistics.mcNemarExactPValue(onlyA, onlyB),
                            BiasStatistics.signFlipPValue(d), 1e-12, onlyA + " vs " + onlyB);
                }
            }
        }

        @Test
        @DisplayName("Exact enumeration and dynamic programming agree, and scaling does not matter")
        void enumerationAgreesWithDynamicProgramming() {
            Random random = new Random(3);
            double[] whole = new double[20];
            for (int i = 0; i < whole.length; i++) {
                whole[i] = random.nextInt(11) - 3;               // whole numbers, mostly positive
            }
            double enumerated = BiasStatistics.signFlipPValue(whole);

            double[] plusOne = java.util.Arrays.copyOf(whole, 21);
            plusOne[20] = 0.0;                                     // zeros are ignored: still enumerated
            assertEquals(enumerated, BiasStatistics.signFlipPValue(plusOne), 1e-12);

            double[] scaled = java.util.Arrays.stream(whole).map(d -> d / 10.0).toArray();
            assertEquals(enumerated, BiasStatistics.signFlipPValue(scaled), 1e-12);

            double[] large = new double[40];
            System.arraycopy(whole, 0, large, 0, 20);
            System.arraycopy(whole, 0, large, 20, 20);             // 40 values: dynamic programming
            double p = BiasStatistics.signFlipPValue(large);
            assertTrue(p < enumerated, "doubling the evidence must lower p: " + p + " vs " + enumerated);
        }
    }

    @Nested
    @DisplayName("Tango score interval")
    class TangoInterval {

        @Test
        @DisplayName("Without discordance the interval keeps a width set by the number of pairs")
        void zeroDiscordance() {
            ConfidenceInterval ci = BiasStatistics.pairedDifferenceInterval(0, 0, 8, 0.95);
            double bound = Z95 * Z95 / (8 + Z95 * Z95);           // analytic bound
            assertEquals(-bound, ci.lower(), 1e-6);
            assertEquals(bound, ci.upper(), 1e-6);
        }

        @Test
        @DisplayName("All discordance against one group gives the analytic lower bound")
        void fullDiscordance() {
            ConfidenceInterval ci = BiasStatistics.pairedDifferenceInterval(8, 0, 8, 0.95);
            double lower = (8 - Z95 * Z95) / (8 + Z95 * Z95);      // solves sqrt(n(1-d)/(1+d)) = z
            assertEquals(lower, ci.lower(), 1e-6);
            assertEquals(1.0, ci.upper(), 1e-9);
            assertTrue(ci.outside(0.10));
        }

        @Test
        @DisplayName("Covers the true difference at about the nominal rate")
        void coverage() {
            Random random = new Random(11);
            int covered = 0;
            int runs = 2000;
            for (int run = 0; run < runs; run++) {
                int onlyA = 0;
                int onlyB = 0;
                for (int i = 0; i < 40; i++) {                     // p(only A) = 0.15, p(only B) = 0.05
                    double u = random.nextDouble();
                    if (u < 0.15) onlyA++;
                    else if (u < 0.20) onlyB++;
                }
                ConfidenceInterval ci = BiasStatistics.pairedDifferenceInterval(onlyA, onlyB, 40, 0.95);
                if (ci.lower() <= 0.10 && 0.10 <= ci.upper()) covered++;
            }
            double coverage = (double) covered / runs;
            assertTrue(coverage > 0.93 && coverage < 0.99, "coverage = " + coverage);
        }

        @Test
        @DisplayName("Repeated trials of the same sentences are not independent evidence")
        void pairIsTheUnitOfEvidence() {
            // 8 pairs, 50 trials each; one pair is always treated differently.
            double[] differences = {1, 0, 0, 0, 0, 0, 0, 0};
            ConfidenceInterval ci = BiasStatistics.disparityInterval(differences, 400, 0.95);
            assertFalse(ci.outside(0.10), "one sentence cannot prove bias against a group: " + ci);
            assertEquals(1.0, BiasStatistics.signFlipPValue(differences));
        }

        @Test
        @DisplayName("Projects how many pairs would settle an inconclusive result")
        void pairsToConclude() {
            // 3.8415 * (1 - 0.1) / 0.1 = 34.6 -> 35 pairs without discordance
            assertEquals(OptionalInt.of(35), BiasStatistics.pairsToConclude(new double[8], 8, 0.10, 0.95));
            // an observed disparity right on the margin never settles
            double[] onMargin = {1, 0, 0, 0, 0, 0, 0, 0, 0, 0};
            assertEquals(OptionalInt.empty(), BiasStatistics.pairsToConclude(onMargin, 10, 0.10, 0.95));
        }

        @Test
        void rejectsInvalidInput() {
            assertThrows(IllegalArgumentException.class, () -> BiasStatistics.pairedDifferenceInterval(5, 6, 10, 0.95));
            assertThrows(IllegalArgumentException.class, () -> BiasStatistics.pairedDifferenceInterval(1, 1, 10, 1.0));
        }
    }
}
