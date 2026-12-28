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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests of the checker beyond the committed certificates: sizes, limits, arguments and bounds. */
class ReplayTest {

    private static final String CONFIRMED = "CONFIRMED";
    private static final String OPEN = "the time from the trigger position to the decided position does not violate "
            + "the bounds";

    /** One source {@code a} at time 0 and no {@code b}. */
    private static final String NO_TARGET = "events a, b; state q0 {a}; state q1; edge q0 -> q1 [1,1]; "
            + "edge q1 -> q1 [1,1]; init q0;";

    @TempDir
    Path directory;

    /** A certificate for the check {@code c1}, from the words after the header. */
    static CertificateFile certificate(String kind, String start, String path, String positions) {
        List<String> lines = new ArrayList<>(CertificateText.LINES.subList(0, 6));
        lines.add("witness " + kind);
        lines.add("start " + start);
        int number = 0;
        for (String line : path.split("; ")) {
            lines.add(line.startsWith("part") ? line : "node " + ++number + " " + line);
        }
        String[] marks = positions.split("/");
        lines.addAll(List.of("trigger " + marks[0], "decided " + marks[1], "loop " + marks[2], "end"));
        List<Diagnostic> diagnostics = new ArrayList<>();
        CertificateFile file = CertificateText.read(CertificateText.text(lines), diagnostics);
        assertEquals(List.of(), diagnostics);
        return file;
    }

    private String replay(String graph, String formula, CertificateFile certificate) throws IOException {
        return Inputs.of(directory, graph, formula).replay(certificate);
    }

    // ------------------------------------------------------------------ sizes

    /** Nodes that repeat the step at q1 {@code 2^4000} times, node 2 + 4000 being the last. */
    private static CertificateFile doubled() {
        StringBuilder path = new StringBuilder("step q0 1 1; step q1 1 1");
        for (int node = 3; node <= 4002; node++) {
            path.append("; cat ").append(node - 1).append(' ').append(node - 1);
        }
        return certificate("target-too-late", "q0", path + "; part 1; part 4002; part 2", "0/2/2");
    }

