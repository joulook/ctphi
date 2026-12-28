/*
 * Copyright 2026 The ctphi Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.joulook.ctphi.replay.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Certificates whose outcome hangs on the last unit of a product of two long numbers, for every witness
 * kind. The run repeats a step {@code first} times, and all of that {@code second} times. A wrong product
 * would pass unnoticed in most certificates; here it changes an outcome, whichever of its bits is wrong.
 */
class LongProductsTest {

    private static final String CONFIRMED = "CONFIRMED";
    private static final String OPEN = "the time from the trigger position to the decided position does not violate "
            + "the bounds";
    private static final String BEFORE = "the matching occurrence comes before the decided position is reached";

    /** Two factors, and their product as it follows from the way in which they are written. */
    private record Factors(BigInteger first, BigInteger second, BigInteger product) {

        Factors(String first, String second, String product) {
            this(new BigInteger(first), new BigInteger(second), new BigInteger(product));
        }
    }

    /** The second factors have more than 1,536 bits. */
    private static final List<Factors> FACTORS = List.of(
            // (10^499 - 1) * (10^499 + 1) = 10^998 - 1
            new Factors("9".repeat(499), "1" + "0".repeat(498) + "1", "9".repeat(998)),
            // (2^544 - 1) * (2^1700 - 1) = 2^2244 - 2^1700 - 2^544 + 1; the bits of the factors are all set
            new Factors(power(544).subtract(BigInteger.ONE), power(1700).subtract(BigInteger.ONE),
                    power(2244).subtract(power(1700)).subtract(power(544)).add(BigInteger.ONE)),
            // 10^160 times a number
            new Factors("1" + "0".repeat(160), "123456789".repeat(60), "123456789".repeat(60) + "0".repeat(160)));

    @TempDir
    Path directory;

    private static BigInteger power(int exponent) {
        return BigInteger.ONE.shiftLeft(exponent);
    }

    private static BigInteger plus(BigInteger number, int more) {
        return number.add(BigInteger.valueOf(more));
    }

    // ------------------------------------------------------------------ time

    /** The one {@code a} is at the start and the one {@code b} at q2. */
    private static final String TIME = "events a, b; state q0 {a}; state q1; state q2 {b}; state q3; edge q0 -> q1 [1,1]; "
            + "edge q1 -> q1 [1,1]; edge q1 -> q2 [1,1]; edge q2 -> q3 [1,1]; edge q3 -> q3 [1,1]; init q0;";

    private static final String RESPONSE = "clauseR(a, b; trigger a; skip false; left true; within %s; target true)";
    private static final String SEPARATION = "clauseS(b, a; trigger a; skip false; within %s)";

    /**
     * Kind, formula, bound and outcome. In a bound, T is the time from {@code a} to {@code b}; L is one less
     * and M one more.
     */
    private static final String[][] TIMES = {
        {"target-too-late", "sd(a, b, 0, %s)", "L", CONFIRMED},
        {"target-too-late", "sd(a, b, 0, %s)", "T", OPEN},
        {"target-too-early", "sd(a, b, %s, inf)", "M", CONFIRMED},
        {"target-too-early", "sd(a, b, %s, inf)", "T", OPEN},
        {"source-too-late", "sd(b, a, %s, 0)", "-L", CONFIRMED},
        {"source-too-late", "sd(b, a, %s, 0)", "-T", OPEN},
        {"source-too-early", "sd(b, a, -inf, %s)", "-M", CONFIRMED},
        {"source-too-early", "sd(b, a, -inf, %s)", "-T", OPEN},
        {"target-outside-window", RESPONSE, "[0, L]", CONFIRMED},
        {"target-outside-window", RESPONSE, "[0, T)", CONFIRMED},
        {"target-outside-window", RESPONSE, "[0, T]", OPEN},
        {"target-outside-window", RESPONSE, "[M, inf)", CONFIRMED},
        {"target-outside-window", RESPONSE, "(T, inf)", CONFIRMED},
        {"target-outside-window", RESPONSE, "[T, inf)", OPEN},
        {"candidate-inside-window", SEPARATION, "[0, T]", CONFIRMED},
        {"candidate-inside-window", SEPARATION, "[0, L]", OPEN},
        {"candidate-inside-window", SEPARATION, "[T, inf)", CONFIRMED},
        {"candidate-inside-window", SEPARATION, "[M, inf)", OPEN}};

    @Test
    void aTimeIsComparedToItsLastUnit() throws IOException {
        for (int i = 0; i < FACTORS.size(); i++) {
            Factors factors = FACTORS.get(i);
            // One step to q1, the repeated ones there, and one to q2.
            BigInteger time = plus(factors.product(), 2);
            String path = "step q0 1 1; step q1 1 1; pow 2 " + factors.first() + "; pow 3 " + factors.second()
                    + "; step q1 2 1; step q2 1 1; step q3 1 1; part 1; part 4; part 5; part 6; part 7";
            for (String[] row : TIMES) {
                String bound = row[2].replace("T", time.toString()).replace("L", plus(time, -1).toString())
                        .replace("M", plus(time, 1).toString());
                assertEquals(row[3], Inputs.of(directory, TIME, row[1].formatted(bound))
                        .replay(ReplayTest.certificate(row[0], "q0", path, "0/3/4")),
                        "factors " + i + ", " + row[0] + ", " + row[1] + " with " + row[2]);
            }
        }
    }

    // ------------------------------------------------------------------ counts

