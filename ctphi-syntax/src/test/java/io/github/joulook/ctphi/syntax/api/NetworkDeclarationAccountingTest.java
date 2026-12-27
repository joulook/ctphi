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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.ConstructionFaults;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LaterConstructionFaults;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Tests what a network of a model file accounts, and that a read that fails leaves nothing. */
class NetworkDeclarationAccountingTest {

    static final String SMALL = "network N { events a; clocks ; automaton A { location l; init l; } }";
    static final String HANDSHAKE = "network N { events a, b; clocks x; channels c;"
            + " automaton A { location l0 inv x <= 1; location l1; init l0; edge l0 -> l1 guard x == 1 sync c! emit {a}; }\n"
            + "automaton B { location m0; location m1; init m0; edge m0 -> m1 sync c? reset x emit {b}; } }";
    /** Undeclared names of every kind. */
    static final String UNDECLARED = "network N { events a; clocks x; channels c; automaton A { location l inv z <= 1"
            + " && z < 2; init k; edge l -> n guard z < 1 || x < 1 && !z > 3 sync d! reset z, x, z emit {e, a, e};"
            + " edge n -> l; } }";
    /** Two automata that share a reserved location. */
    private static final String RESERVED = "network N { events a; clocks ; automaton A { location true; init true; }"
            + " automaton B { location true; init true; } }";
    /** Three faults of different kinds. */
    private static final String THREE_FAULTS = "network N { events a, a; clocks true; automaton A { location l; init z;"
            + " } }";
    /** What a file accounts besides its one declaration. */
    private static final long FILE = 328;

