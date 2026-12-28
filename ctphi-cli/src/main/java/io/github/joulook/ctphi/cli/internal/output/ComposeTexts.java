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

package io.github.joulook.ctphi.cli.internal.output;

import io.github.joulook.ctphi.cli.internal.Diagnostics;
import io.github.joulook.ctphi.cli.internal.report.Guarantee;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.JsonWriter;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.MessageNames;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The texts of a run of {@code compose}: the first lines of the model file and the lines for the user. */
final class ComposeTexts {

    private static final String TITLE = "// Discrete timed graph of the network ";
    private static final String TITLE_END = ", written by 'ctphi compose'.";
    private static final String SOURCE = "//   ";
    private static final String COMMENT = "// ";
    private static final String COLON = ": ";

    private ComposeTexts() {
    }

    /**
     * Returns the first lines of the model file: what it is, the names of the input files without their
     * directories, and what a reader has to know about the graph.
     *
     * @param inputs the model files, in command-line order
     * @param components whether they are component files
     * @param network the name of the network
     * @param invalidStart whether the start of the graph is invalid
     * @param storage where each line is reserved, with its slot, before it is made
     * @param meter counts the characters
     * @return the lines, in printable ASCII
     */
    static List<String> header(List<InputFile> inputs, boolean components, String network, boolean invalidStart,
            Reservation storage, Budget.Meter meter) {
        List<String> lines = new ArrayList<>();
        charge(storage, meter, (long) TITLE.length() + network.length() + TITLE_END.length());
        lines.add(TITLE + network + TITLE_END);
        add(lines, "// Source files, in command-line order:", storage, meter);
        for (InputFile input : inputs) {
            String name = Path.of(input.path()).getFileName().toString();
            long[] length = {0};
            writeQuoted(name, new Writer() {
                @Override
                public void write(char[] characters, int offset, int count) {
                    length[0] += count;
                }

                @Override
                public void flush() {
                    // Nothing is kept.
                }

                @Override
                public void close() {
                    // Nothing is held.
                }
            });
            charge(storage, meter, SOURCE.length() + length[0]);
            StringWriter line = new StringWriter().append(SOURCE);
            writeQuoted(name, line);
            lines.add(line.toString());
        }
        if (invalidStart) {
            add(lines, "// The initial state of the network violates its invariant; the graph is one state without"
                    + " label and edges.", storage, meter);
        }
        if (components) {
            add(lines, "// The components are composed by ctphi's own rule: a step is one edge of one component or one"
                    + " handshake of two.", storage, meter);
            add(lines, "// Kronos also lets independent edges of several components move together, so its product can"
                    + " differ.", storage, meter);
        }
        for (Guarantee guarantee : List.of(Guarantee.COMPOSED_GRAPH_NO_DENSE_VERDICT,
                Guarantee.NETWORK_TICK_SEMANTICS)) {
            String id = guarantee.id();
            String description = guarantee.description();
            charge(storage, meter, (long) COMMENT.length() + id.length() + COLON.length() + description.length());
            lines.add(COMMENT + id + COLON + description);
        }
        return lines;
    }

    /** Adds a line that is a constant of the program. */
    private static void add(List<String> lines, String line, Reservation storage, Budget.Meter meter) {
        charge(storage, meter, line.length());
        lines.add(line);
    }

    /** Reserves and counts one line of the header. */
    private static void charge(Reservation storage, Budget.Meter meter, long length) {
        storage.add(Estimates.SLOT + Estimates.string(Math.toIntExact(length)));
        meter.add(length);
    }

    /** Writes a text in double quotes, in the ASCII form that the reports use for a string. */
    private static void writeQuoted(String text, Writer out) {
        try {
            new JsonWriter(out).value(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Returns the lines that tell the user what was written.
     *
     * @param output the model file
     * @param network the name of the network
     * @param name the name of the graph written
     * @param graph the graph
     * @return one line, or two if the start is invalid
     */
    static List<String> summary(Path output, String network, String name, ComposedGraph graph) {
        int states = graph.graph().stateCount();
        int edges = graph.graph().edgeCount();
        String line = "wrote " + Diagnostics.quotePath(output.toString()) + ": network '" + MessageNames.cut(network)
                + "' composed" + (name.equals(network) ? "" : " as '" + MessageNames.cut(name) + "'") + ", " + states
                + (states == 1 ? " state, " : " states, ") + edges + (edges == 1 ? " edge, " : " edges, ")
                + (graph.closedConstraints() ? "constraints closed" : "constraints not closed");
        return graph.invalidStart() ? List.of(line, "the initial state of the network violates its invariant; the model"
                + " has one state without label") : List.of(line);
    }

    /**
     * Returns the line of a diagnostic: the file and the position, as far as it has them, then its severity,
     * code and message.
     *
     * @param diagnostic the diagnostic
     * @return the line, without the name of the program
     */
    static String line(Diagnostic diagnostic) {
        StringBuilder line = new StringBuilder();
        if (diagnostic.file() != null) {
            line.append(Diagnostics.quotePath(diagnostic.file()));
            if (diagnostic.line() > 0) {
                line.append(':').append(diagnostic.line()).append(':').append(diagnostic.column());
            }
            line.append(": ");
        }
        return line.append(diagnostic.severity() == Diagnostic.Severity.ERROR ? "error " : "warning ")
                .append(diagnostic.code()).append(": ").append(Diagnostics.oneLine(diagnostic.message())).toString();
    }
}
