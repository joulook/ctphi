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

import com.sun.management.HotSpotDiagnosticMXBean;
import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.CheckOption;
import io.github.joulook.ctphi.core.api.Clause;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interval;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Literal;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Positioned;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.StateAtom;
import io.github.joulook.ctphi.core.api.UnavailableDeclaration;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * Measures the reading of large inputs. It prints the compressed-reference setting as the running
 * virtual machine reports it, then, for each input:
 * <ul>
 *   <li>the baseline: the heap in use after a collection while the result of reading an empty file
 *       of the same kind is held;</li>
 *   <li>the time of the read, and the largest accounted total seen by a thread that samples it every
 *       millisecond (a lower bound of the peak, labelled sampled);</li>
 *   <li>the accounted bytes the result keeps, by category, computed from a walk of the held result
 *       that applies the reader's estimates to each structure it finds (see {@link Categories}),
 *       with their sum, whether it equals the budget's total and, if not, the difference;</li>
 *   <li>the heap the result keeps: the heap in use after a collection while the result is held,
 *       less the baseline, and its ratio to the retained accounted bytes;</li>
 *   <li>from a second read with a budget that sees every reservation, the exact peak (the largest
 *       total any reservation reached) and the reservations requested per site that made them,
 *       labelled as requests: they include replaced capacities and released temporaries.</li>
 * </ul>
 * Not a test: run by hand with a directory for the generated inputs and, optionally, the names of
 * the inputs to measure. The name {@code limit} reads 2,500,000 small declarations under a memory
 * limit of 900 MiB and tells whether the read ends at the limit or exhausts the heap first. The
 * program fails at the end if, for any measured input, the categories do not add up to the budget's
 * total.
 */
public final class ReadMeasurement {

    /** The memory limit of the read under a limit: 900 MiB. */
    private static final long LIMIT = 900L << 20;

    private ReadMeasurement() {
    }

    /** A read of one file. */
    @FunctionalInterface
    private interface Read {
        Accounted read(Path path, Budget budget) throws IOException;
    }

    /** Writes one input. */
    @FunctionalInterface
    private interface Writer {
        void write(BufferedWriter out) throws IOException;
    }

    /** An input: how it is written and how it is read. */
    private record Input(Writer writer, Read read) { }

