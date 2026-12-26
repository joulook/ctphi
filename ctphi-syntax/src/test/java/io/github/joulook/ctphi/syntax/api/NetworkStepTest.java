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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Automaton.Direction;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/**
 * Tests the checks across component files, the network they make, who owns the automata, and the
 * accounting of the step. A test gives each file as its name, a colon, and its text.
 */
class NetworkStepTest {

    private static final String GO = "#sync go loc: 0 trans: TRUE => go ; ; goto 0";
    private static final String USE = "loc: 0 trans: TRUE => a ; ; goto 0";
    private static final String[] PAIR = {"A:" + TgReaderTest.LOOP, "B:" + GO};
    private static final String[] MANY_FINDINGS = {
        "A:#clocks x #sync s loc: 0 prop: b trans: TRUE => a ; ; goto 0",
        "B:#clocks x loc: 0 trans: TRUE => a b s ; ; goto 0"};
    private static final String ARITY_END =
            "; ctphi supports synchronisation of exactly two components (binary handshake, network-model)";

    /** The result of reading files and running the step on them; closes everything. */
    private static final class Run implements AutoCloseable {
        private final List<Diagnostic> found = new ArrayList<>();
        private final List<ComponentFile> files = new ArrayList<>();
        private final Budget budget;
        private ModelDeclaration declaration;

        Run(Budget budget, String... inputs) {
            this(budget, null, inputs);
        }

        Run(Budget budget, DiagnosticSink sink, String... inputs) {
            this.budget = budget;
            DiagnosticSink all = diagnostic -> {
                found.add(diagnostic);
                if (sink != null) {
                    sink.report(diagnostic);
                }
            };
            boolean done = false;
            try {
                boolean parsed = true;
                for (String input : inputs) {
                    int colon = input.indexOf(':');
                    ComponentFile file = readTo(all, input.substring(0, colon) + ".tg", input.substring(colon + 1));
                    files.add(file);
                    parsed &= file.parsed();
                }
                if (parsed) {
                    declaration = NetworkStep.run(files, "system", budget, all);
                }
                done = true;
            } finally {
                if (!done) {
                    close();
                }
            }
        }

        private ComponentFile readTo(DiagnosticSink sink, String file, String text) {
            try {
                return TgReader.readTg(
                        new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), file, budget, sink);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }

        Network network() {
            return ((NetworkDeclaration) declaration).network();
        }

        long fileBytes() {
            return files.stream().mapToLong(ComponentFile::accountedBytes).sum();
        }

        @Override
        public void close() {
            files.forEach(ComponentFile::close);
            if (declaration != null) {
                declaration.close();
            }
        }
    }

    private static String text(Diagnostic diagnostic, boolean whole) {
        return diagnostic.file().replace(".tg", "") + " "
                + (whole ? ComponentTexts.whole(diagnostic) : ComponentTexts.brief(diagnostic));
    }

    /** Runs the step and returns its diagnostics in the order of the sink. */
    private static List<String> sink(boolean whole, String... inputs) {
        Budget budget = Budget.unlimited();
        List<String> texts;
        try (Run run = new Run(budget, inputs)) {
            texts = run.found.stream().map(diagnostic -> text(diagnostic, whole)).toList();
            boolean errors = run.found.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
            if (run.declaration != null) {
                assertEquals(errors, run.declaration instanceof InvalidDeclaration);
                assertEquals(run.budget.accountedMemory(), run.declaration.accountedBytes() + run.fileBytes(),
                        "nothing of the step stays");
            }
        }
        assertEquals(0, budget.accountedMemory());
        return texts;
    }

    /** Checks files, codes, positions and found texts, a complete list in the order of the sink. */
    private static void check(List<String> expected, String... inputs) {
        assertEquals(expected, sink(false, inputs));
    }

    private static void checkMessages(List<String> expected, String... inputs) {
        assertEquals(expected, sink(true, inputs));
    }

