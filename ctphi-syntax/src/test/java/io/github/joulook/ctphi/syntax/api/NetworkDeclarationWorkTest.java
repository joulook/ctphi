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

import static io.github.joulook.ctphi.syntax.api.NetworkDeclarationAccountingTest.HANDSHAKE;
import static io.github.joulook.ctphi.syntax.api.NetworkDeclarationAccountingTest.UNDECLARED;
import static io.github.joulook.ctphi.syntax.api.NetworkDeclarationAccountingTest.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/**
 * Tests the work that the reading of a network in a model file counts, that it stops at every poll,
 * and that large and deeply nested networks are read without recursion. A budget is polled once per
 * 1024 units, so the units per element of a list follow from the polls of a long list.
 */
class NetworkDeclarationWorkTest {

    private static final int ELEMENTS = 1 << 17;
    private static final int MANY = 100_000;
    private static final int MILLION = 1_000_000;

    private static Budget counting(long[] polls) {
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
    }

    private static String list(int count, IntFunction<String> element) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(element.apply(i));
        }
        return text.toString();
    }

    private static long polls(String text) {
        long[] polls = {0};
        read(text, counting(polls)).close();
        return polls[0];
    }

    /** Reads one network without an error and lets {@code check} look at it. */
    private static void network(String text, Budget budget, Consumer<Network> check) {
        List<Diagnostic> found = new ArrayList<>();
        try (ModelFile file = read(text, budget, found::add)) {
            assertEquals(List.of(), found);
            check.accept(assertInstanceOf(NetworkDeclaration.class, file.declarations().get(0)).network());
        }
        assertEquals(0, budget.accountedMemory());
    }

    // ------------------------------------------------------------------ polls

    @Test
    void aReadStopsAtEveryPoll() {
        // The comment makes the read long enough to be polled inside the declaration as well.
        for (String text : List.of(HANDSHAKE, UNDECLARED, HANDSHAKE.replace(" edge ", " edge//" + "c".repeat(70_000)
                + "\n "))) {
            long polls = polls(text);
            assertTrue(polls >= 3, "polls: " + polls);
            for (long k = 1; k <= polls; k++) {
                long last = k;
                long[] seen = {0};
                Budget expiring = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, last - 1, () -> ++seen[0]);
                LimitExceeded stop = assertThrows(LimitExceeded.class, () -> read(text, expiring), "poll " + k);
                assertEquals(LimitExceeded.Kind.TIME, stop.kind());
                assertEquals(k, seen[0]);
                assertEquals(0, expiring.accountedMemory(), "poll " + k);
                // The interrupt comes just after the poll before.
                long[] before = {0};
                Budget[] budget = {null};
                budget[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
                    if (++before[0] == last - 1) {
                        budget[0].interrupt();
                    }
                    return 0;
                });
                if (k == 1) {
                    budget[0].interrupt();
                }
                assertThrows(Interrupted.class, () -> read(text, budget[0]), "poll " + k);
                assertEquals(0, budget[0].accountedMemory(), "poll " + k);
            }
        }
    }

    // ------------------------------------------------------------------ work

    /** Returns the polls of a network with many declared names of a kind and automata that use one each. */
    private static long pollsOfUses(String kind, int declared, int automata) {
        String names = list(declared, i -> (i == 0 ? " " : ", ") + "n" + i);
        String events = kind.equals("events") ? names : "";
        String clocks = kind.equals("clocks") ? names : "";
        String channels = kind.equals("channels") ? " channels" + names + ";" : "";
        String use = switch (kind) {
            case "events" -> " emit {n";
            case "clocks" -> " reset n";
            default -> " sync n";
        };
        String end = switch (kind) {
            case "events" -> "}";
            case "clocks" -> "";
            default -> "!";
        };
        return polls("network N { events" + events + "; clocks" + clocks + ";" + channels + list(automata,
                i -> " automaton A" + i + " { location l" + i + "; init l" + i + "; edge l" + i + " -> l" + i + use + i
                        + end + "; }") + " }");
    }

    @Test
    void anAutomatonCostsNoWorkForTheNamesItDoesNotUse() {
        for (String kind : List.of("events", "clocks", "channels")) {
            long half = pollsOfUses(kind, 50_000, 5_000);
            long whole = pollsOfUses(kind, 100_000, 10_000);
            assertTrue(whole <= 2.2 * half, kind + ": " + half + " and " + whole + " polls");
        }
    }

    /**
     * Checks the polls that a list of {@link #ELEMENTS} elements causes besides those of its bytes.
     *
     * @param units the units that each element counts
     * @param rest the further polls: a copy counts its whole length at once, which polls once, and the
     *     units left at the end of a computation are not polled for
     */
    private static void check(long units, long rest, String before, IntFunction<String> element, String after) {
        String elements = list(ELEMENTS, element);
        long found = polls(before + elements + after)
                - polls(before + "//" + "c".repeat(elements.length() - 3) + "\n" + after);
        assertEquals(units * (ELEMENTS / 1024) + rest, found, () -> "..., " + element.apply(0) + "..." + after);
    }

    private static final String EMPTY = "network N { events ; clocks ; ";
    private static final String CLOCK = "network N { events a; clocks x; automaton A { location l; init l;";
    private static final String EDGE = CLOCK + " edge l -> l";
    private static final String END = "; } }";
    private static final String ONE = " automaton A { location l; init l; } }";

    @Test
    void everyDeclaredNameIsCounted() {
        // The name, its lookup, its entry, the search for names that no automaton uses; the network counts three.
        check(7, 56, "network N { events e", i -> ", e" + i, "; clocks ;" + ONE);
        check(7, 55, "network N { events ; clocks e", i -> ", e" + i, ";" + ONE);
        // The network also looks for the users of each channel.
        check(8, 47, "network N { events ; clocks ; channels e", i -> ", e" + i, ";" + ONE);
        // The name and its lookup.
        check(2, 0, "network N { events true", i -> ", true", "; clocks ;" + ONE);
        // The location, its lookups among events and locations, its entry, its place in the builder; two copies.
        check(7, 74, EMPTY + "automaton A { location l;", i -> " location l" + i + ";", " init l; } }");
        // The location and its two lookups.
        check(3, 0, EMPTY + "automaton A { location true;", i -> " location true;", " init true; } }");
    }

    @Test
    void everyElementOfAnAutomatonIsCounted() {
        // The bound, the lookup of its clock, its place in the builder.
        check(3, 12, "network N { events a; clocks x; automaton A { location l inv x < 1", i -> " && x < 1",
                "; init l; } }");
        // The edge, the lookups of its locations, its place in the builder, the check of its target, the
        // search for channels.
        check(6, 15, CLOCK, i -> " edge l -> l;", " } }");
        // The name and its lookup.
        check(2, 0, EDGE + " reset x", i -> ", x", END);
        check(2, 0, EDGE + " emit {a", i -> ", a", "}" + END);
    }

    @Test
    void everyTokenOfAGuardIsCounted() {
        // The atom, the lookup of its clock, the operator; two nodes in the builder of the formula.
        check(5, 14, EDGE + " guard x < 1", i -> " || x < 1", END);
        // Two parentheses more.
        check(7, 14, EDGE + " guard x < 1", i -> " || (x < 1)", END);
        check(4, 14, EDGE + " guard true", i -> " || true", END);
        // One operator and one node more.
        check(6, 13, EDGE + " guard true", i -> " || !true", END);
        // After a fault there is no builder.
        check(5, 0, "network N { events a, a; clocks x; automaton A { location l; init l; edge l -> l guard x < 1",
                i -> " || (x < 1)", END);
    }

    @Test
    void everyAutomatonIsCounted() {
        // The builder polls when it is made and when it is done. The automaton, its lookup and its entry; the
        // location, its lookups among events and locations, and its entry; the lookup of the initial
        // location; the table given back. The network looks at every automaton six times.
        int polls = 2 * 1024;
        check(polls + 3 + 4 + 1 + 1 + 6, 74, EMPTY + "automaton A { location l; init l; }",
                i -> " automaton A" + i + " { location l" + i + "; init l" + i + "; }", " }");
    }

    @Test
    void theFirstUseOfANameInAnAutomatonIsCounted() {
        String clocks = list(ELEMENTS, i -> ", x" + i);
        // The edge, six; the name of the clock, its lookup, its first use; the reset in the builder, two; two
        // copies of the name.
        check(13, 18, "network N { events ; clocks x" + clocks + "; automaton A { location l; init l;",
                i -> " edge l -> l reset x" + i + ";", " } }");
    }

    @Test
    void declaredNamesAreNotVisitedForEveryAutomaton() {
        // Clearing a table of 2000 names for every automaton would poll once more for each.
        String start = "network N { events ; clocks x" + list(2000, i -> ", x" + i) + ";";
        long[] polls = new long[2];
        for (int i = 0; i < 2; i++) {
            polls[i] = polls((i == 0 ? EMPTY : start) + list(MANY, a -> " automaton A" + a + " { location l" + a
                    + "; init l" + a + "; }") + " }");
        }
        assertTrue(polls[1] - polls[0] < 100, polls[0] + " and " + polls[1]);
    }

    @Test
    void aFaultCountsEveryAutomatonThatItCloses() {
        String automata = EMPTY + list(ELEMENTS, i -> " automaton A" + i + " { location l" + i + "; init l" + i
                + "; }") + " automaton B { location m; init ";
        // The second text ends the read at the place of the fault.
        assertEquals(ELEMENTS / 1024, polls(automata + "z; } }") - polls(automata + "; } }"));
    }

    // ------------------------------------------------------------------ sizes

    @Test
    void largeNetworksAreRead() {
        Budget budget = Budget.unlimited();
        network(EMPTY + "automaton A {" + list(MANY, i -> " location l" + i + ";") + " init l0;"
                + list(MANY, i -> " edge l" + i + " -> l" + (i + 1) % MANY + ";") + " } }", budget, network -> {
                    Automaton automaton = network.automaton(0);
                    assertEquals(MANY, automaton.locationCount());
                    assertEquals(MANY, automaton.edgeCount());
                    assertEquals(1, automaton.target(0));
                    assertEquals(0, automaton.target(MANY - 1));
                });
        network(EMPTY + list(MANY, i -> " automaton A" + i + " { location l" + i + "; init l" + i + "; }") + " }",
                budget, network -> {
                    assertEquals(MANY, network.automatonCount());
                    assertEquals("l99999", network.automaton(MANY - 1).location(0));
                });
    }

    @Test
    void deeplyNestedAndLongGuardsAreReadWithoutRecursion() {
        Budget budget = Budget.unlimited();
        network(EDGE + " guard " + "(".repeat(MANY) + "x < 1" + ")".repeat(MANY) + "; edge l -> l guard "
                + "!".repeat(MANY) + " x < 1; edge l -> l guard " + "!(".repeat(MANY) + "x < 1" + ")".repeat(MANY)
                + "; edge l -> l guard x < 1" + " && x < 1".repeat(MANY - 1) + END, budget, network -> {
                    Automaton automaton = network.automaton(0);
                    assertEquals(1, automaton.guard(0).orElseThrow().size());
                    assertEquals(MANY + 1, automaton.guard(1).orElseThrow().size());
                    assertEquals(MANY + 1, automaton.guard(2).orElseThrow().size());
                    assertEquals(MANY, automaton.guard(3).orElseThrow().atomCount());
                });
    }

    @Test
    void namesOfAMillionCharactersAreReadAndCutInMessages() {
        String name = "n".repeat(MILLION);
        Budget budget = Budget.unlimited();
        String text = "network N" + name + " { events e" + name + "; clocks x" + name + "; channels c" + name
                + "; automaton A" + name + " { location l" + name + "; init l" + name + "; edge l" + name + " -> l"
                + name + " sync c" + name + "! reset x" + name + " emit {e" + name + "}; } }";
        network(text, budget, network -> {
            assertEquals("e" + name, network.event(0));
            assertEquals("x" + name, network.clock(0));
            assertEquals("c" + name, network.channel(0));
            assertEquals("A" + name, network.automaton(0).name());
            assertEquals("l" + name, network.automaton(0).location(0));
        });
        try (ModelFile file = read(text, budget)) {
            // The text of each of the six names is accounted once: that of the network with its declaration, the
            // others with the automaton. The network's tables share the texts of the names that an automaton uses.
            long nameText = 24 + 16 + 2L * (MILLION + 1) + 6;
            // The automaton, its tables of four names, its location, and its edge with a reset and an event.
            long automaton = 496 + 4 * 8 + 2 * 8 + 9 * 8;
            // The network with one automaton, its maps and its tables of three names, and the user of the channel.
            long network = 280 + 104 + 3 * 8 + 3 * 8 + 8;
            // The declaration, and the result of the file with its list of one declaration.
            long rest = 168 + 280 + 48;
            assertEquals(6 * nameText + automaton + network + rest, file.accountedBytes());
            assertEquals(12_001_840, file.accountedBytes());
            assertEquals(file.accountedBytes(), budget.accountedMemory());
        }
        List<Diagnostic> found = new ArrayList<>();
        read("network N" + name + " { events e" + name + ", e" + name + "; clocks ; automaton A" + name
                + " { location l" + name + "; location l" + name + "; location e" + name + "; init z" + name
                + "; edge l" + name + " -> l" + name + " guard x" + name + " < 1 sync c" + name + "!; } automaton A"
                + name + " { location l" + name + "; init l" + name + "; } }", budget, found::add).close();
        assertEquals(8, found.size());
        for (Diagnostic diagnostic : found) {
            assertTrue(diagnostic.message().length() <= 234, diagnostic.message());
            assertTrue(diagnostic.message().contains("n..."), diagnostic.message());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void namesWithEqualHashesAreChargedAsEntriesOfOneBin() {
        List<String> names = List.of("");
        for (int i = 0; i < 6; i++) {
            List<String> longer = new ArrayList<>();
            for (String name : names) {
                longer.add(name + "Aa");
                longer.add(name + "BB");
            }
            names = longer;
        }
        assertEquals(1, names.stream().mapToInt(String::hashCode).distinct().count());
        MemoryFaults recording = MemoryFaults.recording();
        read("network N { events ; clocks " + String.join(", ", names) + ";" + ONE, recording.budget()).close();
        // The clocks, one automaton and one location; the allowance of each of the five tables.
        assertEquals(66, recording.countAt("DeclaredNames.chargeEntry"));
        assertEquals(64 * 96, recording.sumAt("DeclaredNames.chargeEntry", 64));
        assertEquals(5, recording.countAt("DeclaredNames.chargeTable"));
        assertEquals(5 * 416, recording.sumAt("DeclaredNames.chargeTable", 5));
        // The texts of the 64 clocks, of twelve characters each, and of the two other names.
        assertEquals(64 * 64 + 2 * 48, recording.sumAt("DeclaredNames.add", 66));
        // The lines of the clocks: a header and eight bytes for each of 8, 16, 32 and 64 slots.
        assertEquals(80 + 144 + 272 + 528, recording.sumAt("LongList.grow", 4));
    }
}
