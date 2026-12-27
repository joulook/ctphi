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
import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.GuardAtom;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.syntax.api.ComponentFile;
import io.github.joulook.ctphi.syntax.api.NetworkStep;
import io.github.joulook.ctphi.syntax.api.TgReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * The canonical dump of what the readers make of {@code .tg} component files and of the network of a
 * group of them, compared with the dump of the independent reader in {@code oracles/}. Test-only; not
 * part of the tool.
 *
 * <p>One file: {@code file parsed} or {@code file failed}; its diagnostics as {@code diag LINE:COLUMN
 * CODE}, sorted, {@code 0:0} without a line; then {@code invalid} if there is no automaton, otherwise
 * {@code component NAME}, the lists {@code clocks}, {@code channels}, {@code events} and {@code props},
 * {@code location TEXT {PROPS} [BOUNDS]} for each location, {@code initial TEXT}, and {@code edge SOURCE
 * GUARD {EVENTS} CHANNEL {RESETS} TARGET} for each edge. A set is written in code-point order; {@code -}
 * means none.
 *
 * <p>A group: {@code file INDEX} and the dump of each file; then {@code network skipped} if a file was not
 * parsed, otherwise {@code network accepted} or {@code network invalid}, the diagnostics across the files
 * as {@code diag INDEX LINE:COLUMN CODE}, and for an accepted network its lists, and for each component
 * the network's numbers of its names and the direction of each of its channels.
 */
final class ComponentDump {

    /** Compares names by their code points. */
    private static final Comparator<String> CODE_POINTS = (left, right) -> Arrays.compare(
            left.codePoints().toArray(), right.codePoints().toArray());

    /** The order of the diagnostics of one file. */
    private static final Comparator<Diagnostic> ORDER = Comparator.comparingLong(Diagnostic::line)
            .thenComparingLong(Diagnostic::column).thenComparing(Diagnostic::code);

    private ComponentDump() {
    }

    /**
     * Dumps one file, read with an unlimited budget.
     *
     * @param path the file; its name gives the name of the component
     * @param out where the lines go
     * @throws IOException if the file cannot be read
     */
    static void dump(Path path, List<String> out) throws IOException {
        read(path, Budget.unlimited(), out).close();
    }

    /**
     * Dumps the files of one group and the network of them, read with an unlimited budget.
     *
     * @param paths the files, all different
     * @param out where the lines go
     * @throws IOException if a file cannot be read
     */
    static void network(List<Path> paths, List<String> out) throws IOException {
        Budget budget = Budget.unlimited();
        List<ComponentFile> files = new ArrayList<>();
        List<Accounted> held = new ArrayList<>();
        try {
            boolean parsed = true;
            for (int i = 0; i < paths.size(); i++) {
                out.add("file " + i);
                ComponentFile file = read(paths.get(i), budget, out);
                held.add(file);
                files.add(file);
                parsed &= file.parsed();
            }
            if (!parsed) {
                out.add("network skipped");
                return;
            }
            List<Diagnostic> diagnostics = new ArrayList<>();
            ModelDeclaration declaration = NetworkStep.run(files, "system", budget, diagnostics::add);
            held.add(declaration);
            boolean accepted = declaration instanceof NetworkDeclaration;
            out.add(accepted ? "network accepted" : "network invalid");
            List<String> labels = paths.stream().map(Path::toString).toList();
            diagnostics.sort(Comparator.comparingInt((Diagnostic d) -> labels.indexOf(d.file()))
                    .thenComparing(ORDER));
            for (Diagnostic d : diagnostics) {
                out.add("diag " + labels.indexOf(d.file()) + " " + place(d));
            }
            if (accepted) {
                network(((NetworkDeclaration) declaration).network(), true, out);
            }
        } finally {
            for (Accounted result : held) {
                result.close();
            }
        }
    }

    private static String place(Diagnostic d) {
        return d.line() + ":" + d.column() + " " + d.code();
    }

    private static ComponentFile read(Path path, Budget budget, List<String> out) throws IOException {
        List<Diagnostic> diagnostics = new ArrayList<>();
        ComponentFile file = TgReader.readTg(path, path.toString(), budget, diagnostics::add);
        out.add("file " + (file.parsed() ? "parsed" : "failed"));
        diagnostics.sort(ORDER);
        for (Diagnostic d : diagnostics) {
            out.add("diag " + place(d));
        }
        Optional<Automaton> automaton = file.automaton();
        if (automaton.isPresent()) {
            automaton(automaton.get(), false, out);
        } else {
            out.add("invalid");
        }
        return file;
    }

    /**
     * Dumps a network that a model file declares: {@code network NAME}; for each automaton {@code
     * locations named} or {@code locations numbered}, then its lines as for a component, with {@code !}
     * or {@code ?} after the channel of an edge that sends or receives; then the lists of the network and
     * the network's numbers of the names of each automaton.
     *
     * @param declaration the declaration
     * @param out where the lines go
     */
    static void declared(NetworkDeclaration declaration, List<String> out) {
        out.add("network " + declaration.name().text());
        Network network = declaration.network();
        for (int i = 0; i < network.automatonCount(); i++) {
            Automaton a = network.automaton(i);
            out.add("locations " + a.locationForm().name().toLowerCase(Locale.ROOT));
            automaton(a, true, out);
        }
        network(network, false, out);
    }

