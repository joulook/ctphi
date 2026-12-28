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

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.api.NetworkComposer;
import io.github.joulook.ctphi.syntax.api.ComponentFile;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.NetworkStep;
import io.github.joulook.ctphi.syntax.api.TgReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * The canonical dump of the composed graph of a network, by which tests compare it with an expected
 * graph. Test-only; not part of the tool.
 *
 * <p>The lines are: {@code start valid} or {@code start invalid}; {@code constraints closed} or {@code
 * constraints open}; {@code caps NAME=CAP ...}; {@code propositions NAME ...} in the order of their
 * numbers; {@code states N edges M}; for each state {@code state K (LOCATIONS) (VALUES) {EVENTS} {OTHER
 * PROPOSITIONS}}, the sets in code-point order, or {@code state 0 invalid} for an invalid start; and for
 * each edge {@code edge FROM TO tick} or {@code edge FROM TO step ORIGIN ...}, an origin {@code I:E} or
 * {@code I:E+J:F} with the numbers of automata and of their edges.
 */
final class ComposedDump {

    private ComposedDump() {
    }

    /**
     * Reads one model file, or a group of component files, and dumps the composed graph of each network,
     * with {@code limit states} in its place if it has more states than allowed.
     *
     * @param paths one {@code .ctm} file, or the {@code .tg} files of a group
     * @param stateLimit the largest number of states of one graph
     * @param out where the lines go
     * @throws IOException if a file cannot be read
     * @throws IllegalArgumentException if a file has an error or declares no network
     */
    static void dump(List<Path> paths, long stateLimit, List<String> out) throws IOException {
        List<Accounted> held = new ArrayList<>();
        try {
            for (NetworkDeclaration declaration : read(paths, Budget.unlimited(), held)) {
                try (ComposedGraph composed = NetworkComposer.compose(declaration.network(),
                        new Budget(stateLimit, Budget.NO_LIMIT, Budget.NO_LIMIT, () -> 0))) {
                    dump(declaration.network(), composed, out);
                } catch (LimitExceeded e) {
                    if (e.kind() != LimitExceeded.Kind.STATES) {
                        throw e;
                    }
                    out.add("limit states");
                }
            }
        } finally {
            held.forEach(Accounted::close);
        }
    }

    /**
     * Reads the networks of one model file or of a group of component files.
     *
     * @param paths the files
     * @param budget the budget
     * @param held takes the results to close
     * @return the declarations, at least one
     * @throws IOException if a file cannot be read
     */
    static List<NetworkDeclaration> read(List<Path> paths, Budget budget, List<Accounted> held) throws IOException {
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<ModelDeclaration> declarations = new ArrayList<>();
        if (paths.get(0).toString().endsWith(".ctm")) {
            ModelFile file = ModelReader.readCtm(paths.get(0), paths.get(0).toString(), budget, diagnostics::add);
            held.add(file);
            declarations.addAll(file.declarations());
        } else {
            List<ComponentFile> files = new ArrayList<>();
            for (Path path : paths) {
                ComponentFile file = TgReader.readTg(path, path.toString(), budget, diagnostics::add);
                held.add(file);
                files.add(file);
            }
            ModelDeclaration network = NetworkStep.run(files, "system", budget, diagnostics::add);
            held.add(network);
            declarations.add(network);
        }
        if (diagnostics.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR)) {
            throw new IllegalArgumentException(paths + ": " + diagnostics);
        }
        List<NetworkDeclaration> networks = declarations.stream().filter(NetworkDeclaration.class::isInstance)
                .map(NetworkDeclaration.class::cast).toList();
        if (networks.isEmpty()) {
            throw new IllegalArgumentException(paths + ": no network");
        }
        return networks;
    }

    /**
     * Dumps the composed graph of a network.
     *
     * @param network the network
     * @param composed its composed graph
     * @param out where the lines go
     */
    static void dump(Network network, ComposedGraph composed, List<String> out) {
        Dtg graph = composed.graph();
        out.add("start " + (composed.invalidStart() ? "invalid" : "valid"));
        out.add("constraints " + (composed.closedConstraints() ? "closed" : "open"));
        StringBuilder caps = new StringBuilder("caps");
        for (int clock = 0; clock < composed.clockCount(); clock++) {
            caps.append(' ').append(network.clock(clock)).append('=').append(composed.clockCap(clock));
        }
        out.add(caps.toString());
        StringBuilder names = new StringBuilder("propositions");
        for (int p = 0; p < graph.propositionCount(); p++) {
            names.append(' ').append(graph.propositionName(p));
        }
        out.add(names.toString());
        out.add("states " + graph.stateCount() + " edges " + graph.edgeCount());
        for (int state = 0; state < graph.stateCount(); state++) {
            out.add("state " + state + " " + (composed.invalidStart() ? "invalid" : state(network, composed, state)));
        }
        for (int state = 0; state < graph.stateCount(); state++) {
            for (int edge = graph.edgeStart(state); edge < graph.edgeEnd(state); edge++) {
                out.add("edge " + state + " " + graph.target(edge) + edge(composed, edge));
            }
        }
    }

    private static String state(Network network, ComposedGraph composed, int state) {
        List<String> locations = new ArrayList<>();
        for (int a = 0; a < composed.automatonCount(); a++) {
            Automaton automaton = network.automaton(a);
            String text = automaton.location(composed.location(state, a));
            locations.add(automaton.locationForm() == Automaton.LocationForm.NAMED ? text
                    : automaton.name() + "@" + text);
        }
        List<String> values = new ArrayList<>();
        for (int clock = 0; clock < composed.clockCount(); clock++) {
            values.add(String.valueOf(composed.clockValue(state, clock)));
        }
        TreeSet<String> events = sorted();
        TreeSet<String> others = sorted();
        Dtg graph = composed.graph();
        int label = graph.label(state);
        for (int i = 0; i < graph.labelSize(label); i++) {
            int proposition = graph.labelElement(label, i);
            (proposition < composed.eventCount() ? events : others).add(graph.propositionName(proposition));
        }
        return "(" + String.join(",", locations) + ") (" + String.join(",", values) + ") {"
                + String.join(",", events) + "} {" + String.join(",", others) + "}";
    }

    /** Returns an empty set of names in code-point order. */
    static TreeSet<String> sorted() {
        return new TreeSet<>((left, right) -> Arrays.compare(left.codePoints().toArray(),
                right.codePoints().toArray()));
    }

    private static String edge(ComposedGraph composed, int edge) {
        long duration = composed.isTick(edge) ? 1 : 0;
        if (composed.graph().lowerLong(edge) != duration || composed.graph().upperLong(edge) != duration
                || composed.graph().isUpperInfinite(edge)) {
            throw new AssertionError("edge " + edge + " has a wrong duration");
        }
        StringBuilder text = new StringBuilder(composed.isTick(edge) ? " tick" : " step");
        for (int origin = composed.firstOrigin(edge); origin >= 0; origin = composed.nextOrigin(edge, origin)) {
            text.append(' ').append(composed.automatonOf(origin)).append(':').append(composed.edgeOf(origin));
            if (composed.partnerAutomatonOf(origin) >= 0) {
                text.append('+').append(composed.partnerAutomatonOf(origin)).append(':')
                        .append(composed.partnerEdgeOf(origin));
            }
        }
        return text.toString();
    }
}