    @Test
    void repetitionsAreNotExpanded() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 1" + "0".repeat(999) + ")");
        String path = "step q0 1 1; step q1 1 1; pow 2 %s; part 1; part 3; part 2";
        // The trigger is at time 0, the decided position at 1 plus the exponent.
        assertEquals(CONFIRMED, inputs.replay(
                certificate("target-too-late", "q0", path.formatted("1" + "0".repeat(999)), "0/2/2")));
        assertEquals(OPEN, inputs.replay(
                certificate("target-too-late", "q0", path.formatted("9".repeat(999)), "0/2/2")));
        assertEquals(CONFIRMED, inputs.replay(
                certificate("target-too-late", "q0", path.formatted("1" + "0".repeat(1000)), "0/2/2")));
        assertEquals(CONFIRMED, inputs.replay(doubled()));
    }

    @Test
    void aMemoryLimitBelowThePeakEndsTheReplay() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile certificate = doubled();
        MemoryFaults plan = MemoryFaults.summing();
        assertTrue(Replay.replay(inputs.graph(), inputs.check("c1"), certificate, plan.budget()).isEmpty());
        long peak = plan.peak();
        // The largest of the 4,000 durations has 4,001 bits, so all together have about a million bytes.
        assertTrue(peak > 1_000_000 && peak < 2_500_000, "peak " + peak);
        Budget enough = new Budget(Budget.NO_LIMIT, peak, Budget.NO_LIMIT, () -> 0);
        assertTrue(Replay.replay(inputs.graph(), inputs.check("c1"), certificate, enough).isEmpty());
        Budget less = new Budget(Budget.NO_LIMIT, peak - 1, Budget.NO_LIMIT, () -> 0);
        LimitExceeded limit = assertThrows(LimitExceeded.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, less));
        assertEquals(LimitExceeded.Kind.MEMORY, limit.kind());
        assertEquals(0, less.accountedMemory());
        assertEquals(0, enough.accountedMemory());
    }

    @Test
    void everyMemoryRequestCanFail() throws IOException {
        Inputs distance = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile late = certificate("target-too-late", "q0",
                "step q0 1 1; step q1 1 1; pow 2 5; cat 1 3; part 4; part 2; part 2", "0/1/2");
        assertEquals(CONFIRMED, distance.replay(late));
        Sweeps.everyRequest(budget -> Replay.replay(distance.graph(), distance.check("c1"), late, budget));
        Inputs clause = Inputs.of(directory, NO_TARGET,
                "clauseR(a, b; trigger a && #a > #b; skip b; left !(#b < $x); within [0, inf); target true)");
        CertificateFile left = certificate("left-fails-before-target", "q0", "step q0 1 1; step q1 1 1; part 1; part 2",
                "0/1/1");
        assertEquals(CONFIRMED, clause.replay(left));
        Sweeps.everyRequest(budget -> Replay.replay(clause.graph(), clause.check("c1"), left, budget));
    }

    @Test
    void theWorkingMemoryIsAccounted() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile certificate = certificate("target-too-late", "q0",
                "step q0 1 1; step q1 1 1; pow 2 5; part 1; part 3; part 2", "0/2/2");
        MemoryFaults plan = MemoryFaults.recording();
        Replay.replay(inputs.graph(), inputs.check("c1"), certificate, plan.budget());
        List<Long> bytes = plan.requests().stream().map(MemoryFaults.Request::bytes).toList();
        // The empty reservation; the tables of two state names and three nodes: 16 + 8, twice 16 + 12
        // and three times 16 + 24. A number of up to 32 bits: 40 + 24. The repetition has three, each
        // of the three parts three, and the elapsed time is one.
        assertEquals(List.of(0L, 24L + 2 * 28 + 3 * 40), bytes.subList(0, 2));
        assertEquals(java.util.Collections.nCopies(3 + 9 + 1, 64L), bytes.subList(2, bytes.size()));
        // At the last request the repetition and the numbers after parts 2 (decided) and 3 are held;
        // the values at the start were never reserved and those after part 1 were given back.
        assertEquals(200 + 9 * 64, plan.accountedBefore(plan.requests().get(bytes.size() - 1)));
    }

    @Test
    void theNumbersAtEachPositionAreAccounted() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile certificate = certificate("target-too-late", "q0",
                "step q0 1 1; step q1 1 1; pow 2 5; cat 1 3; part 4; part 2; part 2", "0/1/2");
        MemoryFaults plan = MemoryFaults.recording();
        Replay.replay(inputs.graph(), inputs.check("c1"), certificate, plan.budget());
        // The tables of two state names and four nodes; at the elapsed time the three numbers of the
        // repetition and of the sequence and those at the decided position, the loop and the end are held.
        List<MemoryFaults.Request> requests = plan.requests();
        assertEquals(24 + 2 * 32 + 3 * 48 + 5 * 3 * 64, plan.accountedBefore(requests.get(requests.size() - 1)));
    }

    @Test
    void theEvaluationOfAFormulaIsAccounted() throws IOException {
        // The trigger has 101 nodes, the skip formula 51.
        Inputs inputs = Inputs.of(directory, NO_TARGET, "clauseS(a, b; trigger " + "!".repeat(100) + "a; skip "
                + "!".repeat(50) + "b; within [0, 1])");
        CertificateFile certificate = certificate("candidate-inside-window", "q0",
                "step q0 1 1; step q1 1 1; part 1; part 2", "0/0/1");
        MemoryFaults plan = MemoryFaults.recording();
        assertEquals("no matching occurrence is pending at the trigger position",
                Replay.replay(inputs.graph(), inputs.check("c1"), certificate, plan.budget()).orElseThrow());
        List<MemoryFaults.Request> requests = plan.requests();
        MemoryFaults.Request trigger = requests.get(requests.size() - 2);
        MemoryFaults.Request skip = requests.get(requests.size() - 1);
        assertEquals(16 + 101, trigger.bytes());
        assertEquals(16 + 51, skip.bytes());
        assertEquals(plan.accountedBefore(trigger), plan.accountedBefore(skip), "the first one is given back");
    }

    @Test
    void theWorkIsCounted() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        // A unit for each node, also for one that no part uses.
        CertificateFile unused = certificate("target-too-late", "q0",
                "step q0 1 1; " + "step q1 1 1; ".repeat(5000) + "part 1; part 2", "0/1/1");
        assertTrue(polls(inputs, unused) >= 1 + 5001 / 1024);
        // A unit for each name of a state in the certificate, all at once.
        StringBuilder names = new StringBuilder("step x 1 1");
        for (int i = 0; i < 5000; i++) {
            names.append("; step x").append(i).append(" 1 1");
        }
        assertEquals(2, polls(inputs, certificate("target-too-late", "q0", names + "; part 1", "0/0/0")));
        // Multiplications by the word: the k-th one has about 104 k and 104 words, for k from 1 to 37, and
        // so about 169 k units.
        StringBuilder nested = new StringBuilder("step q0 1 1; step q1 1 1");
        for (int node = 3; node <= 40; node++) {
            nested.append("; pow ").append(node - 1).append(' ').append("9".repeat(1001));
        }
        CertificateFile powers = certificate("target-too-late", "q0", nested + "; part 1; part 40; part 2", "0/2/2");
        assertTrue(polls(inputs, powers) >= 30, "a poll for each product but the first few");
    }

    private static long polls(Inputs inputs, CertificateFile certificate) {
        return Sweeps.polls(budget -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, budget));
    }

    @Test
    void aLimitOrAnInterruptEndsALongReplay() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile doubled = doubled();
        Sweeps.everyPoll(budget -> Replay.replay(inputs.graph(), inputs.check("c1"), doubled, budget));

        StringBuilder states = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            states.append("state s").append(i).append("; ");
        }
        Inputs many = Inputs.of(directory, NO_TARGET.replace("edge q0", states + "edge q0"), "sd(a, b, 0, 5)");
        CertificateFile small = certificate("target-too-late", "q0", "step q0 1 1; step q1 1 1; part 1; part 2; part 2",
                "0/2/2");
        long polls = Sweeps.everyPoll(budget -> Replay.replay(many.graph(), many.check("c1"), small, budget));
        assertTrue(polls >= 5, "the search for the names of the states is counted: " + polls);

        Inputs formula = Inputs.of(directory, NO_TARGET, "clauseI(a, b; " + "!".repeat(5000) + "a)");
        CertificateFile condition = certificate("condition-violated", "q0", "step q0 1 1; step q1 1 1; part 1; part 2",
                "0/0/1");
        // An even number of negations: the condition holds at q0.
        assertEquals("the condition of the clause holds at the trigger position", formula.replay(condition));
        polls = Sweeps.everyPoll(budget -> Replay.replay(formula.graph(), formula.check("c1"), condition, budget));
        assertTrue(polls >= 9, "both passes over the formula are counted: " + polls);

        StringBuilder parts = new StringBuilder("step q0 1 1; step q1 1 1; part 1");
        parts.append("; part 2".repeat(5000));
        CertificateFile longPath = certificate("target-too-late", "q0", parts.toString(), "0/6/6");
        polls = Sweeps.everyPoll(budget -> Replay.replay(inputs.graph(), inputs.check("c1"), longPath, budget));
        assertTrue(polls >= 4 * 5000 / 1024, "every part and its three sums are counted: " + polls);
    }

    @Test
    void nestedRepetitionsEndAtTheMemoryLimit() throws IOException {
        // Each of the 38 repetitions makes the duration 1001 digits longer.
        StringBuilder path = new StringBuilder("step q0 1 1; step q1 1 1");
        String exponent = "9".repeat(1001);
        for (int node = 3; node <= 40; node++) {
            path.append("; pow ").append(node - 1).append(' ').append(exponent);
        }
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile nested = certificate("target-too-late", "q0", path + "; part 1; part 40; part 2", "0/2/2");
        assertEquals(CONFIRMED, inputs.replay(nested));
        Budget small = new Budget(Budget.NO_LIMIT, 100_000, Budget.NO_LIMIT, () -> 0);
        assertThrows(LimitExceeded.class, () -> Replay.replay(inputs.graph(), inputs.check("c1"), nested, small));
        assertEquals(0, small.accountedMemory());
    }

    // ------------------------------------------------------------------ bounds of edges and windows

    @Test
    void anEdgeAllowsExactlyTheDurationsOfItsInterval() throws IOException {
        String big = "1" + "0".repeat(30);
        String graph = "events a, b; state q0 {a}; state q1; edge q0 -> q1 [3,5]; edge q0 -> q1 [2,inf); edge q0 -> q1 ["
                + big + "," + big + "]; edge q1 -> q1 [1,1]; init q0;";
        String outside = "node 1: a step's duration is outside its edge's interval";
        String[][] expected = {{"1 2", outside}, {"1 3", CONFIRMED}, {"1 5", CONFIRMED}, {"1 6", outside},
            {"1 " + big, outside}, {"2 1", outside}, {"2 2", CONFIRMED}, {"2 " + big, CONFIRMED},
            {"3 " + big, CONFIRMED}, {"3 " + "9".repeat(30), outside}, {"3 1" + "0".repeat(29) + "1", outside},
            {"4 1", "node 1: the source has no edge with this number"},
            {"2147483647 1", "node 1: the source has no edge with this number"}};
        for (String[] row : expected) {
            assertEquals(row[1], replay(graph, "sd(a, b, 0, 1)",
                    certificate("target-too-late", "q0", "step q0 " + row[0] + "; step q1 1 1; part 1; part 2", "0/1/1")),
                    row[0]);
        }
    }

    @Test
    void aWindowContainsExactlyTheTimesBetweenItsBounds() throws IOException {
        String graph = "events e, f; state q0 {e}; state q1 {f}; state q2; edge q0 -> q1 [0,inf); edge q1 -> q2 [1,1]; "
                + "edge q2 -> q2 [1,1]; init q0;";
        // A time outside the window confirms the certificate.
        String[][] outside = {{"[2, 4]", "0 1 5"}, {"(2, 4]", "0 1 2 5"}, {"[2, 4)", "0 1 4 5"}, {"(2, 4)", "0 1 2 4 5"},
            {"[2, inf)", "0 1"}, {"(2, inf)", "0 1 2"}, {"empty", "0 1 2 3 4 5"}};
        for (String[] row : outside) {
            Inputs inputs = Inputs.of(directory, graph,
                    "clauseR(e, f; trigger e; skip false; left true; within " + row[0] + "; target true)");
            StringBuilder confirmed = new StringBuilder();
            for (int time = 0; time <= 5; time++) {
                String outcome = inputs.replay(certificate("target-outside-window", "q0",
                        "step q0 1 " + time + "; step q1 1 1; step q2 1 1; part 1; part 2; part 3", "0/1/2"));
                if (outcome.equals(CONFIRMED)) {
                    confirmed.append(time).append(' ');
                } else {
                    assertEquals(OPEN, outcome);
                }
            }
            assertEquals(row[1], confirmed.toString().trim(), row[0]);
        }
    }

    // ------------------------------------------------------------------ kinds and constraints

    @Test
    void aKindIsRefusedForEveryOtherConstraint() throws IOException {
        List<String> distance = List.of("SIMULTANEOUS_OCCURRENCES", "SOURCE_BEFORE_TARGET", "TARGET_BEFORE_SOURCE",
                "TARGET_TOO_EARLY", "TARGET_TOO_LATE", "TARGET_MISSING", "SOURCE_TOO_EARLY", "SOURCE_TOO_LATE",
                "SOURCE_MISSING");
        List<String> response = List.of("NO_PENDING_TARGET", "VIOLATION_AT_TRIGGER", "LEFT_FAILS_BEFORE_TARGET",
                "TARGET_CONDITION_FAILS", "TARGET_OUTSIDE_WINDOW", "TARGET_NEVER_OCCURS");
        kinds("sd(a, b, 0, 5)", distance);
        kinds("clauseI(a, b; true)", List.of("CONDITION_VIOLATED"));
        kinds("clauseR(a, b; trigger a; skip false; left true; within [0, 1]; target true)", response);
        kinds("clauseS(a, b; trigger a; skip false; within [0, 1])",
                List.of("VIOLATION_AT_TRIGGER", "CANDIDATE_INSIDE_WINDOW"));
    }

    private void kinds(String formula, List<String> expected) throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, formula);
        List<String> admitted = new ArrayList<>();
        for (WitnessKind kind : WitnessKind.values()) {
            String outcome = inputs.replay(certificate(kind.publicName(), "q0",
                    "step q0 1 1; step q1 1 1; part 1; part 2", "0/1/1"));
            if (!outcome.equals("the witness kind does not belong to the constraint of the check")) {
                admitted.add(kind.name());
            }
        }
        assertEquals(expected, admitted, formula);
    }

    @Test
    void theOccurrenceTooLateMayBeAtTheDecidedPosition() throws IOException {
        String graph = "events a, b; state q0 {a}; state q1 {b}; state q2; edge q0 -> q1 [9,9]; edge q1 -> q2 [1,1]; "
                + "edge q2 -> q2 [1,1]; init q0;";
        String path = "step q0 1 9; step q1 1 1; step q2 1 1; part 1; part 2; part 3";
        assertEquals(CONFIRMED, replay(graph, "sd(a, b, 0, 8)", certificate("target-too-late", "q0", path, "0/1/2")));
        assertEquals("the matching occurrence comes before the decided position is reached",
                replay(graph, "sd(a, b, 0, 8)", certificate("target-too-late", "q0", path, "0/2/2")));
        assertEquals("the matching occurrence comes before the decided position is reached",
                replay(graph, "sd(a, b, 0, 8)", certificate("target-missing", "q0", path, "0/1/2")));
        // Without a finite upper bound nothing is too late.
        assertEquals(OPEN, replay(graph, "sd(a, b, 0, inf)", certificate("target-too-late", "q0", path, "0/1/2")));
    }

    @Test
    void onlyTheMatchItselfIsJudged() throws IOException {
        // The match of e at time 0 is f at time 1, inside the window; the next f comes at time 3.
        String graph = "events e, f; state q0 {e}; state q1 {f}; state q2; state q3 {f}; state q4; edge q0 -> q1 [1,1]; "
                + "edge q1 -> q2 [1,1]; edge q2 -> q3 [1,1]; edge q3 -> q4 [1,1]; edge q4 -> q4 [1,1]; init q0;";
        String path = "step q0 1 1; step q1 1 1; step q2 1 1; step q3 1 1; step q4 1 1; part 1; part 2; part 3; "
                + "part 4; part 5";
        String another = "the decided position is not the matching occurrence";
        String response = "clauseR(e, f; trigger e; skip false; left true; within [0, 1]; target true)";
        String[] outcomes = {another, OPEN, another, another, another};
        for (int decided = 0; decided < 5; decided++) {
            assertEquals(outcomes[decided],
                    replay(graph, response, certificate("target-outside-window", "q0", path, "0/" + decided + "/4")));
        }
        // With the events exchanged, the clause S forbids the f at time 1 in its window, and no other.
        String separation = "clauseS(f, e; trigger e; skip false; within [2, inf))";
        for (int decided = 0; decided < 5; decided++) {
            assertEquals(outcomes[decided], replay(graph, separation,
                    certificate("candidate-inside-window", "q0", path, "0/" + decided + "/4")));
        }
        for (int decided = 0; decided < 5; decided++) {
            assertEquals(decided == 1 ? CONFIRMED : another, replay(graph, "sd(e, f, 9, 9)",
                    certificate("target-too-early", "q0", path, "0/" + decided + "/4")));
        }
    }

    // ------------------------------------------------------------------ arguments

    @Test
    void checksItsArguments() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile certificate = certificate("target-too-late", "q0", "step q0 1 1; step q1 1 1; part 1; part 2",
                "0/1/1");
        Budget budget = Budget.unlimited();
        assertEquals("model", assertThrows(NullPointerException.class,
                () -> Replay.replay(null, null, null, null)).getMessage());
        assertEquals("check", assertThrows(NullPointerException.class,
                () -> Replay.replay(inputs.graph(), null, null, null)).getMessage());
        assertEquals("certificate", assertThrows(NullPointerException.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), null, null)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, null)).getMessage());
        CertificateFile failed = CertificateText.read("x", new ArrayList<>());
        assertThrows(IllegalStateException.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), failed, budget));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void refusesAClosedModelOrCertificate() throws IOException {
        Inputs inputs = Inputs.of(directory, NO_TARGET, "sd(a, b, 0, 5)");
        CertificateFile certificate = certificate("target-too-late", "q0", "step q0 1 1; step q1 1 1; pow 2 5; part 1; "
                + "part 3; part 2", "0/2/2");
        assertEquals(CONFIRMED, inputs.replay(certificate));
        Budget budget = Budget.unlimited();
        certificate.close();
        assertEquals("the certificate is closed", assertThrows(IllegalStateException.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, budget)).getMessage());
        inputs.model().close();
        assertEquals("the model is closed", assertThrows(IllegalStateException.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, budget)).getMessage());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void refusesOtherConstraintsAndUndeclaredNames() throws IOException {
        CertificateFile certificate = certificate("target-too-late", "q0", "step q0 1 1; step q1 1 1; part 1; part 2",
                "0/1/1");
        String clause = "clauseR(a, b; trigger %s; skip %s; left %s; within [0, 1]; target %s)";
        String[][] formulas = {
            {"sd(a, b, 0, 5) && sd(b, a, 0, 5)", "a certificate is for one event distance or one clause, not for a "
                    + "combination"},
            {"!sd(a, b, 0, 5)", "a certificate is for one event distance or one clause, not for a combination"},
            {"order(a, b)", "a certificate is for one event distance or one clause, not for order"},
            {"sd(c, b, 0, 5)", "the model has no event 'c'"},
            {"sd(a, " + "c".repeat(40) + ", 0, 5)", "the model has no event '" + "c".repeat(32) + "...'"},
            {"clauseI(a, b; !u)", "the model has no proposition 'u'"},
            {clause.formatted("u", "true", "true", "true"), "the model has no proposition 'u'"},
            {clause.formatted("true", "u", "true", "true"), "the model has no proposition 'u'"},
            {clause.formatted("true", "true", "true", "u"), "the model has no proposition 'u'"},
            {"clauseI(a, b; X@1)", "the model has no proposition 'X@1'"},
            {"clauseS(a, b; trigger u; skip true; within [0, 1])", "the model has no proposition 'u'"},
            {"clauseS(a, b; trigger true; skip u; within [0, 1])", "the model has no proposition 'u'"}};
        for (String[] row : formulas) {
            Inputs inputs = Inputs.of(directory, NO_TARGET, row[0]);
            Budget budget = Budget.unlimited();
            assertEquals(row[1], assertThrows(IllegalArgumentException.class,
                    () -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, budget)).getMessage());
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void aPropositionThatIsNoEventIsRefusedAsAnEvent() throws IOException {
        Inputs inputs = Inputs.of(directory, "events a; props b; state q {a}; edge q -> q [1,1]; init q;",
                "sd(a, b, 0, 5)");
        CertificateFile certificate = certificate("target-too-late", "q", "step q 1 1; part 1", "0/0/0");
        assertThrows(IllegalArgumentException.class,
                () -> Replay.replay(inputs.graph(), inputs.check("c1"), certificate, Budget.unlimited()));
    }
}
