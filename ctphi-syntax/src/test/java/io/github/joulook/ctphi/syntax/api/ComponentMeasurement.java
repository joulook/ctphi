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
import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.GuardAtom;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Measures the reading of large component files and the step that joins them. It prints the
 * compressed-reference setting as the running virtual machine reports it, then for each input:
 * <ul>
 *   <li>its size, the time of the read and of the network step, and whether a network was made;</li>
 *   <li>the accounted bytes that the files and the network keep, by category, computed from a walk of
 *       the held results that applies the documented estimate to each structure, with their sum and
 *       whether it equals the budget's total;</li>
 *   <li>the heap in use after a collection while the results are held, less the baseline: the same
 *       for an empty file; and its ratio to the retained accounted bytes;</li>
 *   <li>from a second run with a budget that sees every reservation, the exact peak.</li>
 * </ul>
 * Not a test: run by hand with a directory for the generated inputs and, optionally, the names of the
 * inputs to measure. The program fails at the end if for any input the categories do not add up to the
 * budget's total.
 */
public final class ComponentMeasurement {

    private static final int MILLION = 1_000_000;

    private ComponentMeasurement() {
    }

    /** Writes one component file. */
    @FunctionalInterface
    private interface Writer {
        void write(BufferedWriter out) throws IOException;
    }

    /** The files of one run and the network made of them. */
    private record Held(List<ComponentFile> files, ModelDeclaration network, long readMillis, long stepMillis) {
        void close() {
            network.close();
            files.forEach(ComponentFile::close);
        }
    }

