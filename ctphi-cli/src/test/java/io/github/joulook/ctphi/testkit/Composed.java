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

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.api.NetworkComposer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Networks read from texts for the tests of composed graphs, their dumps, and a short form of dumps. */
public final class Composed {

    /** The sizes of the numbers that a handshake example compares its clocks with are left open: x, then y. */
    static final String TWO_CLOCKS = "network N { events a, b; clocks x, y; channels c;"
            + " automaton A { location p; location q inv x <= 0; init p;"
            + " edge p -> q guard x >= %d sync c! reset x emit {a}; }"
            + " automaton B { location u; location v inv y <= 0; init u;"
            + " edge u -> v guard y >= %d sync c? reset y emit {a, b}; } }";
    /** Two automata with a handshake that resets a clock. */
    public static final String HANDSHAKE = "network N { events a, b; clocks x; channels c;"
            + " automaton A { location l0 inv x <= 1; location l1; init l0;"
            + " edge l0 -> l1 guard x == 1 sync c! emit {a}; }"
            + " automaton B { location m0; location m1; init m0; edge m0 -> m1 sync c? reset x emit {b}; } }";
    /** Two edges of an automaton that lead to one state. */
    public static final String TWO_ORIGINS = "network N { events a; clocks ; automaton A { location l;"
            + " location m; init l; edge l -> m emit {a}; edge l -> m emit {a}; edge l -> l; } }";
    /** An initial location whose invariant does not hold at the start. */
    public static final String INVALID_START = "network N { events a, b; clocks x; automaton A {"
            + " location l0 inv x < 0; location l1; init l0; edge l0 -> l1 emit {a}; } }";
    static final String SENDER_A = "automaton A { location s0; location s1; init s0; edge s0 -> s1 sync c! emit {a}; }";
    static final String SENDER_B = "automaton B { location t0; location t1; location t2; init t0;"
            + " edge t0 -> t1 sync c! emit {b}; edge t0 -> t2 sync c? emit {d}; }";
    static final String RECEIVER_C = "automaton C { location u0; location u1; init u0;"
            + " edge u0 -> u1 sync c? emit {e}; }";
    static final String THREE_HEAD = "network N { events a, b, d, e; clocks ; channels c; ";
    /** Two senders and two receivers of one channel in three automata. */
    public static final String THREE_ON_ONE_CHANNEL = THREE_HEAD + SENDER_A + SENDER_B + RECEIVER_C + " }";
    /** A graph with a state that has no successor. */
    public static final String NO_SUCCESSOR = "network N { events ; clocks x; automaton A {"
            + " location l inv x <= 1; location m inv x <= 0; init l; edge l -> m guard x >= 1; } }";
    /** A handshake and an edge that lead to one state. */
    public static final String HANDSHAKE_AND_EDGE = "network N { events ; clocks ; channels c;"
            + " automaton A { location l; init l; edge l -> l sync c!; edge l -> l; }"
            + " automaton B { location u; init u; edge u -> u sync c?; } }";
    /** Every name is a keyword of the language, or that of a state in the file written from the graph. */
    public static final String KEYWORDS = "network N { events state, edge; clocks inf, q0; automaton dtg {"
            + " location props inv inf <= 1; location init; init props;"
            + " edge props -> init guard q0 >= 1 emit {state, edge}; } }";
    /** The component files A and B of two components with propositions. */
    public static final List<String> TWO_COMPONENTS = List.of(
            "loc: 0 prop: P Q trans: TRUE => a ; ; goto 1 loc: 1 prop: P", "loc: 0 prop: P R");
    /**
     * The component files A and B, whose clocks are declared in another order than that of their use; the
     * clock a is not used.
     */
    public static final List<String> CLOCK_ORDER = List.of(
            "#clocks a b loc: 0 prop: Z invar: b <= 1 trans: b = 1 => go ; ; goto 1 loc: 1 prop: Y",
            "#clocks d c loc: 0 prop: X Z invar: c <= 2 and d <= 3");
    static final Path METRO = Path.of(System.getProperty("ctphi.repository"), "fixtures", "kronos", "METRO");
    /** The files of a group of two components, the second with a warning. */
    public static final List<Path> METRO_FILES = List.of(METRO.resolve("swcA.tg"), METRO.resolve("swcB.tg"));