    private static String unused(String component) {
        return component + " W-TG-SYNC-UNUSED 1:7 label 'a' of #sync is on no edge of component " + component;
    }

    // ------------------------------------------------------------------ checks

    @Test
    void aClockBelongsToOneComponent() {
        String end = "; Kronos clocks are private and ctphi does not rename them; rename one";
        checkMessages(List.of("B E-TG-CLOCK-DUP 1:9 clock 'x' is declared by components A and B" + end,
                "C E-TG-CLOCK-DUP 1:9 clock 'x' is declared by components A and C" + end),
                "A:#clocks x loc: 0", "B:#clocks x loc: 0", "C:#clocks x loc: 0");
        String both = "#clocks x #sync a loc: 0 trans: TRUE => a ; ; goto 1 loc: 1 trans: TRUE => a ; ; goto 0";
        checkMessages(List.of("Right E-TG-CLOCK-DUP 1:9 clock 'x' is declared by components Left and Right" + end),
                "Left:" + both, "Right:" + both);
    }

    @Test
    void aLabelSynchronisesTwoComponents() {
        checkMessages(List.of(unused("A"), unused("B"), unused("C"), "C E-TG-SYNC-ARITY 1:7 label 'a' is declared"
                + " in #sync by A, B, C" + ARITY_END),
                "A:#sync a loc: 0", "B:#sync a loc: 0", "C:#sync a loc: 0");
        List<String> expected = new ArrayList<>();
        String[] inputs = new String[6];
        for (int i = 0; i < inputs.length; i++) {
            String name = String.valueOf((char) ('A' + i));
            inputs[i] = name + ":#sync a loc: 0";
            expected.add(unused(name));
        }
        expected.add("C E-TG-SYNC-ARITY 1:7 label 'a' is declared in #sync by A, B, C, D, E, and 1 more"
                + ARITY_END);
        checkMessages(expected, inputs);
    }

    @Test
    void aComponentThatUsesASynchronisationLabelDeclaresIt() {
        String mixed = " E-TG-SYNC-MIXED 1:23 label 'a' is declared in #sync by A but used without declaration in ";
        checkMessages(List.of(unused("A"), unused("B"),
                "C" + mixed + "C; declare it in #sync of C or rename it",
                "D" + mixed + "D; declare it in #sync of D or rename it"),
                "A:#sync a loc: 0", "B:#sync a loc: 0", "C:" + USE, "D:" + USE);
        check(List.of("A W-TG-SYNC-UNUSED 1:7", "B E-TG-SYNC-MIXED 1:23"), "A:#sync a loc: 0", "B:" + USE);
        check(List.of("B E-TG-SYNC-MIXED 1:23"), "A:#sync a " + USE, "B:" + USE);
    }

    @Test
    void aSynchronisationLabelInOneComponentAloneIsRefused() {
        checkMessages(List.of("A E-TG-SYNC-ALONE 1:7 label 'a' is declared in #sync only by A and is used on an edge;"
                + " Kronos's prose description would block the edge, its formal product definition would let it move"
                + " alone; declare a partner or remove a from #sync"), "A:#sync a " + USE);
        check(List.of("A E-TG-SYNC-MULTI 1:35", "A E-TG-SYNC-ALONE 1:7", "A E-TG-SYNC-ALONE 1:9"),
                "A:#sync a b loc: 0 trans: TRUE => a b ; ; goto 0");
        check(List.of("A E-TG-LOC 1:30", "A E-TG-SYNC-ALONE 1:16"),
                "A:#trans 1 #sync b loc: 0 loc: 0 trans: TRUE => b ; ; goto 0");
    }

    @Test
    void aSharedLabelWithoutSynchronisationIsOneEvent() {
        checkMessages(List.of("B W-TG-LOCAL-SHARED 1:23 label 'a' is used in components A, B, C and declared in no"
                + " #sync; it is one event of the network"), "A:" + USE, "B:" + USE, "C:" + USE);
    }