    /**
     * Generates the inputs and measures their reading.
     *
     * @param args the directory for the generated inputs, then the names of the inputs to measure (all
     *     when none is given)
     * @throws Exception if an input cannot be written or read
     */
    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        Files.createDirectories(directory);
        HotSpotDiagnosticMXBean hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        System.out.printf("heap_max=%d UseCompressedOops_queried=%s jvm_flags_given=%s%n",
                Runtime.getRuntime().maxMemory(), hotSpot.getVMOption("UseCompressedOops").getValue(),
                ManagementFactory.getRuntimeMXBean().getInputArguments());
        Map<String, List<Writer>> inputs = inputs();
        List<String> names = args.length > 1 ? List.of(args).subList(1, args.length) : List.copyOf(inputs.keySet());
        List<String> different = new ArrayList<>();
        for (String name : names) {
            if (!measure(directory, name, inputs.get(name))) {
                different.add(name);
            }
        }
        if (!different.isEmpty()) {
            throw new IllegalStateException("the categories differ from the budget's total: " + different);
        }
    }

    private static Map<String, List<Writer>> inputs() {
        Map<String, List<Writer>> inputs = new LinkedHashMap<>();
        inputs.put("chain", List.of(out -> {
            out.write("#clocks x\n");
            for (int i = 0; i < MILLION; i++) {
                out.write("loc: " + i + " invar: x <= 5 trans: x >= 1 => a ; x := 0 ; goto "
                        + Math.min(i + 1, MILLION - 1) + "\n");
            }
        }));
        inputs.put("loops", List.of(out -> {
            out.write("loc: 0 trans:\n");
            for (int i = 0; i < MILLION; i++) {
                out.write("TRUE => ; ; goto 0\n");
            }
        }));
        inputs.put("guard", List.of(out -> {
            out.write("#clocks x loc: 0 trans: x < 1");
            for (int i = 1; i < MILLION; i++) {
                out.write(i % 2 == 0 ? " and x < 1" : " or x > 2");
            }
            out.write(" => ; ; goto 0\n");
        }));
        inputs.put("propositions", List.of(out -> {
            for (int i = 0; i < 100_000; i++) {
                out.write("loc: " + i + " prop:");
                for (int p = 0; p < 10; p++) {
                    out.write(" P" + (7 * i + p) % 1000);
                }
                out.write("\n");
            }
        }));
        Writer labels = out -> {
            out.write("#sync");
            for (int i = 0; i < MILLION; i++) {
                out.write(" x" + i);
            }
            out.write("\nloc: 0 trans:\n");
            for (int i = 0; i < MILLION; i++) {
                out.write("TRUE => x" + i + " ; ; goto 0\n");
            }
        };
        // Alone, the file is refused after it was read, since its labels have no partner.
        inputs.put("labels", List.of(labels));
        inputs.put("labels-and-partner", List.of(labels, out -> {
            out.write("#sync");
            for (int i = 0; i < MILLION; i++) {
                out.write(" x" + i);
            }
            out.write("\nloc: 0\n");
        }));
        List<Writer> components = new ArrayList<>();
        for (int c = 0; c < 1000; c++) {
            components.add(out -> {
                out.write("loc: 0 trans:\n");
                for (int i = 0; i < 1000; i++) {
                    out.write("TRUE => x" + i + " ; ; goto 0\n");
                }
            });
        }
        inputs.put("components", components);
        inputs.put("comment", List.of(out -> {
            out.write("/*");
            String line = "c".repeat(999) + "\n";
            for (int i = 0; i < MILLION; i++) {
                out.write(line);
            }
            out.write("*/ loc: 0\n");
        }));
        inputs.put("long-names", List.of(out -> {
            String name = "n".repeat(MILLION);
            out.write("#clocks c" + name + " loc: 0 prop: p" + name + " trans: c" + name + " < 1 => l" + name
                    + " ; ; goto 0\n");
        }));
        inputs.put("constants", List.of(out -> {
            out.write("#clocks x loc: 0 trans:\n");
            for (int i = 0; i < 10_000; i++) {
                out.write("x < 9" + String.format("%0999d", i) + " => ; ; goto 0\n");
            }
        }));
        return inputs;
    }

    private static Held read(List<Path> paths, Budget budget) throws IOException {
        long start = System.nanoTime();
        List<ComponentFile> files = new ArrayList<>();
        for (Path path : paths) {
            files.add(TgReader.readTg(path, path.getFileName().toString(), budget, found -> { }));
        }
        long read = System.nanoTime();
        ModelDeclaration network = NetworkStep.run(files, "system", budget, found -> { });
        long end = System.nanoTime();
        return new Held(files, network, (read - start) / MILLION, (end - read) / MILLION);
    }

    /** Returns the heap in use after a collection. */
    private static long heapAfterCollection() {
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /** Returns the heap in use after a collection while the result of an empty file is held. */
    private static long baseline(Path directory) throws IOException {
        Path empty = Files.write(directory.resolve("Empty.tg"), new byte[0]);
        Held held = read(List.of(empty), Budget.unlimited());
        long heap = heapAfterCollection();
        held.close();
        Files.delete(empty);
        return heap;
    }

    /** Measures one input and tells whether the categories add up to the budget's total. */
    private static boolean measure(Path directory, String name, List<Writer> writers) throws IOException {
        List<Path> paths = new ArrayList<>();
        long size = 0;
        for (Writer writer : writers) {
            Path path = directory.resolve("C" + paths.size() + ".tg");
            try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                writer.write(out);
            }
            paths.add(path);
            size += Files.size(path);
        }
        long before = baseline(directory);
        Budget budget = Budget.unlimited();
        Held held = read(paths, budget);
        long retained = budget.accountedMemory();
        Map<String, Long> categories = categories(held);
        long sum = categories.values().stream().mapToLong(Long::longValue).sum();
        long kept = heapAfterCollection() - before;
        boolean network = held.network() instanceof NetworkDeclaration;
        held.close();
        long readMillis = held.readMillis();
        long stepMillis = held.stepMillis();
        held = null;
        MemoryFaults summing = MemoryFaults.summing();
        read(paths, summing.budget()).close();
        System.out.printf("%s files=%d bytes=%d network_made=%b read_ms=%d step_ms=%d accounted_peak_exact=%d "
                + "accounted_retained=%d baseline_heap_empty_run=%d heap_kept_after_gc=%d kept_per_accounted=%.3f%n",
                name, paths.size(), size, network, readMillis, stepMillis, summing.peak(), retained, before, kept,
                (double) kept / retained);
        System.out.printf("  %s retained_by_category=%s sum=%d sum_equals_budget_total=%b%n", name, categories, sum,
                sum == retained);
        for (Path path : paths) {
            Files.delete(path);
        }
        return sum == retained;
    }

    // ------------------------------------------------------------------ categories

    private static Map<String, Long> categories(Held held) {
        Map<String, Long> bytes = new LinkedHashMap<>();
        for (String category : List.of("files", "names", "automata", "tables", "locations", "edges", "guards",
                "network")) {
            bytes.put(category, 0L);
        }
        for (ComponentFile file : held.files()) {
            bytes.merge("files", Estimates.RESULT + Estimates.string(file.component().length()) + Estimates.OBJECT,
                    Long::sum);
            for (List<Name> list : List.of(file.clocks(), file.syncLabels(), file.edgeLabels(),
                    file.propositions())) {
                long names = Estimates.list(list.size());
                for (Name name : list) {
                    names += Estimates.nameLeaf(name.text().length());
                }
                bytes.merge("names", names, Long::sum);
            }
            file.automaton().ifPresent(automaton -> automaton(automaton, bytes));
        }
        bytes.merge("network", Estimates.declaration(held.network().name().text().length()), Long::sum);
        if (held.network() instanceof NetworkDeclaration declaration) {
            Network network = declaration.network();
            bytes.merge("network", 280 + 8L * (network.clockCount() + network.channelCount() + network.eventCount()
                    + network.propositionCount()) + Estimates.roundUp8(4L * network.channelCount()), Long::sum);
            for (int a = 0; a < network.automatonCount(); a++) {
                Automaton automaton = network.automaton(a);
                bytes.merge("network", 104 + Estimates.roundUp8(4L * automaton.clockCount())
                        + Estimates.roundUp8(4L * automaton.channelCount())
                        + Estimates.roundUp8(4L * automaton.eventCount())
                        + Estimates.roundUp8(4L * automaton.propositionCount()), Long::sum);
                automaton(automaton, bytes);
            }
        } else {
            bytes.merge("network", Estimates.ARRAY_HEADER, Long::sum);
        }
        return bytes;
    }

    /** Adds what an automaton accounts, by category, to {@code bytes}. */
    static void automaton(Automaton automaton, Map<String, Long> bytes) {
        bytes.merge("automata", 112 + 20 * Estimates.ARRAY_HEADER + Estimates.RESERVATION
                + Estimates.string(automaton.name().length()), Long::sum);
        long tables = 0;
        for (int i = 0; i < automaton.clockCount(); i++) {
            tables += Estimates.SLOT + Estimates.string(automaton.clock(i).length());
        }
        for (int i = 0; i < automaton.channelCount(); i++) {
            tables += Estimates.SLOT + Estimates.string(automaton.channel(i).length());
        }
        for (int i = 0; i < automaton.eventCount(); i++) {
            tables += Estimates.SLOT + Estimates.string(automaton.event(i).length());
        }
        for (int i = 0; i < automaton.propositionCount(); i++) {
            tables += Estimates.SLOT + Estimates.string(automaton.proposition(i).length());
        }
        long propositions = 0;
        long bounds = 0;
        long constants = 0;
        int locations = automaton.locationCount();
        for (int i = 0; i < locations; i++) {
            tables += Estimates.SLOT + Estimates.string(automaton.location(i).length());
            propositions += automaton.labelSize(i);
            bounds += automaton.boundCount(i);
            for (int b = 0; b < automaton.boundCount(i); b++) {
                constants += Estimates.EXT + beyondLong(automaton.boundConstant(i, b));
            }
        }
        bytes.merge("tables", tables, Long::sum);
        bytes.merge("locations", 2 * Estimates.roundUp8(4L * (locations + 1L)) + Estimates.roundUp8(4 * propositions)
                + Estimates.roundUp8(4 * bounds) + Estimates.roundUp8(bounds) + Estimates.SLOT * bounds + constants,
                Long::sum);
        long resets = 0;
        long events = 0;
        long guards = 0;
        int edges = automaton.edgeCount();
        for (int e = 0; e < edges; e++) {
            resets += automaton.resetCount(e);
            events += automaton.emissionCount(e);
            if (automaton.guard(e).isPresent()) {
                guards += guard(automaton.guard(e).get());
            }
        }
        bytes.merge("edges", 3 * Estimates.roundUp8(4L * edges) + Estimates.SLOT * edges + Estimates.roundUp8(edges)
                + 2 * Estimates.roundUp8(4L * (edges + 1L)) + Estimates.roundUp8(4 * resets)
                + Estimates.roundUp8(4 * events), Long::sum);
        bytes.merge("guards", guards, Long::sum);
    }

    private static long guard(BooleanFormula<GuardAtom> guard) {
        int size = guard.size();
        long bytes = 40 + Estimates.roundUp8(16L + size) + 2 * Estimates.roundUp8(16L + 4L * size)
                + Estimates.ARRAY_HEADER + Estimates.SLOT * guard.atomCount() + Estimates.ARRAY_HEADER
                + Estimates.SLOT * size;
        for (int node = 0; node < size; node++) {
            if (guard.operator(node) == BooleanFormula.Operator.NOT) {
                bytes += Estimates.POSITION;
            } else if (guard.operator(node) == BooleanFormula.Operator.ATOM) {
                bytes += Estimates.OBJECT + Estimates.POSITION;
                if (guard.atom(node) instanceof GuardAtom.ClockComparison comparison) {
                    bytes += Estimates.EXT + beyondLong(comparison.constant());
                }
            }
        }
        return bytes;
    }

    /** Returns the bytes of a value's {@code BigInteger}, or 0 if the value fits a {@code long}. */
    private static long beyondLong(Ext value) {
        return value.fitsLong() ? 0 : Estimates.bigValue(value.bigIntegerValue());
    }
}