    /**
     * Generates the inputs and measures their reading.
     *
     * @param args the directory for the generated inputs, then the names of the inputs to measure
     *     (all but {@code limit} when none is given)
     * @throws Exception if an input cannot be written or read
     */
    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        Files.createDirectories(directory);
        HotSpotDiagnosticMXBean hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        System.out.printf("heap_max=%d UseCompressedOops_queried=%s jvm_flags_given=%s%n",
                Runtime.getRuntime().maxMemory(), hotSpot.getVMOption("UseCompressedOops").getValue(),
                ManagementFactory.getRuntimeMXBean().getInputArguments());
        Map<String, Input> inputs = inputs();
        List<String> names = args.length > 1 ? List.of(args).subList(1, args.length) : List.copyOf(inputs.keySet());
        Map<String, Long> differences = new LinkedHashMap<>();
        for (String name : names) {
            if (name.equals("limit")) {
                underLimit(directory);
                continue;
            }
            Input input = inputs.get(name);
            if (input == null) {
                throw new IllegalArgumentException("no input " + name);
            }
            long difference = measure(directory, name, input.writer(), input.read());
            if (difference != 0) {
                differences.put(name, difference);
            }
        }
        if (!differences.isEmpty()) {
            throw new IllegalStateException("the categories differ from the budget's total (budget total less "
                    + "their sum): " + differences);
        }
    }

    private static Map<String, Input> inputs() {
        Map<String, Input> inputs = new LinkedHashMap<>();
        int states = 10_000_000;
        inputs.put("chain.ctm", new Input(out -> {
            out.write("dtg M {\n  events a;\n");
            for (int i = 0; i < states; i++) {
                out.write("  state s" + i + (i % 2 == 0 ? " {a};\n" : ";\n"));
            }
            for (int i = 0; i < states; i++) {
                out.write("  edge s" + i + " -> s" + Math.min(i + 1, states - 1) + " [0,1];\n");
            }
            out.write("  init s0;\n}\n");
        }, ReadMeasurement::model));
        inputs.put("declarations.ctm", new Input(out -> {
            for (int i = 0; i < 10_000; i++) {
                out.write("dtg M" + i + " { events a, b; props p; state q {p}; state r; edge q -> r [0,1]; init q; }\n");
            }
        }, ReadMeasurement::model));
        inputs.put("propositions.ctm", new Input(out -> {
            out.write("dtg M {\n  events a;\n  props");
            for (int i = 0; i < 1_000_000; i++) {
                out.write((i == 0 ? " p" : ", p") + i);
            }
            out.write(";\n  state q;\n  init q;\n}\n");
        }, ReadMeasurement::model));
        inputs.put("checks.ctp", new Input(out -> {
            for (int i = 0; i < 100_000; i++) {
                out.write("check C" + i + " on M { sd(a,b,0," + i + ") || clauseR(a,b; trigger true; skip false; "
                        + "left true; within (2,3); target true); }\n");
            }
        }, ReadMeasurement::property));
        inputs.put("undeclared.ctm", new Input(out -> {
            out.write("dtg M {\n  events a;\n  state q;\n");
            for (int i = 0; i < 100_000; i++) {
                out.write("  edge q -> z" + i + " [0,1];\n");
            }
            out.write("  init q;\n}\n");
        }, ReadMeasurement::model));
        inputs.put("long-names.ctm", new Input(out -> {
            String stem = "s".repeat(200);
            out.write("dtg M {\n  events a;\n");
            for (int i = 0; i < 100_000; i++) {
                out.write("  state " + stem + i + ";\n");
            }
            out.write("  init " + stem + "0;\n}\n");
        }, ReadMeasurement::model));
        inputs.put("label-lists.ctm", new Input(out -> {
            StringBuilder labels = new StringBuilder();
            out.write("dtg M {\n  events a;\n  props");
            for (int p = 0; p < 1000; p++) {
                out.write((p == 0 ? " p" : ", p") + p);
                labels.append(p == 0 ? "p" : ", p").append(p);
            }
            out.write(";\n");
            for (int i = 0; i < 2000; i++) {
                out.write("  state q" + i + " {" + labels + "};\n");
            }
            out.write("  init q0;\n}\n");
        }, ReadMeasurement::model));
        inputs.put("operators.ctp", new Input(out -> {
            for (int i = 0; i < 1000; i++) {
                out.write("check C" + i + " on M { ");
                for (int k = 0; k < 1000; k++) {
                    out.write(k % 2 == 0 ? "!se(a) && " : "se(b) || ");
                }
                out.write("se(a); }\n");
            }
        }, ReadMeasurement::property));
        inputs.put("shared-numbers.ctm", new Input(out -> {
            out.write("dtg M {\n  events a;\n  state q;\n");
            for (int i = 0; i < 1_000_000; i++) {
                out.write("  edge q -> q [0, 123456789012345678901234567890];\n");
            }
            out.write("  init q;\n}\n");
        }, ReadMeasurement::model));
        inputs.put("small-declarations.ctm", new Input(ReadMeasurement::smallDeclarations, ReadMeasurement::model));
        inputs.put("short-checks.ctp", new Input(out -> {
            for (int i = 0; i < 1_000_000; i++) {
                out.write("check C" + i + " on M { se(a); }\n");
            }
        }, ReadMeasurement::property));
        inputs.put("long-check-names.ctp", new Input(out -> {
            for (int i = 0; i < 10_000; i++) {
                out.write("check " + String.format("C%059d", i) + " on M { se(a); }\n");
            }
        }, ReadMeasurement::property));
        inputs.put("strongsync.ctp", new Input(out -> {
            out.write("check S on M { strongsync(");
            for (int i = 0; i < 100_000; i++) {
                out.write((i == 0 ? "e" : ", e") + i);
            }
            out.write("; 0); }\n");
        }, ReadMeasurement::property));
        inputs.put("one-formula.ctp", new Input(out -> {
            out.write("check F on M { ");
            for (int k = 0; k < 50_000; k++) {
                out.write("!se(a) && ");
            }
            out.write("se(a); }\n");
        }, ReadMeasurement::property));
        inputs.put("zero-one-numbers.ctp", new Input(out -> {
            for (int i = 0; i < 100_000; i++) {
                out.write("check C" + i + " on M { sd(a,b,0,1) || sd(b,a,1,0); }\n");
            }
        }, ReadMeasurement::property));
        inputs.put("label-heavy.ctm", new Input(out -> {
            out.write("dtg M { events a; state q {a");
            for (int i = 1; i < 10_000_000; i++) {
                out.write(", a");
            }
            out.write("}; init q; }\n");
        }, ReadMeasurement::model));
        networks(inputs);
        return inputs;
    }

    /** Adds the inputs with networks. */
    private static void networks(Map<String, Input> inputs) {
        int million = 1_000_000;
        int many = 100_000;
        inputs.put("network-chain.ctm", new Input(out -> {
            out.write("network N {\n  events a;\n  clocks x;\n  automaton A {\n");
            for (int i = 0; i < million; i++) {
                out.write("    location l" + i + " inv x <= 5;\n");
            }
            out.write("    init l0;\n");
            for (int i = 0; i < million; i++) {
                out.write("    edge l" + i + " -> l" + (i + 1) % million + " guard x > 1 reset x emit {a};\n");
            }
            out.write("  }\n}\n");
        }, ReadMeasurement::model));
        inputs.put("network-automata.ctm", new Input(out -> {
            out.write("network N {\n  events a;\n  clocks x;\n  channels c;\n");
            for (int i = 0; i < many; i++) {
                out.write("  automaton A" + i + " { location l" + i + "; location m" + i + "; init l" + i + "; edge l"
                        + i + " -> m" + i + " guard x > 1 sync c" + (i % 2 == 0 ? "!" : "?") + "; }\n");
            }
            out.write("}\n");
        }, ReadMeasurement::model));
        inputs.put("network-events.ctm", new Input(out -> {
            out.write("network N {\n  events e0");
            for (int i = 1; i < million; i++) {
                out.write(", e" + i);
            }
            out.write(";\n  clocks ;\n  automaton A { location l; init l; }\n}\n");
        }, ReadMeasurement::model));
        inputs.put("network-guard.ctm", new Input(out -> {
            out.write("network N {\n  events ;\n  clocks x;\n  automaton A { location l; init l;\n  edge l -> l guard");
            for (int i = 0; i < million; i++) {
                out.write((i == 0 ? "" : " &&") + (i % 2 == 0 ? " x < 1" : " !x < 1"));
            }
            out.write("; }\n}\n");
        }, ReadMeasurement::model));
        inputs.put("network-clocks.ctm", new Input(out -> {
            out.write("network N {\n  events ;\n  clocks x0");
            for (int i = 1; i < many; i++) {
                out.write(", x" + i);
            }
            out.write(";\n");
            for (int i = 0; i < many; i++) {
                out.write("  automaton A" + i + " { location l" + i + "; init l" + i + "; edge l" + i + " -> l" + i
                        + " reset x" + i + "; }\n");
            }
            out.write("}\n");
        }, ReadMeasurement::model));
        inputs.put("network-long-names.ctm", new Input(out -> {
            String name = "n".repeat(million);
            out.write("network N" + name + " { events e" + name + "; clocks x" + name + "; channels c" + name
                    + "; automaton A" + name + " { location l" + name + "; init l" + name + "; edge l" + name
                    + " -> l" + name + " sync c" + name + "! reset x" + name + " emit {e" + name + "}; } }\n");
        }, ReadMeasurement::model));
    }

    /** Writes 2,500,000 small dtg declarations. */
    private static void smallDeclarations(BufferedWriter out) throws IOException {
        for (int i = 0; i < 2_500_000; i++) {
            out.write("dtg D" + i + "{events a;state q;init q;}\n");
        }
    }

    private static Accounted model(Path path, Budget budget) throws IOException {
        return ModelReader.readCtm(path, budget, diagnostic -> { });
    }

    private static Accounted property(Path path, Budget budget) throws IOException {
        return PropertyReader.readCtp(path, budget, diagnostic -> { });
    }

    /** Returns the heap in use after a collection. */
    private static long heapAfterCollection() {
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /**
     * Returns the heap in use after a collection while the result of reading an empty file of the
     * same kind as {@code name} is held.
     */
    private static long baseline(Path directory, String name, Read read) throws IOException {
        Path empty = directory.resolve(name.endsWith(".ctp") ? "empty.ctp" : "empty.ctm");
        Files.write(empty, new byte[0]);
        try (Accounted result = read.read(empty, Budget.unlimited())) {
            long heap = heapAfterCollection();
            if (result.isClosed()) {
                throw new IllegalStateException("the empty result is closed");
            }
            return heap;
        } finally {
            Files.delete(empty);
        }
    }

    /**
     * The accounted bytes a held result keeps, by category, computed from a walk of the result
     * through its public accessors: each structure found is charged the estimate the reader charges
     * for it. No category is derived from a reported total, so the sum of the categories is an
     * independent account of the budget's total at the retained checkpoint.
     * <ul>
     *   <li>{@code result_objects}: the file result, {@link Estimates#RESULT};</li>
     *   <li>{@code lists}: every retained list, {@link Estimates#list(long)} of its size: the list of
     *       declarations or checks, and the lists inside the checks (options, names, rank items,
     *       spans, offsets);</li>
     *   <li>{@code declarations}: per declaration its object, reservation and name leaf
     *       ({@link Estimates#declaration(int)}); for a dtg declaration also the array of its state
     *       names and each state name ({@link DtgDeclaration#stateNameBytes(int)}); for an invalid
     *       one the array of its vocabulary and each word ({@link InvalidDeclaration#vocabularyBytes(int)});</li>
     *   <li>{@code graphs}: per dtg the bytes the graph accounts itself, plus its fixed part
     *       ({@link Estimates#DTG_FIXED}), which the declaration's reservation holds;</li>
     *   <li>{@code automata}, {@code tables}, {@code locations}, {@code edges} and {@code guards}: the
     *       parts of the automata of the networks, as {@link ComponentMeasurement} computes them;</li>
     *   <li>{@code networks}: per network its object, its tables and the numbers of its automata's names;
     *       {@code extra_names}: the texts of the names that no automaton uses;</li>
     *   <li>{@code check_fixed}: per check {@link Estimates#CHECK_FIXED};</li>
     *   <li>{@code nodes}: {@link Estimates#NODE} per node of a check's tree (the check, each option,
     *       term, rank item, span, interval and state atom other than a proposition), with the
     *       extras of some nodes: {@link Estimates#OPTIONAL} for a check's model,
     *       {@link Estimates#POSITION} for the mode of a {@code time} option and
     *       {@link Estimates#OBJECT} for a proposition;</li>
     *   <li>{@code leaves}: per name {@link Estimates#nameLeaf(int)}; per number
     *       {@link Estimates#NUMBER_LEAF}, plus {@link Estimates#bigValue} beyond {@code long}; per
     *       infinity {@link Estimates#INFINITY_LEAF}; per location atom the values it holds inline
     *       (its component's string, its {@code Ext} and a value beyond {@code long});</li>
     *   <li>{@code formulas}: per formula the storage of its arrays, and the position of each
     *       {@code !} node.</li>
     * </ul>
     */
    private static final class Categories {

        private final Map<String, Long> bytes = new LinkedHashMap<>();

        /** Walks a held result. */
        Categories(Accounted result) {
            if (result instanceof ModelFile model) {
                for (String category : List.of("result_objects", "lists", "declarations", "graphs", "automata",
                        "tables", "locations", "edges", "guards", "networks", "extra_names")) {
                    bytes.put(category, 0L);
                }
                add("result_objects", Estimates.RESULT);
                add("lists", Estimates.list(model.declarations().size()));
                for (ModelDeclaration declaration : model.declarations()) {
                    declaration(declaration);
                }
            } else if (result instanceof PropertyFile property) {
                for (String category : List.of("result_objects", "lists", "check_fixed", "nodes", "leaves",
                        "formulas")) {
                    bytes.put(category, 0L);
                }
                add("result_objects", Estimates.RESULT);
                add("lists", Estimates.list(property.checks().size()));
                for (CheckDeclaration check : property.checks()) {
                    check(check.check());
                }
            } else {
                throw new IllegalArgumentException("not a file result: " + result.getClass().getName());
            }
        }

        /** Returns the bytes by category, in a fixed order. */
        Map<String, Long> bytes() {
            return bytes;
        }

        /** Returns the sum of the categories. */
        long sum() {
            return bytes.values().stream().mapToLong(Long::longValue).sum();
        }

        private void add(String category, long amount) {
            bytes.merge(category, amount, Long::sum);
        }

        private void declaration(ModelDeclaration declaration) {
            add("declarations", Estimates.declaration(declaration.name().text().length()));
            if (declaration instanceof DtgDeclaration dtg) {
                add("declarations", Estimates.ARRAY_HEADER);
                for (int state = 0; state < dtg.dtg().stateCount(); state++) {
                    add("declarations", DtgDeclaration.stateNameBytes(dtg.stateName(state).length()));
                }
                add("graphs", dtg.dtg().accountedBytes() + Estimates.DTG_FIXED);
            } else if (declaration instanceof NetworkDeclaration network) {
                network(network.network());
            } else if (declaration instanceof InvalidDeclaration invalid) {
                add("declarations", Estimates.ARRAY_HEADER);
                for (int word = 0; word < invalid.vocabularySize(); word++) {
                    add("declarations", InvalidDeclaration.vocabularyBytes(invalid.vocabularyName(word).length()));
                }
            } else if (!(declaration instanceof UnavailableDeclaration)) {
                throw new IllegalArgumentException("unknown declaration: " + declaration.getClass().getName());
            }
        }

        private void network(Network network) {
            add("networks", 280 + Estimates.SLOT * ((long) network.clockCount() + network.channelCount()
                    + network.eventCount() + network.propositionCount())
                    + Estimates.roundUp8(4L * network.channelCount()));
            Set<String> clocks = new HashSet<>();
            Set<String> channels = new HashSet<>();
            Set<String> events = new HashSet<>();
            for (int a = 0; a < network.automatonCount(); a++) {
                Automaton automaton = network.automaton(a);
                add("networks", 104 + Estimates.roundUp8(4L * automaton.clockCount())
                        + Estimates.roundUp8(4L * automaton.channelCount())
                        + Estimates.roundUp8(4L * automaton.eventCount()));
                ComponentMeasurement.automaton(automaton, bytes);
                collect(clocks, automaton.clockCount(), automaton::clock);
                collect(channels, automaton.channelCount(), automaton::channel);
                collect(events, automaton.eventCount(), automaton::event);
            }
            extra(clocks, network.clockCount(), network::clock);
            extra(channels, network.channelCount(), network::channel);
            extra(events, network.eventCount(), network::event);
        }

        private static void collect(Set<String> names, int count, IntFunction<String> name) {
            for (int i = 0; i < count; i++) {
                names.add(name.apply(i));
            }
        }

        private void extra(Set<String> used, int count, IntFunction<String> name) {
            for (int i = 0; i < count; i++) {
                if (!used.contains(name.apply(i))) {
                    add("extra_names", Estimates.string(name.apply(i).length()));
                }
            }
        }

        private void check(Check check) {
            add("check_fixed", Estimates.CHECK_FIXED);
            add("nodes", Estimates.NODE);
            names(check.id());
            if (check.model().isPresent()) {
                add("nodes", Estimates.OPTIONAL);
                names(check.model().get());
            }
            list(check.options());
            for (CheckOption option : check.options()) {
                add("nodes", Estimates.NODE);
                if (option instanceof CheckOption.Time) {
                    add("nodes", Estimates.POSITION);
                } else if (option instanceof CheckOption.LabellingBudget budget) {
                    names(budget.e(), budget.f());
                    literals(budget.amount());
                }
            }
            formula(check.formula(), this::term);
        }

        private void term(PropertyTerm term) {
            add("nodes", Estimates.NODE);
            if (term instanceof Member.Sd m) {
                names(m.first(), m.second());
                literals(m.lower(), m.upper());
            } else if (term instanceof Member.Order m) {
                names(m.first(), m.second());
            } else if (term instanceof Member.StrongSync m) {
                names(m.events());
                literals(m.tolerance());
            } else if (term instanceof Member.Rank m) {
                names(m.g(), m.e(), m.f());
                interval(m.interval());
            } else if (term instanceof Member.Oblig m) {
                names(m.e(), m.f());
                interval(m.interval());
            } else if (term instanceof Member.Nn m) {
                names(m.e(), m.f());
                interval(m.interval());
            } else if (term instanceof Member.Card m) {
                names(m.g(), m.e());
            } else if (term instanceof Member.Ranks m) {
                list(m.items());
                for (Member.RankItem item : m.items()) {
                    term(item);
                }
            } else if (term instanceof Member.ReactionIdx m) {
                names(m.stimulus(), m.response());
                literals(m.lower(), m.upper());
            } else if (term instanceof Member.AgeIdx m) {
                names(m.stimulus(), m.response());
                literals(m.lower(), m.upper());
            } else if (term instanceof Member.InsyncIdx m) {
                names(m.stimuli());
                names(m.response());
                literals(m.tolerance());
            } else if (term instanceof Member.Repeat m) {
                names(m.event());
                literals(m.lower(), m.upper(), m.step());
            } else if (term instanceof Member.Arbitrary m) {
                names(m.event());
                list(m.spans());
                for (Member.Span span : m.spans()) {
                    add("nodes", Estimates.NODE);
                    literals(span.min(), span.max());
                }
            } else if (term instanceof Member.Burst m) {
                names(m.event());
                literals(m.length(), m.maximum(), m.minimum());
            } else if (term instanceof Member.Repetition0 m) {
                names(m.event());
                literals(m.lower(), m.upper(), m.step());
            } else if (term instanceof Member.Sporadic0 m) {
                names(m.event());
                literals(m.lower(), m.upper(), m.minimumInterArrival());
            } else if (term instanceof Member.Periodic0 m) {
                names(m.event());
                literals(m.period(), m.minimumInterArrival());
            } else if (term instanceof Member.Pattern m) {
                names(m.event());
                literals(m.period());
                list(m.offsets());
                m.offsets().forEach(this::literals);
                literals(m.jitter(), m.minimumInterArrival());
            } else if (term instanceof Member.Se m) {
                names(m.event());
            } else if (term instanceof Member.Ec m) {
                names(m.stimulus(), m.response());
            } else if (term instanceof Member.Reaction m) {
                names(m.stimulus(), m.response());
                literals(m.lower(), m.upper());
            } else if (term instanceof Member.Age m) {
                names(m.stimulus(), m.response());
                literals(m.lower(), m.upper());
            } else if (term instanceof Member.Outsync m) {
                names(m.stimulus());
                names(m.responses());
                literals(m.tolerance());
            } else if (term instanceof Member.Insync m) {
                names(m.stimuli());
                names(m.response());
                literals(m.tolerance());
            } else if (term instanceof Member.ReactionLocal m) {
                names(m.stimulus(), m.response());
                literals(m.lower(), m.upper());
            } else if (term instanceof Clause.ClauseI c) {
                names(c.e(), c.f());
                formula(c.formula(), this::stateAtom);
            } else if (term instanceof Clause.ClauseR c) {
                names(c.e(), c.f());
                formula(c.trigger(), this::stateAtom);
                formula(c.skip(), this::stateAtom);
                formula(c.left(), this::stateAtom);
                interval(c.within());
                formula(c.target(), this::stateAtom);
            } else if (term instanceof Clause.ClauseS c) {
                names(c.e(), c.f());
                formula(c.trigger(), this::stateAtom);
                formula(c.skip(), this::stateAtom);
                interval(c.within());
            } else {
                throw new IllegalArgumentException("unknown term: " + term.getClass().getName());
            }
        }

        private void stateAtom(StateAtom atom) {
            if (atom instanceof StateAtom.Proposition proposition) {
                add("nodes", Estimates.OBJECT);
                names(proposition.name());
                return;
            }
            add("nodes", Estimates.NODE);
            if (atom instanceof StateAtom.Location location) {
                add("leaves", Estimates.string(location.component().length()) + Estimates.EXT
                        + beyondLong(location.location()));
            } else if (atom instanceof StateAtom.CountComparison comparison) {
                names(comparison.left(), comparison.right());
            } else if (atom instanceof StateAtom.FreezeComparison comparison) {
                names(comparison.event());
            } else if (!(atom instanceof StateAtom.Constant)) {
                throw new IllegalArgumentException("unknown state atom: " + atom.getClass().getName());
            }
        }

        private void interval(Interval interval) {
            add("nodes", Estimates.NODE);
            if (interval instanceof Interval.Bounded bounded) {
                literals(bounded.lower(), bounded.upper());
            }
        }

        private <A extends Positioned> void formula(BooleanFormula<A> formula, Consumer<A> atoms) {
            int size = formula.size();
            add("formulas", 40 + Estimates.roundUp8(16L + size) + 2 * Estimates.roundUp8(16L + 4L * size)
                    + Estimates.ARRAY_HEADER + Estimates.SLOT * formula.atomCount()
                    + Estimates.ARRAY_HEADER + Estimates.SLOT * size);
            for (int node = 0; node < size; node++) {
                BooleanFormula.Operator operator = formula.operator(node);
                if (operator == BooleanFormula.Operator.NOT) {
                    add("formulas", Estimates.POSITION);
                } else if (operator == BooleanFormula.Operator.ATOM) {
                    atoms.accept(formula.atom(node));
                }
            }
        }

        private void list(List<?> list) {
            add("lists", Estimates.list(list.size()));
        }

        private void names(List<Name> names) {
            list(names);
            names.forEach(this::names);
        }

        private void names(Name... names) {
            for (Name name : names) {
                add("leaves", Estimates.nameLeaf(name.text().length()));
            }
        }

        private void literals(Literal... literals) {
            for (Literal literal : literals) {
                if (literal.value().isPosInf() || literal.value().isNegInf()) {
                    add("leaves", Estimates.INFINITY_LEAF);
                } else {
                    add("leaves", Estimates.NUMBER_LEAF + beyondLong(literal.value()));
                }
            }
        }

        /** Returns the bytes of a value's {@code BigInteger}, or 0 if the value fits a {@code long}. */
        private static long beyondLong(Ext value) {
            return value.fitsLong() ? 0 : Estimates.bigValue(value.bigIntegerValue());
        }
    }

    /**
     * Measures one input and returns the budget's total at the retained checkpoint less the sum of
     * the categories (0 when they agree).
     */
    private static long measure(Path directory, String name, Writer writer, Read read) throws Exception {
        Path path = directory.resolve(name);
        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            writer.write(out);
        }
        long before = baseline(directory, name, read);
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            pool.resetPeakUsage();
        }
        Budget budget = Budget.unlimited();
        AtomicLong peak = new AtomicLong();
        AtomicBoolean done = new AtomicBoolean();
        Thread sampler = new Thread(() -> {
            while (!done.get()) {
                peak.accumulateAndGet(budget.accountedMemory(), Math::max);
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        sampler.setDaemon(true);
        sampler.start();
        long start = System.nanoTime();
        Accounted result = read.read(path, budget);
        long millis = (System.nanoTime() - start) / 1_000_000;
        done.set(true);
        sampler.join();
        long retained = budget.accountedMemory();
        peak.accumulateAndGet(retained, Math::max);
        long heapPeak = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                heapPeak += pool.getPeakUsage().getUsed();
            }
        }
        Categories categories = new Categories(result);
        long sum = categories.sum();
        long withResult = heapAfterCollection();
        long kept = withResult - before;
        System.out.printf("%s bytes=%d time_ms=%d accounted_peak_sampled=%d accounted_retained=%d "
                + "heap_peak_pools=%d baseline_heap_empty_run=%d heap_after_gc_result_held=%d heap_kept_after_gc=%d "
                + "kept_per_accounted=%.3f%n", name, Files.size(path), millis, peak.get(), retained, heapPeak,
                before, withResult, kept, retained == 0 ? 0.0 : (double) kept / retained);
        System.out.printf("  %s retained_by_category=%s sum=%d budget_total=%d sum_equals_budget_total=%b "
                + "difference_budget_minus_sum=%d%n", name, categories.bytes(), sum, retained, sum == retained,
                retained - sum);
        result.close();
        // A second read sees every reservation: the exact peak, and the requests added up per site.
        MemoryFaults summing = MemoryFaults.summing();
        read.read(path, summing.budget()).close();
        System.out.printf("  %s accounted_peak_exact=%d%n", name, summing.peak());
        summing.sums().forEach((site, total) -> System.out.printf("  %s requests site=%s count=%d bytes=%d%n",
                name, site, total.count(), total.bytes()));
        Files.delete(path);
        return retained - sum;
    }

    /** Reads the small declarations under the memory limit and tells how the read ends. */
    private static void underLimit(Path directory) throws Exception {
        Path path = directory.resolve("limit.ctm");
        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            smallDeclarations(out);
        }
        long before = heapAfterCollection();
        Budget budget = new Budget(Budget.NO_LIMIT, LIMIT, Budget.NO_LIMIT, System::nanoTime);
        long start = System.nanoTime();
        String ended;
        try (Accounted result = model(path, budget)) {
            ended = "read accounted=" + result.accountedBytes();
        } catch (LimitExceeded e) {
            ended = "LimitExceeded kind=" + e.kind();
        } catch (OutOfMemoryError e) {
            ended = "OutOfMemoryError";
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("limit.ctm bytes=%d limit=%d heap_before=%d time_ms=%d ended=%s accounted_after=%d%n",
                Files.size(path), LIMIT, before, millis, ended, budget.accountedMemory());
        Files.delete(path);
    }
}