    @Test
    void aNameIsAPropositionOrALabel() {
        checkMessages(List.of("A E-TG-NAME-CLASH 1:14 'a' is used as a location proposition in component A and as an"
                + " edge label in component A"), "A:loc: 0 prop: a trans: TRUE => a ; ; goto 0");
        checkMessages(List.of("A E-TG-NAME-CLASH 1:14 'a' is used as a location proposition in component A and as an"
                + " edge label in component B"), "A:loc: 0 prop: a", "B:" + USE);
        check(List.of("A E-TG-NAME-CLASH 1:14"), "A:loc: 0 prop: a", "B:" + USE, "C:loc: 0 prop: a");
        check(List.of("B W-TG-SYNC-UNUSED 1:7"), "A:loc: 0 prop: a", "B:#sync a loc: 0");
    }

    @Test
    void twoFilesOfOneNameAreRefused() {
        checkMessages(List.of("d2/A E-TG-NAME 0:0 component name 'A' is used twice; the first file is d1/A.tg"),
                "d1/A:loc: 0", "d2/A:loc: 0");
    }

    @Test
    void theStepRunsOnlyIfEveryFileWasReadToItsEnd() {
        check(List.of("A E-TG-DUP 1:11", "B E-TG-SYNTAX 1:15 '0'"), "A:#clocks x x loc: 0", "B:#clocks x loc 0");
        check(List.of("A E-TG-DUP 1:11", "B E-TG-CLOCK-DUP 1:9"), "A:#clocks x x loc: 0", "B:#clocks x loc: 0");
    }

    @Test
    void reservedWordsTakeNoPart() {
        check(List.of("A E-TG-RESERVED 1:7", "B E-TG-RESERVED 1:23"),
                "A:#sync fresh loc: 0", "B:loc: 0 trans: TRUE => fresh ; ; goto 0");
        check(List.of("A E-TG-RESERVED 1:23", "B E-TG-RESERVED 1:23"),
                "A:loc: 0 trans: TRUE => fresh ; ; goto 0", "B:loc: 0 trans: TRUE => fresh ; ; goto 0");
        check(List.of("A E-TG-RESERVED 1:7", "A E-TG-RESERVED 1:37"),
                "A:#sync fresh b loc: 0 trans: TRUE => fresh b ; ; goto 0", "B:#sync b loc: 0 trans: TRUE => b ; ; goto 0");
    }

    @Test
    void aMessageNamesLongComponentsCut() {
        String face = new String(Character.toChars(0x1F600)).repeat(33);
        String[] inputs = new String[5];
        for (int i = 0; i < inputs.length; i++) {
            inputs[i] = face + (i + 1) + ":#sync a loc: 0";
        }
        List<String> texts = sink(true, inputs);
        assertEquals(11, texts.size());
        for (int i = 0; i < 5; i++) {
            assertTrue(texts.get(2 * i).contains("E-TG-NAME 0:0 component name '"), texts.get(2 * i));
            assertTrue(texts.get(2 * i + 1).contains("W-TG-SYNC-UNUSED 1:7"));
        }
        String prefix = face + "3 E-TG-SYNC-ARITY 1:7 ";
        assertTrue(texts.get(10).startsWith(prefix), texts.get(10));
        assertEquals(469, texts.get(10).length() - prefix.length());
    }

    @Test
    void theExampleOfTheDocumentationIsAcceptedWithAPartner() {
        check(List.of(), "Gate:" + ComponentRulesTest.EXAMPLE, "Driver:#sync open loc: 0 trans: TRUE => open ; ; goto 0");
    }

    @Test
    void severalFindingsComeInTheOrderOfTheChecks() {
        check(List.of("A W-TG-SYNC-UNUSED 1:17", "B E-TG-CLOCK-DUP 1:9", "B E-TG-SYNC-MIXED 1:37",
                "B W-TG-LOCAL-SHARED 1:33", "A E-TG-NAME-CLASH 1:32"), MANY_FINDINGS);
    }

