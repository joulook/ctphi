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

package io.github.joulook.ctphi.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.frontend.internal.Composition;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that every loop of a composition counts its work: each test adds one element to a small network
 * and checks how many units more are counted. A loop that counts nothing could run for long without
 * noticing an interrupt or the end of the time.
 *
 * <p>The expected numbers are sums over the loops that the element takes part in. In these sums, W is the
 * number of automata and clocks plus one. The search of a state in the table costs W units, to add it
 * another W, and to compare it with one of the table 1 + W. At the end the numbers of the states, of the
 * edges and of the origins are copied to arrays of the exact length, which counts them once more.
 */
class ComposedWorkTest {

    /**
     * Returns the units that a composition counts, without those of the graph builder, which has a meter of
     * its own. Rows whose hashes meet by chance cost more, so this is the least of many runs.
     */
    private static long units(Composed.Input input) {
        long least = Long.MAX_VALUE;
        try (input) {
            for (int run = 0; run < 60; run++) {
                long[] polls = {0};
                Budget.Meter meter = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
                    polls[0]++;
                    return 0;
                }).meter();
                try (Composition composition = new Composition(input.network(), Budget.unlimited(), meter)) {
                    composition.run();
                }
                assertEquals(1, polls[0], "the network is too large for an exact count");
                long counted = Budget.POLL_INTERVAL;
                while (polls[0] == 1) {
                    meter.tick();
                    counted--;
                }
                least = Math.min(least, counted);
            }
        }
        return least;
    }

    private static void costs(long units, String before, String after) {
        assertEquals(units, units(Composed.read(after, Budget.unlimited()))
                - units(Composed.read(before, Budget.unlimited())), after);
    }

    /** A network with an invalid start, so that it is compiled but not searched. */
    private static String compiled(String events, String clocks, String channels, String locations, String edges) {
        return "network N { events " + events + "; clocks " + clocks + "; channels " + channels
                + "; automaton A { location l inv x < 0;" + locations + " init l;" + edges + " } }";
    }

    private static String edge(String parts) {
        return compiled("a, b", "x", "c", "", " edge l -> l" + parts + ";");
    }

    @Test
    void namesOfTheNetwork() {
        String before = compiled("a", "x", "c", "", "");
        costs(1, before, compiled("a, b", "x", "c", "", ""));
        // The caps.
        costs(1, before, compiled("a", "x, y", "c", "", ""));
        // Two tables are filled, and the ends of the lists of receivers and the last receivers are set.
        costs(4, before, compiled("a", "x", "c, d", "", ""));
    }

    @Test
    void propositionsOfLocations(@TempDir Path directory) throws IOException {
        long[] units = new long[2];
        for (int i = 0; i < 2; i++) {
            Path file = Files.writeString(directory.resolve("A" + i + ".tg"),
                    "#clocks x loc: 0 prop: P" + (i == 0 ? "" : " Q") + " invar: x < 0");
            units[i] = units(Composed.read(List.of(file), Budget.unlimited()));
        }
        assertEquals(1, units[1] - units[0]);
    }

    @Test
    void locationsAndTheirBounds() {
        // It is compiled, and its two lists of edges get their ends.
        costs(3, compiled("a", "x", "c", "", ""), compiled("a", "x", "c", " location m;", ""));
        costs(1, compiled("a", "x", "c", " location m;", ""), compiled("a", "x", "c", " location m inv x <= 1;", ""));
    }

    @Test
    void edgesAndTheirParts() {
        // It is compiled, gets a place in the list by sources and is put there, and is visited twice for receivers.
        costs(5, compiled("a, b", "x", "c", "", ""), edge(""));
        // The place in the list of receivers.
        costs(1, edge(""), edge(" sync c?"));
        costs(1, edge(""), edge(" reset x"));
        costs(1, edge(""), edge(" guard x >= 1"));
        costs(2, edge(" guard x >= 1"), edge(" guard x >= 1 && x >= 1"));
        // The event is read, and the set is searched and added.
        costs(3, edge(""), edge(" emit {a}"));
        costs(3, edge(" emit {a}"), edge(" emit {a, b}"));
    }

    private static String searched(String clocks, String location, String edges, String more) {
        return "network N { events a, b, d; clocks " + clocks + "; channels c, e; automaton A { location l" + location
                + "; init l;" + edges + " } " + more + " }";
    }

    private static final String RECEIVER = "automaton B { location u; init u; edge u -> u sync c?%s;%s }";

    @Test
    void oneMoreAutomaton() {
        // Compiled 1 + 3 with its location; the start 1, its invariant 1; one state expanded: row 1, invariant 1,
        // edges 1; the tick 1; two searches 2, one of them adds the state 1, the other finds it 1; the label 2; the
        // copy 1.
        costs(17, searched("", "", "", ""), searched("", "", "", "automaton B { location u; init u; }"));
    }

    @Test
    void oneMoreClock() {
        // The cap 1; two states expanded 2; two ticks 2; three searches 3, of which two add 2 and one finds 1;
        // the copies 2.
        costs(13, searched("x", "", "", ""), searched("x, y", "", "", ""));
    }

    @Test
    void oneMoreBound() {
        // Compiled 1, and tested at the start 1; the tick is refused by the first bound.
        costs(2, searched("x, y", " inv x <= 0", "", ""), searched("x, y", " inv x <= 0 && y <= 0", "", ""));
    }

    @Test
    void oneMoreStep() {
        // Compiled 5, considered 1, target W, search W, found 1 + W, origin 1; W is 2. The copies: an edge 1, an
        // origin 3 and the directory of its first block 1.
        costs(19, searched("", "", "", ""), searched("", "", " edge l -> l;", ""));
        // Three nodes, compiled and evaluated.
        costs(6, searched("", "", " edge l -> l;", ""), searched("", "", " edge l -> l guard true && true;", ""));
        // Compiled once and done in two states.
        costs(3, searched("x", "", " edge l -> l;", ""), searched("x", "", " edge l -> l reset x;", ""));
    }

    @Test
    void oneMorePartner() {
        String sender = " edge l -> l sync c!;";
        // Another edge of the same receiver: compiled 5, considered 1, target, search, found and origin as above; W is 3.
        // The copy of the origin 3; and the table of the edges, with 5 numbers for each and for an end, grows beyond
        // its first 16 slots.
        costs(17 + 3 + 16, searched("", "", sender, RECEIVER.formatted("", "")),
                searched("", "", sender, RECEIVER.formatted("", " edge u -> u sync c?;")));
        // Another receiver instead of one on another channel: 2 for it and its edge, then as above; W is 4. The copy 3.
        String other = " automaton C { location v; init v; edge v -> v sync %s?; }";
        costs(16 + 3, searched("", "", sender, RECEIVER.formatted("", "") + other.formatted("e")),
                searched("", "", sender, RECEIVER.formatted("", "") + other.formatted("c")));
    }

    @Test
    void theEventsOfAHandshake() {
        // The event is read 1, its set searched 1 and added 1; joined 1, the joint set searched 1 and added 1; in the
        // label 1. The state with these events has the handshake too: joined 1, searched 1, found 1.
        costs(10, searched("", "", " edge l -> l sync c! emit {a};", RECEIVER.formatted(" emit {d}", "")),
                searched("", "", " edge l -> l sync c! emit {a, b};", RECEIVER.formatted(" emit {d}", "")));
    }
}
