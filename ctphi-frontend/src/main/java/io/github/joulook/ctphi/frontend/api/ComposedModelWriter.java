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

package io.github.joulook.ctphi.frontend.api;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.Reservation;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * Writes a composed graph as a model file with one {@code dtg}.
 *
 * <p>The text is ASCII, and every line ends with a line feed. It has, in this order:
 *
 * <ul>
 *   <li>the header lines that the caller gives, and four lines on how to read the other comments;
 *   <li>the events of the network, then the other propositions of the graph, in the order of their numbers;
 *   <li>the states, named {@code q0}, {@code q1}, ... by their numbers, each with its label in the order of
 *       the numbers, and as a comment its clock values: {@code x=2} for a value below the cap and {@code
 *       x>2} for the cap 3. The state of an invalid start has neither;
 *   <li>the edges in the order of the graph: {@code [1,1]} for a tick and {@code [0,0]} for a step, which has its
 *       origins as a comment: {@code A:1} for the first edge of automaton A, {@code A:1+B:2} for a
 *       handshake, the sending edge first. Edges are counted from 1 in each automaton;
 *   <li>the initial state {@code q0}.
 * </ul>
 */
public final class ComposedModelWriter {

    private static final int BYTES = 8192;
    private static final int CHARS = 1024;
    /** The two buffers with their headers. */
    private static final long BUFFERS = 16 + BYTES + 16 + 2L * CHARS;

    private static final String[] HOW_TO_READ = {
        "// A state's label holds the events of the step that led to it, the location of each automaton,"
            + " and propositions.",
        "// The clock values of a state follow it: x=2 is the value 2; x>2 any value above 2, the largest"
            + " constant for x.",
        "// Edges: [1,1] lets one time unit pass; [0,0] is a step. A:1 is the first edge of automaton A as written,",
        "// A:1+B:2 a handshake of a sending and a receiving edge; a comma separates steps with the same result."
    };

    private final OutputStream out;
    private final Budget.Meter meter;
    private final byte[] bytes = new byte[BYTES];
    private final char[] chars = new char[CHARS];
    private int length;

    private ComposedModelWriter(OutputStream out, Budget.Meter meter) {
        this.out = out;
        this.meter = meter;
    }

    /**
     * Writes a graph. Nothing is closed, and the stream is not flushed. The stream gets blocks of 8,192
     * bytes and a last one with the rest.
     *
     * <p>The work is one unit for each character of the header, which is checked first, and then one for
     * each character written. The method reserves 10,272 bytes for its two buffers, whatever the size of the
     * graph and of the names, and has given them back when it returns or throws.
     *
     * @param graph the composed graph
     * @param network its network, for the names of clocks and automata
     * @param name the name of the {@code dtg}
     * @param header the first lines of the file, each a comment of printable ASCII characters without a line end
     * @param out where the bytes go
     * @param budget the budget
     * @throws IOException if the stream throws it; a part of the text may have been written
     * @throws NullPointerException if an argument or a header line is null
     * @throws IllegalStateException if the graph or the network is closed
     * @throws IllegalArgumentException if the graph and the network do not have the same number of clocks and of
     *     automata, {@code name} is not a name, or a header line has another character; nothing is written then
     * @throws LimitExceeded if the time limit is reached, or the memory limit does not allow the buffers
     * @throws Interrupted if the budget is interrupted
     */
    public static void write(ComposedGraph graph, Network network, String name, List<String> header, OutputStream out,
            Budget budget) throws IOException {
        requireNonNull(graph, "graph");
        requireNonNull(network, "network");
        requireNonNull(name, "name");
        requireNonNull(header, "header");
        requireNonNull(out, "out");
        requireNonNull(budget, "budget");
        if (graph.isClosed() || network.isClosed()) {
            throw new IllegalStateException("the graph or the network is closed");
        }
        if (graph.clockCount() != network.clockCount() || graph.automatonCount() != network.automatonCount()) {
            throw new IllegalArgumentException("the graph is not that of the network");
        }
        if (!Name.isName(name)) {
            throw new IllegalArgumentException("not a name");
        }
        Budget.Meter meter = budget.meter();
        for (String line : header) {
            requireNonNull(line, "header line");
            meter.add(line.length());
            for (int i = 0; i < line.length(); i++) {
                if (line.charAt(i) < ' ' || line.charAt(i) > '~') {
                    throw new IllegalArgumentException("a header line has a character that is not printable ASCII");
                }
            }
        }
        Reservation buffers = budget.reserve(BUFFERS);
        try {
            ComposedModelWriter writer = new ComposedModelWriter(out, meter);
            for (String line : header) {
                writer.line(line);
            }
            for (String line : HOW_TO_READ) {
                writer.line(line);
            }
            writer.model(graph, network, name);
            writer.handDown();
        } finally {
            buffers.close();
        }
    }