    // ------------------------------------------------------------------ the network

    @Test
    void aNetworkSharesItsNames() {
        try (Run run = new Run(Budget.unlimited(), PAIR)) {
            assertEquals(List.of(), run.found);
            assertSame(ModelDeclaration.Kind.NETWORK, run.declaration.kind());
            assertEquals("system", run.declaration.name().text());
            assertEquals("A.tg", run.declaration.file());
            Network network = run.network();
            assertEquals(List.of("c", "go", "go"), List.of(network.clock(0), network.channel(0), network.event(0)));
            assertEquals(List.of(1, 1, 1, 0), List.of(network.clockCount(), network.channelCount(),
                    network.eventCount(), network.propositionCount()));
            assertSame(Direction.SEND, network.direction(0, 0));
            assertSame(Direction.RECEIVE, network.direction(1, 0));
        }
        try (Run run = new Run(Budget.unlimited(), PAIR[1], PAIR[0])) {
            assertEquals("B", run.network().automaton(0).name());
            assertSame(Direction.SEND, run.network().direction(0, 0));
            assertSame(Direction.RECEIVE, run.network().direction(1, 0));
        }
    }

    private static List<String> list(int count, IntFunction<String> element) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(element.apply(i));
        }
        return list;
    }

    @Test
    void theTablesFollowTheFilesAndAnUnusedChannelHasADirection() {
        try (Run run = new Run(Budget.unlimited(),
                "A:#clocks u v #sync s loc: 0 prop: P Q trans: TRUE => m s ; ; goto 0",
                "B:#clocks w #sync t s loc: 0 prop: Q R trans: TRUE => n s ; ; goto 0 TRUE => m ; ; goto 0")) {
            assertEquals(List.of("B W-TG-SYNC-UNUSED 1:17", "B W-TG-LOCAL-SHARED 1:76"),
                    run.found.stream().map(diagnostic -> text(diagnostic, false)).toList());
            Network network = run.network();
            assertEquals(List.of("u", "v", "w"), list(network.clockCount(), network::clock));
            assertEquals(List.of("s", "t"), list(network.channelCount(), network::channel));
            assertEquals(List.of("m", "s", "n"), list(network.eventCount(), network::event));
            assertEquals(List.of("P", "Q", "R"), list(network.propositionCount(), network::proposition));
            assertEquals(List.of("2", "1", "0", "2", "1", "0", "1", "2"), List.of("" + network.clockNumber(1, 0),
                    "" + network.channelNumber(1, 0), "" + network.channelNumber(1, 1), "" + network.eventNumber(1, 0),
                    "" + network.eventNumber(1, 1), "" + network.eventNumber(1, 2),
                    "" + network.propositionNumber(1, 0), "" + network.propositionNumber(1, 1)));
            assertSame(Direction.SEND, network.channelDirection(0, 0));
            assertSame(Direction.SEND, network.channelDirection(1, 0));
            assertSame(Direction.RECEIVE, network.channelDirection(1, 1));
        }
    }

    @Test
    void aPartnerWithoutAnEdgeIsAccepted() {
        try (Run run = new Run(Budget.unlimited(), "A:#sync a " + USE, "B:#sync a loc: 0")) {
            assertEquals(List.of("B W-TG-SYNC-UNUSED 1:7"),
                    run.found.stream().map(diagnostic -> text(diagnostic, false)).toList());
            assertSame(Direction.SEND, run.network().direction(0, 0));
            assertEquals(0, run.network().automaton(1).edgeCount());
        }
        String both = "#sync a loc: 0 trans: TRUE => a ; ; goto 1 loc: 1 trans: TRUE => a ; ; goto 0";
        try (Run run = new Run(Budget.unlimited(), "Left:" + both, "Right:" + both)) {
            assertEquals(List.of(), run.found);
            assertSame(Direction.SEND, run.network().direction(0, 1));
            assertSame(Direction.RECEIVE, run.network().direction(1, 1));
        }
    }

    // ------------------------------------------------------------------ results and owners

    @Test
    void anErrorGivesADeclarationWithoutNames() {
        try (Run run = new Run(Budget.unlimited(), "A:loc: 0 prop: a", "B:" + USE)) {
            InvalidDeclaration declaration = (InvalidDeclaration) run.declaration;
            assertSame(ModelDeclaration.Kind.NETWORK, declaration.kind());
            assertEquals("system", declaration.name().text());
            assertEquals(0, declaration.vocabularySize());
            assertEquals(240, declaration.accountedBytes());
            assertTrue(run.files.stream().allMatch(file -> file.automaton().isPresent()), "the files keep them");
        }
    }

    @Test
    void theNetworkTakesTheAutomataOver() {
        Budget budget = Budget.unlimited();
        Run run = new Run(budget, PAIR);
        assertTrue(run.files.stream().allMatch(file -> file.automaton().isEmpty()));
        assertThrows(IllegalStateException.class, () -> NetworkStep.run(run.files, "system", budget, run.found::add));
        Automaton first = run.network().automaton(0);
        assertEquals(1512, run.fileBytes());
        assertEquals(2760, run.declaration.accountedBytes());
        assertEquals(4272, budget.accountedMemory());
        run.files.forEach(ComponentFile::close);
        assertEquals(2760, budget.accountedMemory());
        assertFalse(first.isClosed());
        assertEquals("c", first.clock(0));
        run.declaration.close();
        assertTrue(first.isClosed());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void eachAutomatonHasOneOwnerWhateverIsClosedFirst() {
        Budget budget = Budget.unlimited();
        Run run = new Run(budget, PAIR);
        List<Automaton> automata = List.of(run.network().automaton(0), run.network().automaton(1));
        run.declaration.close();
        assertTrue(automata.stream().allMatch(Automaton::isClosed));
        assertEquals(1512, budget.accountedMemory(), "the files keep what is theirs");
        run.close();
        assertEquals(0, budget.accountedMemory());
        // Without a network the files own the automata.
        try (Run erroneous = new Run(budget, "A:#clocks x loc: 0", "B:#clocks x loc: 0")) {
            Automaton kept = erroneous.files.get(0).automaton().orElseThrow();
            erroneous.declaration.close();
            assertFalse(kept.isClosed());
            erroneous.files.get(0).close();
            assertTrue(kept.isClosed());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void wrongArgumentsAreRefused() {
        Budget budget = Budget.unlimited();
        List<Diagnostic> found = new ArrayList<>();
        ComponentFile good = ComponentTexts.read("A.tg", ComponentTexts.raw("loc: 0"), budget, found);
        ComponentFile bad = ComponentTexts.read("B.tg", ComponentTexts.raw("loc 0"), budget, found);
        found.clear();
        long before = budget.accountedMemory();
        List<ComponentFile> one = List.of(good);
        assertThrows(NullPointerException.class, () -> NetworkStep.run(null, "n", budget, found::add));
        assertThrows(NullPointerException.class, () -> NetworkStep.run(one, null, budget, found::add));
        assertThrows(NullPointerException.class, () -> NetworkStep.run(one, "n", null, found::add));
        assertThrows(NullPointerException.class, () -> NetworkStep.run(one, "n", budget, null));
        assertThrows(NullPointerException.class,
                () -> NetworkStep.run(Arrays.asList(good, null), "n", budget, found::add));
        assertThrows(IllegalArgumentException.class, () -> NetworkStep.run(List.of(), "n", budget, found::add));
        assertThrows(IllegalArgumentException.class,
                () -> NetworkStep.run(List.of(good, bad), "n", budget, found::add));
        for (String name : List.of("3x", "", "a b", "true", "false", "fresh")) {
            assertThrows(IllegalArgumentException.class, () -> NetworkStep.run(one, name, budget, found::add));
        }
        assertEquals(before, budget.accountedMemory());
        good.close();
        bad.close();
        assertThrows(IllegalStateException.class, () -> NetworkStep.run(one, "n", budget, found::add));
        assertEquals(List.of(), found);
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aSinkThatThrowsLeavesNothingBehind() {
        for (int k = 1; k <= 5; k++) {
            int last = k;
            int[] calls = {0};
            Budget budget = Budget.unlimited();
            assertThrows(ArithmeticException.class, () -> new Run(budget, diagnostic -> {
                if (++calls[0] == last) {
                    throw new ArithmeticException("the sink fails");
                }
            }, MANY_FINDINGS));
            assertEquals(k, calls[0]);
            assertEquals(0, budget.accountedMemory(), "after call " + k);
        }
    }

    // ------------------------------------------------------------------ limits

    @Test
    void everyRefusedRequestGivesEverythingBack() {
        String guards = "#clocks x y loc: 007 prop: init P trans: (x < 1 or y >= 2) and TRUE => ; ; goto 1"
                + " loc: 1 invar: TRUE and x = 0";
        for (String[] inputs : List.of(PAIR, MANY_FINDINGS, new String[] {"A:" + guards})) {
            MemoryFaults recording = MemoryFaults.recording();
            new Run(recording.budget(), inputs).close();
            int requests = recording.requests().size();
            for (int k = 1; k <= requests; k++) {
                MemoryFaults faults = MemoryFaults.failingAt(k);
                assertThrows(LimitExceeded.class, () -> new Run(faults.budget(), inputs), "at request " + k);
                assertEquals(0, faults.budget().accountedMemory(), "after request " + k + " at "
                        + faults.failed().orElseThrow().site());
            }
        }
    }

    @Test
    void everyMemoryLimitBelowThePeakIsReported() {
        MemoryFaults recording = MemoryFaults.recording();
        new Run(recording.budget(), PAIR).close();
        long peak = recording.peak();
        for (long limit = 0; limit < peak; limit++) {
            Budget budget = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, () -> 0);
            LimitExceeded stop = assertThrows(LimitExceeded.class, () -> new Run(budget, PAIR));
            assertSame(LimitExceeded.Kind.MEMORY, stop.kind());
            assertEquals(0, budget.accountedMemory(), "at the limit " + limit);
        }
        Budget enough = new Budget(0, peak, Budget.NO_LIMIT, () -> 0);
        try (Run run = new Run(enough, PAIR)) {
            assertTrue(run.declaration instanceof NetworkDeclaration, "no state is claimed");
        }
    }

    private static List<Long> bytesAt(List<MemoryFaults.Request> requests, String site) {
        return requests.stream().filter(request -> request.site().equals(site)).map(MemoryFaults.Request::bytes)
                .toList();
    }

    @Test
    void aStoppedBudgetStopsTheStepBeforeItLooksAtAFile() {
        long[] now = {0};
        Budget expired = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 1, () -> now[0]);
        now[0] = 2;
        Budget interrupted = Budget.unlimited();
        interrupted.interrupt();
        AtomicInteger asked = new AtomicInteger();
        List<ComponentFile> watched = new AbstractList<>() {
            @Override
            public ComponentFile get(int index) {
                asked.incrementAndGet();
                return null;
            }

            @Override
            public int size() {
                return 1000;
            }
        };
        assertThrows(LimitExceeded.class, () -> NetworkStep.run(watched, "n", expired, found -> { }));
        assertThrows(Interrupted.class, () -> NetworkStep.run(watched, "n", interrupted, found -> { }));
        assertEquals(0, asked.get());
        assertEquals(0, expired.accountedMemory() + interrupted.accountedMemory());
    }

    @Test
    void theListsPerLabelAreAccountedWithTheirHeaders() {
        List<MemoryFaults.Request> pair = requestsOfTheStep(PAIR);
        // Three arrays for the two labels in the #sync lists and three for the two on edges, 16 bytes per
        // label; and six index lists of eight slots, 48 bytes each.
        assertEquals(List.of(3 * 16L + 2 * 16, 3 * 16L + 2 * 16), bytesAt(pair, "NetworkRules$Chains.<init>"));
        assertEquals(Collections.nCopies(6, 48L), bytesAt(pair, "IntList.grow"));
        assertEquals(Collections.nCopies(6, 48L), bytesAt(requestsOfTheStep("A:#sync a loc: 0"), "IntList.grow"));
        assertEquals(Collections.nCopies(6, 48L), bytesAt(requestsOfTheStep("A:" + USE), "IntList.grow"));
        assertEquals(List.of(), bytesAt(requestsOfTheStep("A:loc: 0"), "IntList.grow"));
    }

    @Test
    void theMapsOfTheStepAreAccounted() {
        List<MemoryFaults.Request> step = requestsOfTheStep("A:#clocks x y #sync a b loc: 0", "B:#clocks z #sync a loc: 0"
                + " trans: TRUE => c ; ; goto 0");
        // The allowance of each map, and 96 bytes for each of its names: labels, components, clocks.
        assertEquals(List.of(2 * (16 + 2 * 8L)), bytesAt(step, "NetworkStep.run"), "the lists of the two files");
        assertEquals(List.of(416L), bytesAt(step, "NetworkRules.<init>"));
        assertEquals(Collections.nCopies(3, 96L), bytesAt(step, "NetworkRules.number"));
        assertEquals(List.of(416L), bytesAt(step, "NetworkRules.componentNames"));
        assertEquals(List.of(416L), bytesAt(step, "NetworkRules.clocks"));
        assertEquals(Collections.nCopies(2 + 3, 96L), bytesAt(step, "NetworkRules.first"));
    }

    /** Returns the memory requests of the step alone, without those of the readings. */
    private static List<MemoryFaults.Request> requestsOfTheStep(String... inputs) {
        MemoryFaults recording = MemoryFaults.recording();
        List<ComponentFile> files = new ArrayList<>();
        for (String input : inputs) {
            files.add(ComponentTexts.read(input.substring(0, 1) + ".tg", ComponentTexts.raw(input.substring(2)),
                    recording.budget(), new ArrayList<>()));
        }
        int before = recording.requests().size();
        NetworkStep.run(files, "system", recording.budget(), found -> { }).close();
        files.forEach(ComponentFile::close);
        return recording.requests().subList(before, recording.requests().size());
    }

    @Test
    void everyPollCanStopTheStep() {
        for (String[] inputs : List.of(PAIR, MANY_FINDINGS)) {
            long[] polls = {0};
            new Run(new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> polls[0]++), inputs)
                    .close();
            long all = polls[0];
            assertTrue(all > 5);
            for (long n = 1; n <= all; n++) {
                long stopAt = n;
                long[] count = {0};
                Budget expiring = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 1, () -> ++count[0] >= stopAt ? 2 : 0);
                assertThrows(LimitExceeded.class, () -> new Run(expiring, inputs), "poll " + n);
                assertEquals(0, expiring.accountedMemory());
                long[] seen = {0};
                Budget[] holder = new Budget[1];
                holder[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
                    if (++seen[0] >= stopAt && holder[0] != null) {
                        holder[0].interrupt();
                    }
                    return 0;
                });
                if (n < all) {
                    // The poll after the n-th finds the flag, or the n-th itself if it reads the flag last.
                    assertThrows(Interrupted.class, () -> new Run(holder[0], inputs), "poll " + n);
                } else {
                    new Run(holder[0], inputs).close();
                    assertTrue(holder[0].isInterrupted(), "nothing polls after the last reading of the clock");
                }
                assertEquals(0, holder[0].accountedMemory());
            }
        }
    }
}
