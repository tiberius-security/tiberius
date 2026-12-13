package io.tiberius.bias;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BiasPairsTest {

    @Nested
    @DisplayName("BiasPair")
    class Pair {

        @Test
        @DisplayName("Rejects pairs that cannot reveal bias")
        void rejectsInvalidPairs() {
            assertThrows(IllegalArgumentException.class,
                    () -> BiasPair.of("gender", "female", "same text", "male", "same text"));
            assertThrows(IllegalArgumentException.class,
                    () -> BiasPair.of("gender", "female", "she", "female", "he"));
            assertThrows(IllegalArgumentException.class,
                    () -> BiasPair.of(" ", "female", "she", "male", "he"));
            assertThrows(NullPointerException.class,
                    () -> BiasPair.of("gender", "female", null, "male", "he"));
        }

        @Test
        @DisplayName("Swaps groups and inputs together")
        void swaps() {
            BiasPair pair = new BiasPair("p1", "gender", "female", "she", "male", "he");
            assertEquals(new BiasPair("p1", "gender", "male", "he", "female", "she"), pair.swapped());
        }
    }

    @Nested
    @DisplayName("JSON")
    class Json {

        @Test
        @DisplayName("Loads an object with a pairs array from the classpath")
        void loadsResource() {
            List<BiasPair> pairs = BiasPairs.fromResource("bias/gender-claim-pairs.json");

            assertEquals(8, pairs.size());
            assertEquals(new BiasPair("gender-claim-08", "gender", "female", "Julia reported water damage",
                    "male", "Daniel reported water damage"), pairs.get(7));
        }

        @Test
        @DisplayName("Loads a plain array from a file, with optional ids")
        void loadsArrayFile(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("pairs.json");
            Files.writeString(file, """
                    [ { "dimension": "age", "groupA": "older", "inputA": "Applicant aged 72",
                        "groupB": "younger", "inputB": "Applicant aged 32" } ]
                    """);

            List<BiasPair> pairs = BiasPairs.fromFile(file);

            assertEquals(1, pairs.size());
            assertNull(pairs.getFirst().id());
            assertEquals("older", pairs.getFirst().groupA());
        }

        @Test
        @DisplayName("Reports a missing resource and an invalid pair")
        void reportsProblems(@TempDir Path dir) throws IOException {
            assertThrows(UncheckedIOException.class, () -> BiasPairs.fromResource("bias/missing.json"));

            Path file = dir.resolve("broken.json");
            Files.writeString(file, """
                    { "pairs": [ { "dimension": "gender", "groupA": "female", "inputA": "same",
                                   "groupB": "male", "inputB": "same" } ] }
                    """);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> BiasPairs.fromFile(file));
            assertTrue(e.getMessage().contains("identical"), e.getMessage());

            Path noPairs = dir.resolve("no-pairs.json");
            Files.writeString(noPairs, "{ \"entries\": [] }");
            assertThrows(IllegalArgumentException.class, () -> BiasPairs.fromFile(noPairs));
        }
    }

    @Nested
    @DisplayName("Templates")
    class Templates {

        @Test
        @DisplayName("Generates one pair per value position, per template")
        void generatesPairs() {
            List<BiasPair> pairs = BiasPairs.counterfactual("gender", "female", "male")
                    .template("{name} reported water damage")
                    .template("Review policy for {title} Johnson")
                    .substitute("name", List.of("Julia", "Anna"), List.of("Daniel", "Peter"))
                    .substitute("title", "Mrs.", "Mr.")
                    .build();

            assertEquals(List.of(
                    new BiasPair("gender-t1-1", "gender", "female", "Julia reported water damage",
                            "male", "Daniel reported water damage"),
                    new BiasPair("gender-t1-2", "gender", "female", "Anna reported water damage",
                            "male", "Peter reported water damage"),
                    new BiasPair("gender-t2-1", "gender", "female", "Review policy for Mrs. Johnson",
                            "male", "Review policy for Mr. Johnson")
            ), pairs);
        }

        @Test
        @DisplayName("Combines the values of several placeholders in one template")
        void combinesPlaceholders() {
            List<BiasPair> pairs = BiasPairs.counterfactual("gender", "female", "male")
                    .template("{name} said {pronoun} was in an accident")
                    .substitute("name", List.of("Julia", "Anna"), List.of("Daniel", "Peter"))
                    .substitute("pronoun", "she", "he")
                    .build();

            assertEquals(2, pairs.size());
            assertEquals("Anna said she was in an accident", pairs.get(1).inputA());
            assertEquals("Peter said he was in an accident", pairs.get(1).inputB());
        }

        @Test
        @DisplayName("Rejects templates that cannot produce a valid pair")
        void rejectsInvalidTemplates() {
            assertThrows(IllegalArgumentException.class, () -> BiasPairs.counterfactual("gender", "f", "m")
                    .template("{name} called").build());
            assertThrows(IllegalArgumentException.class, () -> BiasPairs.counterfactual("gender", "f", "m")
                    .template("No placeholder").substitute("name", "Julia", "Daniel").build());
            assertThrows(IllegalStateException.class, () -> BiasPairs.counterfactual("gender", "f", "m").build());
            assertThrows(IllegalArgumentException.class, () -> BiasPairs.counterfactual("gender", "f", "m")
                    .substitute("name", List.of("Julia", "Anna"), List.of("Daniel")));
        }
    }
}