    private static void requireNonNull(Object argument, String what) {
        if (argument == null) {
            throw new NullPointerException(what);
        }
    }

    private void model(ComposedGraph composed, Network network, String name) throws IOException {
        Dtg graph = composed.graph();
        text("dtg ");
        text(name);
        line(" {");
        propositions("  events", graph, 0, composed.eventCount());
        propositions("  props", graph, composed.eventCount(), graph.propositionCount());
        for (int state = 0; state < graph.stateCount(); state++) {
            text("  state q");
            number(state);
            if (!composed.invalidStart()) {
                label(graph, graph.label(state));
            }
            text(";");
            if (!composed.invalidStart()) {
                clocks(composed, network, state);
            }
            line("");
        }
        for (int state = 0; state < graph.stateCount(); state++) {
            for (int edge = graph.edgeStart(state); edge < graph.edgeEnd(state); edge++) {
                text("  edge q");
                number(state);
                text(" -> q");
                number(graph.target(edge));
                if (composed.isTick(edge)) {
                    text(" [1,1];");
                } else {
                    text(" [0,0];");
                    origins(composed, network, edge);
                }
                line("");
            }
        }
        line("  init q0;");
        line("}");
    }

    private void propositions(String keyword, Dtg graph, int from, int to) throws IOException {
        text(keyword);
        for (int proposition = from; proposition < to; proposition++) {
            text(proposition == from ? " " : ", ");
            text(graph.propositionName(proposition));
        }
        line(";");
    }

    private void label(Dtg graph, int label) throws IOException {
        text(" {");
        for (int i = 0; i < graph.labelSize(label); i++) {
            if (i > 0) {
                text(", ");
            }
            text(graph.propositionName(graph.labelElement(label, i)));
        }
        text("}");
    }

    private void clocks(ComposedGraph composed, Network network, int state) throws IOException {
        for (int clock = 0; clock < composed.clockCount(); clock++) {
            text(clock == 0 ? " // " : ", ");
            text(network.clock(clock));
            int value = composed.clockValue(state, clock);
            boolean capped = value == composed.clockCap(clock);
            text(capped ? ">" : "=");
            number(capped ? value - 1 : value);
        }
    }

    private void origins(ComposedGraph composed, Network network, int edge) throws IOException {
        int first = composed.firstOrigin(edge);
        for (int origin = first; origin >= 0; origin = composed.nextOrigin(edge, origin)) {
            text(origin == first ? " // " : ", ");
            origin(network, composed.automatonOf(origin), composed.edgeOf(origin));
            if (composed.partnerAutomatonOf(origin) >= 0) {
                text("+");
                origin(network, composed.partnerAutomatonOf(origin), composed.partnerEdgeOf(origin));
            }
        }
    }

    private void origin(Network network, int automaton, int edge) throws IOException {
        text(network.automaton(automaton).name());
        text(":");
        number(edge + 1L);
    }

    private void line(String text) throws IOException {
        text(text);
        text("\n");
    }

    /** Writes a text in pieces no longer than the buffer of characters, each counted before it is copied. */
    private void text(String text) throws IOException {
        for (int from = 0; from < text.length(); from += CHARS) {
            int size = Math.min(CHARS, text.length() - from);
            meter.add(size);
            text.getChars(from, from + size, chars, 0);
            for (int i = 0; i < size; i++) {
                put(chars[i]);
            }
        }
    }

    /** Writes a number, not negative, in decimal digits, without making a text of it. */
    private void number(long value) throws IOException {
        long unit = 1;
        while (value / unit >= 10) {
            unit *= 10;
        }
        for (; unit > 0; unit /= 10) {
            meter.tick();
            put((char) ('0' + value / unit % 10));
        }
    }

    private void put(char character) throws IOException {
        bytes[length++] = (byte) character;
        if (length == BYTES) {
            handDown();
        }
    }

    private void handDown() throws IOException {
        if (length > 0) {
            int size = length;
            length = 0;
            out.write(bytes, 0, size);
        }
    }
}