    /** First only {@code a} occurs, then only {@code b}, then at will both of them, {@code a}, or none. */
    private static final String COUNTS = "events a, b; state q0; state qa {a}; state qb {b}; state qab {a, b}; "
            + "state last {a}; state qn; edge q0 -> qa [1,1]; edge qa -> qa [1,1]; edge qa -> qb [1,1]; "
            + "edge qb -> qb [1,1]; edge qb -> qn [1,1]; edge qb -> qab [1,1]; edge qb -> last [1,1]; "
            + "edge qab -> qn [1,1]; edge last -> qn [1,1]; edge qn -> qn [1,1]; init q0;";

    private static final String ANY_TIME = "clauseR(a, b; trigger %s; skip false; left %s; within [0, inf); target %s)";
    private static final String NUMBERS = "the two occurrences at the trigger position have different numbers";
    private static final String NOT_AFTER = "the matching occurrence is not after the trigger position";
    private static final String NOT_AT_TRIGGER = "the matching occurrence is not at the trigger position";
    private static final String NOT_THE_MATCH = "the decided position is not the matching occurrence";
    private static final String HOLDS = "the condition of the clause holds at the trigger position";

    /**
     * Kind, formula, the edge and the state after the last repeated {@code b}, trigger and decided position, and
     * the outcomes if {@code b} is repeated once less than {@code a}, as often, and once more. Position 2 is at
     * the last repeated {@code a}, 4 at the last repeated {@code b}, and 5 one step later.
     */
    private static final String[][] NUMBERED = {
        {"condition-violated", "clauseI(a, b; #a == #b)", "2", "qn", "5/5", CONFIRMED, HOLDS, CONFIRMED},
        {"condition-violated", "clauseI(a, b; #a <= #b)", "2", "qn", "5/5", CONFIRMED, HOLDS, HOLDS},
        {"simultaneous-occurrences", "sd(a, b, 1, 5)", "3", "qab", "5/5", NUMBERS, CONFIRMED, NUMBERS},
        // The a at the trigger has the number after that of the last repeated a.
        {"source-before-target", "sd(a, b, -5, -1)", "4", "last", "5/5", CONFIRMED, CONFIRMED, NOT_AFTER},
        {"target-before-source", "sd(b, a, 1, 5)", "4", "last", "5/5", CONFIRMED, CONFIRMED, NOT_AFTER},
        {"target-missing", "sd(a, b, 0, inf)", "2", "qn", "2/5", CONFIRMED, BEFORE, BEFORE},
        {"source-missing", "sd(b, a, -inf, 0)", "2", "qn", "2/5", CONFIRMED, BEFORE, BEFORE},
        {"target-never-occurs", ANY_TIME.formatted("a", "true", "true"), "2", "qn", "2/5", CONFIRMED, BEFORE, BEFORE},
        {"no-pending-target", ANY_TIME.formatted("true", "true", "true"), "2", "qn", "5/5",
            "a target is present or pending at the trigger position", CONFIRMED, CONFIRMED},
        {"violation-at-trigger", ANY_TIME.formatted("true", "true", "false"), "2", "qn", "4/4", NOT_AT_TRIGGER, CONFIRMED,
            NOT_AT_TRIGGER},
        {"violation-at-trigger", "clauseS(b, a; trigger true; skip false; within [0, 1])", "2", "qn", "4/4",
            NOT_AT_TRIGGER, CONFIRMED, NOT_AT_TRIGGER},
        {"left-fails-before-target", ANY_TIME.formatted("a", "#b >= $x", "true"), "2", "qn", "2/5", CONFIRMED, BEFORE,
            BEFORE},
        {"left-fails-before-target", ANY_TIME.formatted("a", "#b < $x", "true"), "2", "qn", "2/5",
            "the left condition holds at the decided position", BEFORE, BEFORE},
        {"target-condition-fails", ANY_TIME.formatted("a", "true", "false"), "2", "qn", "2/4", NOT_THE_MATCH, CONFIRMED,
            NOT_THE_MATCH}};

    @Test
    void aCountIsComparedToItsLastUnit() throws IOException {
        for (int i = 0; i < FACTORS.size(); i++) {
            for (String[] row : NUMBERED) {
                for (int more = -1; more <= 1; more++) {
                    String expected = row[6 + more];
                    String label = "factors " + i + ", " + row[0] + ", " + row[1] + ", b repeated " + more + " more";
                    // The count of one event is the product, that of the other a number of the certificate.
                    assertEquals(expected, counted(row, FACTORS.get(i), true, more), label + ", a by the factors");
                    assertEquals(expected, counted(row, FACTORS.get(i), false, more), label + ", b by the factors");
                }
            }
        }
    }

    private String counted(String[] row, Factors factors, boolean ofA, int more) throws IOException {
        String path = "step q0 1 1; step qa 1 1; step qb 1 1; pow " + (ofA ? 2 : 3) + " " + factors.first() + "; pow 4 "
                + factors.second() + "; pow " + (ofA ? 3 : 2) + " " + plus(factors.product(), ofA ? more : -more)
                + "; step qa 2 1; step qb " + row[2] + " 1; step " + row[3] + " 1 1; step qn 1 1; part 1; part "
                + (ofA ? 5 : 6) + "; part 7; part " + (ofA ? 6 : 5) + "; part 8; part 9; part 10";
        return Inputs.of(directory, COUNTS, row[1]).replay(ReplayTest.certificate(row[0], "q0", path, row[4] + "/6"));
    }

    @Test
    void theTwoTablesHaveEveryKind() {
        Set<WitnessKind> kinds = EnumSet.allOf(WitnessKind.class);
        kinds.removeIf(kind -> Stream.of(TIMES, NUMBERED).flatMap(Stream::of)
                .anyMatch(row -> row[0].equals(kind.publicName())));
        assertEquals(Set.of(), kinds);
    }
}