    /** The networks of one file or group, open until this object is closed. */
    record Input(List<Accounted> held, Network network) implements AutoCloseable {

        /** Returns the composed graph, which the caller closes. */
        ComposedGraph compose(Budget budget) {
            return NetworkComposer.compose(network, budget);
        }

        /**
         * Returns the dump of the graph composed within an unlimited budget, after checking that the graph is
         * read back unchanged from the file written from it.
         */
        List<String> dump() {
            Budget budget = Budget.unlimited();
            List<String> lines = new ArrayList<>();
            try (ComposedGraph composed = compose(budget)) {
                ComposedDump.dump(network, composed, lines);
                ComposedFiles.checkReadingBack(network, composed);
                assertEquals(0, composed.graph().initialState().getAsInt());
                assertEquals(composed.graph().stateCount(), budget.claimedStates());
            }
            assertEquals(0, budget.accountedMemory());
            return lines;
        }

        @Override
        public void close() {
            held.forEach(Accounted::close);
        }
    }

    private Composed() {
    }

    /** Reads the first network of the given files. */
    static Input read(List<Path> paths, Budget budget) {
        List<Accounted> held = new ArrayList<>();
        try {
            return new Input(held, ComposedDump.read(paths, budget, held).get(0).network());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads the first network of a model file given as a text. */
    static Input read(String text, Budget budget) {
        try {
            Path file = Files.createTempFile("model", ".ctm");
            try {
                Files.write(file, text.getBytes(StandardCharsets.UTF_8));
                return read(List.of(file), budget);
            } finally {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the dump of the network of a model file given as a text. */
    static List<String> dump(String text) {
        try (Input input = read(text, Budget.unlimited())) {
            return input.dump();
        }
    }

    /**
     * Returns the complete dump of a graph with a valid start in its short form.
     *
     * @param size {@code STATES/EDGES}
     * @param constraints {@code closed} or {@code open}
     * @param caps the caps as in the dump
     * @param propositions the propositions as in the dump
     * @param rows for each state {@code LOCATIONS; VALUES; {EVENTS}; SUCCESSORS}, or with {@code {OTHER
     *     PROPOSITIONS}} after the events if they are more than the locations; a successor is {@code T
     *     STATE} for a tick and {@code S STATE [ORIGINS]} for a step, and they are separated by commas
     */
    static List<String> graph(String size, String constraints, String caps, String propositions, String... rows) {
        List<String> states = new ArrayList<>();
        List<String> edges = new ArrayList<>();
        for (int k = 0; k < rows.length; k++) {
            String[] parts = (rows[k] + " ").split(";", -1);
            assertEquals(4, parts.length, rows[k]);
            String locations = parts[0].trim();
            Set<String> names = ComposedDump.sorted();
            names.addAll(List.of(locations.split(",")));
            String events = parts[2].trim();
            states.add("state " + k + " (" + locations + ") (" + parts[1].trim() + ") "
                    + (events.contains("} {") ? events : events + " {" + String.join(",", names) + "}"));
            for (String successor : parts[3].trim().split(", ")) {
                if (!successor.isEmpty()) {
                    String[] words = successor.replaceAll("[\\[\\]]", "").split(" ", 3);
                    edges.add("edge " + k + " " + words[1]
                            + (words[0].equals("T") ? " tick" : " step " + words[2]));
                }
            }
        }
        assertEquals(size, states.size() + "/" + edges.size(), "the example's own size");
        List<String> lines = new ArrayList<>(List.of("start valid", "constraints " + constraints,
                ("caps " + caps).trim(), "propositions " + propositions,
                "states " + states.size() + " edges " + edges.size()));
        lines.addAll(states);
        lines.addAll(edges);
        return lines;
    }
}