    static ModelFile read(String text, Budget budget, Consumer<Diagnostic> sink) {
        try {
            return ModelReader.readCtm(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), "m.ctm", budget,
                    sink::accept);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static ModelFile read(String text, Budget budget) {
        return read(text, budget, found -> { });
    }

    private static List<MemoryFaults.Request> requests(MemoryFaults recording, String text) {
        read(text, recording.budget()).close();
        assertEquals(0, recording.budget().accountedMemory());
        return recording.requests();
    }

    @Test
    void aSmallNetworkAccounts1288Bytes() {
        Budget budget = Budget.unlimited();
        try (ModelFile file = read(SMALL, budget)) {
            assertEquals(1288, file.declarations().get(0).accountedBytes());
            assertEquals(1616, budget.accountedMemory());
            assertEquals(1616, file.accountedBytes());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aNetworkWithAHandshakeAccounts2968Bytes() {
        Budget budget = Budget.unlimited();
        ModelFile file = read(HANDSHAKE, budget);
        NetworkDeclaration declaration = assertInstanceOf(NetworkDeclaration.class, file.declarations().get(0));
        assertEquals(2968, declaration.accountedBytes());
        assertEquals(1248, declaration.network().automaton(0).accountedBytes());
        assertEquals(928, declaration.network().automaton(1).accountedBytes());
        assertEquals(3296, budget.accountedMemory());
        declaration.close();
        assertEquals(FILE, budget.accountedMemory());
        file.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anInvalidNetworkAccountsOnlyItsName() {
        Budget budget = Budget.unlimited();
        for (String text : List.of(UNDECLARED, RESERVED, THREE_FAULTS)) {
            try (ModelFile file = read(text, budget)) {
                assertInstanceOf(InvalidDeclaration.class, file.declarations().get(0));
                assertEquals(232, file.declarations().get(0).accountedBytes());
                assertEquals(560, budget.accountedMemory());
            }
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void aNegationInAGuardKeepsItsPosition() {
        String text = "network N { events ; clocks x; automaton A { location l; init l; edge l -> l guard x < 1; } }";
        long[] bytes = new long[2];
        for (int i = 0; i < 2; i++) {
            try (ModelFile file = read(i == 0 ? text : text.replace("guard x", "guard !x"), Budget.unlimited())) {
                bytes[i] = file.accountedBytes();
            }
        }
        // The formula has one node more, 8, and the position of the negation, 32.
        assertEquals(40, bytes[1] - bytes[0]);
    }

    @Test
    void everyMemoryLimitBelowThePeakStopsTheRead() {
        MemoryFaults recording = MemoryFaults.recording();
        requests(recording, HANDSHAKE);
        long peak = recording.peak();
        for (long limit = 0; limit < peak; limit++) {
            Budget budget = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, () -> 0);
            LimitExceeded stop = assertThrows(LimitExceeded.class, () -> read(HANDSHAKE, budget), "limit " + limit);
            assertEquals(LimitExceeded.Kind.MEMORY, stop.kind());
            assertEquals(0, budget.accountedMemory(), "limit " + limit);
        }
        Budget budget = new Budget(Budget.NO_LIMIT, peak, Budget.NO_LIMIT, () -> 0);
        read(HANDSHAKE, budget).close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aRefusalOfAnyReservationLeavesNothing() {
        for (String text : List.of(HANDSHAKE, UNDECLARED, RESERVED, THREE_FAULTS)) {
            List<MemoryFaults.Request> all = requests(MemoryFaults.recording(), text);
            for (int k = 1; k <= all.size(); k++) {
                MemoryFaults faults = MemoryFaults.failingAt(k);
                assertThrows(LimitExceeded.class, () -> read(text, faults.budget()), "request " + k);
                assertEquals(all.get(k - 1), faults.failed().orElseThrow());
                assertEquals(0, faults.budget().accountedMemory(), "after " + all.get(k - 1));
            }
        }
    }

    @Test
    void anErrorBeforeAnyConstructionLeavesNothing() {
        Budget budget = Budget.unlimited();
        for (int number = 1; number <= 2; number++) {
            int failing = number;
            AssertionError error = assertThrows(AssertionError.class,
                    () -> LaterConstructionFaults.beforeAutomaton(failing, () -> read(HANDSHAKE, budget)));
            assertEquals("injected before automaton " + number, error.getMessage());
            assertEquals(0, budget.accountedMemory(), "automaton " + number);
        }
        for (String what : List.of("network", "network declaration")) {
            AssertionError error = assertThrows(AssertionError.class,
                    () -> ConstructionFaults.before(what, () -> read(HANDSHAKE, budget)));
            assertEquals("injected before the " + what, error.getMessage());
            assertEquals(0, budget.accountedMemory(), what);
        }
        try {
            ModelReader.constructionHook = () -> {
                throw new AssertionError("injected before the result");
            };
            for (String text : List.of(HANDSHAKE, UNDECLARED)) {
                assertThrows(AssertionError.class, () -> read(text, budget));
                assertEquals(0, budget.accountedMemory());
            }
        } finally {
            ModelReader.constructionHook = null;
        }
    }

    /**
     * Returns the total accounted at the first request for the third automaton of a network. The first
     * automaton has edges; the second one ends with its initial location, {@code m} or an undeclared name.
     */
    private static long atTheThirdAutomaton(int edges, String secondInitial) {
        String text = "network N { events ; clocks ; automaton A { location l; init l;" + " edge l -> l;".repeat(edges)
                + " } automaton B { location m; init " + secondInitial + "; } automaton C { location n; init n; } }";
        MemoryFaults recording = MemoryFaults.recording();
        List<MemoryFaults.Request> all = requests(recording, text);
        List<MemoryFaults.Request> names = all.stream()
                .filter(request -> request.site().equals("DeclaredNames.add")).toList();
        assertEquals(6, names.size());
        MemoryFaults.Request third = names.get(4);
        if (!secondInitial.equals("m")) {
            // It directly follows those of the fault itself, for the diagnostic and for the list that holds it.
            int number = (int) third.number();
            assertEquals(List.of("DiagnosticList.add", "GrowingList.grow", "DeclaredNames.add"),
                    all.subList(number - 3, number).stream().map(MemoryFaults.Request::site).toList());
        }
        return recording.accountedBefore(third);
    }

    @Test
    void atAFaultTheAutomataReadBeforeAreGivenBack() {
        int edges = 1000;
        assertTrue(atTheThirdAutomaton(edges, "m") >= atTheThirdAutomaton(0, "m") + 8L * edges,
                "held without a fault");
        assertEquals(atTheThirdAutomaton(0, "z"), atTheThirdAutomaton(edges, "z"));
    }

    /** Returns the total accounted when the location after a faulty automaton is declared. */
    private static long afterFault(String edges) {
        StringBuilder clocks = new StringBuilder("x100");
        for (int i = 101; i < 1000; i++) {
            clocks.append(", x").append(i);
        }
        MemoryFaults recording = MemoryFaults.recording();
        List<MemoryFaults.Request> entries = requests(recording, "network N { events ; clocks " + clocks
                + "; automaton A { location l; init l;" + edges + " } automaton B { location m; init m; } }").stream()
                .filter(request -> request.site().equals("DeclaredNames.chargeEntry")).toList();
        return recording.accountedBefore(entries.get(entries.size() - 1));
    }

    @Test
    void atAFaultWhatTheAutomatonBeingReadHoldsIsGivenBack() {
        StringBuilder distinct = new StringBuilder();
        for (int i = 100; i < 1000; i++) {
            distinct.append(" edge l -> l reset x").append(i).append(";");
        }
        String same = " edge l -> l reset x100;".repeat(900);
        assertEquals(afterFault(same + " edge l -> z;"), afterFault(distinct + " edge l -> z;"), "tables and texts");
        assertEquals(afterFault(" edge l -> l guard z < 1;"),
                afterFault(" edge l -> l guard " + "x100 < 1 && ".repeat(900) + "z < 1;"), "the guard");
    }

    /** Returns what the file with one automaton of the given edges accounts. */
    private static long bytesOf(String edges) {
        try (ModelFile file = read("network N { events ; clocks x; automaton A { location l; init l;" + edges + " } }",
                Budget.unlimited())) {
            return file.accountedBytes();
        }
    }

    @Test
    void aGuardThatIsLeftOutIsNotAccountedAndAConstantIs() {
        String guarded = " edge l -> l guard x < 1;";
        assertEquals(bytesOf(" edge l -> l;" + guarded), bytesOf(" edge l -> l guard true;" + guarded));
        // A formula of one node, 160, and the constant with its position, 80.
        assertEquals(bytesOf(" edge l -> l;") + 160 + 80, bytesOf(" edge l -> l guard false;"));
    }

    @Test
    void aSinkThatThrowsLeavesNothing() {
        for (int failing = 1; failing <= 3; failing++) {
            Budget budget = Budget.unlimited();
            int[] calls = {0};
            int last = failing;
            assertThrows(IllegalStateException.class, () -> read(THREE_FAULTS, budget, found -> {
                if (++calls[0] == last) {
                    throw new IllegalStateException("the sink is full");
                }
            }));
            assertEquals(failing, calls[0]);
            assertEquals(0, budget.accountedMemory(), "call " + failing);
        }
    }

    @Test
    void theNameOfTheNetworkIsAccountedWhileItsBodyIsRead() {
        int million = 1_000_000;
        // The graph's name lets the storage of the current token grow alike in both files.
        String graph = "dtg " + "g".repeat(million) + " { events a; state q; init q; }\n";
        MemoryFaults small = MemoryFaults.recording();
        MemoryFaults large = MemoryFaults.recording();
        ModelFile withSmall = read(graph + SMALL, small.budget());
        ModelFile withLarge = read(graph + SMALL.replace(" N ", " " + "n".repeat(million) + " "), large.budget());
        long difference = 1_999_992;
        assertEquals(difference, large.budget().accountedMemory() - small.budget().accountedMemory());
        assertEquals(small.requests().size(), large.requests().size());
        List<String> sites = small.requests().stream().map(MemoryFaults.Request::site).toList();
        int named = sites.indexOf("NetworkReader.<init>");
        int made = named;
        while (!sites.get(made).startsWith("Network.") && !sites.get(made).startsWith("NetworkDeclaration.")) {
            made++;
        }
        assertTrue(made > named + 50, "requests while the body is read: " + (made - named));
        for (int i = named + 1; i < made; i++) {
            assertEquals(difference, large.accountedBefore(large.requests().get(i))
                    - small.accountedBefore(small.requests().get(i)), "before " + small.requests().get(i));
        }
        withSmall.close();
        withLarge.close();
        assertEquals(0, small.budget().accountedMemory());
        assertEquals(0, large.budget().accountedMemory());
    }
}