    /**
     * Dumps an automaton; with {@code directed} the channel of an edge is followed by its direction,
     * which is written {@code *} if the edge does not say it.
     */
    private static void automaton(Automaton a, boolean directed, List<String> out) {
        out.add("component " + a.name());
        out.add(list("clocks", a.clockCount(), a::clock));
        out.add(list("channels", a.channelCount(), a::channel));
        out.add(list("events", a.eventCount(), a::event));
        out.add(list("props", a.propositionCount(), a::proposition));
        for (int i = 0; i < a.locationCount(); i++) {
            int location = i;
            List<String> bounds = new ArrayList<>();
            for (int b = 0; b < a.boundCount(location); b++) {
                bounds.add(a.clock(a.boundClock(location, b)) + (a.boundStrict(location, b) ? "<" : "<=")
                        + a.boundConstant(location, b));
            }
            out.add("location " + a.location(location) + " "
                    + set(a.labelSize(location), n -> a.proposition(a.label(location, n))) + " ["
                    + String.join(",", bounds) + "]");
        }
        out.add("initial " + a.location(a.initialLocation()));
        for (int i = 0; i < a.edgeCount(); i++) {
            int edge = i;
            int channel = a.channelOf(edge);
            String sign = !directed || channel == Automaton.NO_CHANNEL ? "" : sign(a.direction(edge));
            out.add("edge " + a.location(a.source(edge)) + " " + a.guard(edge).map(g -> guard(g, a)).orElse("-") + " "
                    + set(a.emissionCount(edge), n -> a.event(a.emission(edge, n))) + " "
                    + (channel == Automaton.NO_CHANNEL ? "-" : a.channel(channel)) + sign + " "
                    + set(a.resetCount(edge), n -> a.clock(a.reset(edge, n))) + " " + a.location(a.target(edge)));
        }
    }

    private static String sign(Automaton.Direction direction) {
        return switch (direction) {
            case SEND -> "!";
            case RECEIVE -> "?";
            case EITHER -> "*";
        };
    }

    private static void network(Network network, boolean directions, List<String> out) {
        out.add(list("clocks", network.clockCount(), network::clock));
        out.add(list("channels", network.channelCount(), network::channel));
        out.add(list("events", network.eventCount(), network::event));
        out.add(list("props", network.propositionCount(), network::proposition));
        for (int i = 0; i < network.automatonCount(); i++) {
            int index = i;
            Automaton a = network.automaton(index);
            out.add(map(index, "clocks", a.clockCount(), n -> network.clockNumber(index, n)));
            out.add(map(index, "channels", a.channelCount(), n -> network.channelNumber(index, n)));
            out.add(map(index, "events", a.eventCount(), n -> network.eventNumber(index, n)));
            out.add(map(index, "props", a.propositionCount(), n -> network.propositionNumber(index, n)));
            if (directions) {
                out.add(list("directions " + index, a.channelCount(),
                        n -> network.channelDirection(index, n).name().toLowerCase(Locale.ROOT)));
            }
        }
    }

    private static String map(int index, String kind, int count, IntUnaryOperator number) {
        return list("map " + index + " " + kind, count, n -> String.valueOf(number.applyAsInt(n)));
    }

    private static String list(String keyword, int count, IntFunction<String> item) {
        StringBuilder text = new StringBuilder(keyword);
        for (int n = 0; n < count; n++) {
            text.append(' ').append(item.apply(n));
        }
        return text.toString();
    }

    private static String set(int count, IntFunction<String> item) {
        TreeSet<String> names = new TreeSet<>(CODE_POINTS);
        for (int n = 0; n < count; n++) {
            names.add(item.apply(n));
        }
        return "{" + String.join(",", names) + "}";
    }

    /** Prints a guard in prefix form without spaces, with an explicit stack. */
    private static String guard(BooleanFormula<GuardAtom> guard, Automaton a) {
        StringBuilder text = new StringBuilder();
        Deque<Object> work = new ArrayDeque<>();
        work.push(guard.root());
        while (!work.isEmpty()) {
            Object item = work.pop();
            if (item instanceof String piece) {
                text.append(piece);
                continue;
            }
            int node = (Integer) item;
            BooleanFormula.Operator operator = guard.operator(node);
            if (operator == BooleanFormula.Operator.ATOM) {
                text.append(atom(guard.atom(node), a));
                continue;
            }
            text.append(operator.name().toLowerCase(Locale.ROOT)).append('(');
            work.push(")");
            if (operator != BooleanFormula.Operator.NOT) {
                work.push(guard.secondOperand(node));
                work.push(",");
            }
            work.push(guard.operand(node));
        }
        return text.toString();
    }

    private static String atom(GuardAtom atom, Automaton a) {
        if (atom instanceof GuardAtom.Constant constant) {
            return Boolean.toString(constant.value());
        }
        GuardAtom.ClockComparison comparison = (GuardAtom.ClockComparison) atom;
        String sign = switch (comparison.comparison()) {
            case LESS -> "<";
            case LESS_OR_EQUAL -> "<=";
            case EQUAL -> "=";
            case GREATER_OR_EQUAL -> ">=";
            case GREATER -> ">";
        };
        return a.clock(comparison.clock()) + sign + comparison.constant();
    }
}
