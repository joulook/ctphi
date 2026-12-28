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

import com.sun.management.HotSpotDiagnosticMXBean;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.internal.CompositionFaults;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Measures the composition of networks with large graphs. It prints the settings of the virtual machine,
 * then for each input:
 * <ul>
 *   <li>the numbers of states and edges, the time of the search and that of building the graph, and the
 *       number of polls;</li>
 *   <li>the accounted bytes that the result keeps, by category: the rows of the states, the origins and
 *       what refers to them, the rest of the tables, and the graph. The first three are computed from the
 *       sizes of the result; the program fails if the sum is not the total of the budget;</li>
 *   <li>the heap that the result keeps: the heap in use after a collection while the result is held, less
 *       that before the composition; the part of the graph alone, measured the same way after the tables are
 *       dropped; and the ratios to the accounted bytes, for the whole, the tables and the graph;</li>
 *   <li>from another run, the exact peak of the accounted bytes, and what was requested by each site.</li>
 * </ul>
 * Not a test: run by hand, from the root of the repository after {@code ./gradlew testClasses}, with
 * <pre>{@code
 * java -Dctphi.repository=. -cp CLASSES:JARS io.github.joulook.ctphi.testkit.CompositionMeasurement [INPUT ...]
 * }</pre>
 * The system property {@code ctphi.repository} names the root of the repository; without it the program
 * fails for every input. {@code CLASSES} are {@code build/classes/java/main} of {@code ctphi-core}, {@code
 * ctphi-syntax} and {@code ctphi-frontend}, {@code ctphi-core/build/classes/java/testFixtures} and {@code
 * ctphi-cli/build/classes/java/test}; {@code JARS} are {@code junit-jupiter-api}, {@code
 * junit-platform-commons} and {@code opentest4j}, separated by colons like the classes. Options such as {@code
 * -Xmx30g} and {@code -XX:+UseParallelGC} choose the heap and the collector.
 *
 * <p>Each {@code INPUT} is the name of an input, one-clock, many-clocks, many-origins, many-automata,
 * many-event-sets or models, or {@code chain-N} for a graph with N states and N edges; without a name
 * all but the chains are measured.
 */
public final class CompositionMeasurement {

    private CompositionMeasurement() {
    }

    /**
     * Measures the inputs.
     *
     * @param args the names of the inputs
     * @throws IOException if a model cannot be read
     */
    public static void main(String[] args) throws IOException {
        HotSpotDiagnosticMXBean hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        print("heap_max=%d UseCompressedOops=%s G1HeapRegionSize=%s jvm_flags_given=%s",
                Runtime.getRuntime().maxMemory(), hotSpot.getVMOption("UseCompressedOops").getValue(),
                hotSpot.getVMOption("G1HeapRegionSize").getValue(),
                ManagementFactory.getRuntimeMXBean().getInputArguments());
        Map<String, Supplier<List<Composed.Input>>> inputs = inputs();
        List<String> names = args.length > 0 ? List.of(args) : List.copyOf(inputs.keySet());
        // The classes of a composition are loaded before the first baseline.
        try (Composed.Input small = Composed.read(Composed.HANDSHAKE, Budget.unlimited())) {
            small.dump();
        }
        for (String name : names) {
            List<Composed.Input> networks = name.startsWith("chain-")
                    ? List.of(chain(Integer.parseInt(name.substring(6)) - 2, "")) : inputs.get(name).get();
            measure(name, networks);
            networks.forEach(Composed.Input::close);
        }
    }

    private static Composed.Input network(String text) {
        return Composed.read(text, Budget.unlimited());
    }

    /** One clock x that counts to {@code constant} + 1, with further clocks compared with the same number. */
    private static Composed.Input chain(int constant, String furtherClocks) {
        StringBuilder text = new StringBuilder("network N { events ; clocks x" + furtherClocks
                + "; automaton A { location l; location dead inv x <= " + constant);
        for (String clock : furtherClocks.split(", ")) {
            text.append(clock.isEmpty() ? "" : " && " + clock + " <= " + constant);
        }
        return network(text + "; init l; } }");
    }

    private static Map<String, Supplier<List<Composed.Input>>> inputs() {
        Map<String, Supplier<List<Composed.Input>>> inputs = new LinkedHashMap<>();
        inputs.put("one-clock", () -> List.of(chain(10_000_000, "")));
        inputs.put("many-clocks", () -> {
            StringBuilder clocks = new StringBuilder();
            for (int i = 0; i < 48; i++) {
                clocks.append(", y").append(i);
            }
            return List.of(chain(1_000_000, clocks.toString()));
        });
        inputs.put("many-origins", () -> List.of(network("network N { events ; clocks ; channels c;"
                + " automaton A { location l; location m; init l;" + " edge l -> m sync c!;".repeat(3000)
                + " } automaton B { location u; location v; init u;" + " edge u -> v sync c?;".repeat(3000) + " } }")));
        inputs.put("many-automata", () -> {
            StringBuilder text = new StringBuilder("network N { events ; clocks ;");
            for (int i = 0; i < 20; i++) {
                text.append(" automaton A# { location l#; location m#; init l#; edge l# -> m#; edge m# -> l#; }"
                        .replace("#", Integer.toString(i)));
            }
            return List.of(network(text + " }"));
        });
        inputs.put("many-event-sets", () -> {
            StringBuilder events = new StringBuilder("a0, b0");
            StringBuilder sending = new StringBuilder();
            StringBuilder receiving = new StringBuilder();
            for (int i = 0; i < 1000; i++) {
                events.append(i == 0 ? "" : ", a" + i + ", b" + i);
                sending.append(" edge l -> m sync c! emit {a").append(i).append("};");
                receiving.append(" edge u -> v sync c? emit {b").append(i).append("};");
            }
            return List.of(network("network N { events " + events + "; clocks ; channels c; automaton A { location l;"
                    + " location m; init l;" + sending + " } automaton B { location u; location v; init u;"
                    + receiving + " } }"));
        });
        inputs.put("models", CompositionMeasurement::models);
        return inputs;
    }

    /** Reads the component models of the repository. */
    private static List<Composed.Input> models() {
        try (Stream<Path> all = Files.walk(Composed.METRO.getParent())) {
            Map<Path, List<Path>> groups = new LinkedHashMap<>();
            all.filter(path -> path.toString().endsWith(".tg")).sorted()
                    .forEach(path -> groups.computeIfAbsent(path.getParent(), key -> new ArrayList<>()).add(path));
            return groups.values().stream().map(files -> Composed.read(files, Budget.unlimited())).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the heap in use after a collection. */
    private static long heap() {
        System.gc();
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    /** Returns the accounted bytes of a sequence of numbers after it was cut to its length. */
    private static long blocks(long numbers) {
        long whole = numbers / 16_384;
        long rest = numbers % 16_384;
        return numbers == 0 ? 0 : 16 + 8 * (whole + (rest > 0 ? 1 : 0)) + whole * 65_552
                + (rest > 0 ? 16 + (4 * rest + 7 & -8) : 0);
    }

    private static void measure(String name, List<Composed.Input> networks) {
        long[] polls = {0};
        long before = heap();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
        List<ComposedGraph> results = new ArrayList<>();
        long[] built = {0};
        long search = 0;
        long build = 0;
        for (Composed.Input network : networks) {
            long start = System.nanoTime();
            CompositionFaults.watching("graph", () -> built[0] = System.nanoTime(),
                    () -> results.add(network.compose(budget)));
            search += built[0] - start;
            build += System.nanoTime() - built[0];
        }
        long states = 0;
        long edges = 0;
        long rows = 0;
        long origins = 0;
        long rest = 0;
        long graphBytes = 0;
        List<Dtg> graphs = new ArrayList<>();
        for (ComposedGraph composed : results) {
            Dtg graph = composed.graph();
            graphs.add(graph);
            states += graph.stateCount();
            edges += graph.edgeCount();
            int count = 0;
            for (int edge = 0; edge < graph.edgeCount(); edge++) {
                for (int o = composed.firstOrigin(edge); o >= 0; o = composed.nextOrigin(edge, o)) {
                    count++;
                }
            }
            rows += blocks((composed.automatonCount() + composed.clockCount() + 1L) * graph.stateCount());
            origins += blocks(graph.edgeCount()) + blocks(3L * count);
            rest += 248 + (4 * (composed.automatonCount() + 1L) + 7 & -8) + (4L * composed.clockCount() + 7 & -8);
            graphBytes += graph.accountedBytes();
        }
        long accounted = budget.accountedMemory();
        long tables = rows + origins + rest;
        if (tables + graphBytes != accounted) {
            throw new IllegalStateException(name + ": the categories have " + (tables + graphBytes)
                    + " bytes, the budget " + accounted);
        }
        long whole = heap() - before;
        Reference.reachabilityFence(results);
        results.clear();
        long graphHeap = heap() - before;
        Reference.reachabilityFence(graphs);
        print("%s states=%d edges=%d search_ms=%d build_ms=%d polls=%d", name, states, edges, search / 1_000_000,
                build / 1_000_000, polls[0]);
        print("  %s accounted=%d rows=%d origins=%d rest=%d graph=%d", name, accounted, rows, origins, rest, graphBytes);
        print("  %s heap_kept=%d heap_of_graph=%d kept_per_accounted: whole=%.3f tables=%.3f graph=%.3f", name, whole,
                graphHeap, (double) whole / accounted, (double) (whole - graphHeap) / tables,
                (double) graphHeap / graphBytes);
        graphs.clear();
        long peak = 0;
        for (Composed.Input network : networks) {
            MemoryFaults summing = MemoryFaults.summing();
            long[] atBuild = {0};
            CompositionFaults.watching("graph", () -> atBuild[0] = summing.budget().accountedMemory(),
                    () -> network.compose(summing.budget()).close());
            peak = Math.max(peak, summing.peak());
            if (networks.size() == 1) {
                print("  %s accounted_peak=%d accounted_before_build=%d peak_per_kept=%.2f", name, peak, atBuild[0],
                        (double) peak / accounted);
                summing.sums().forEach((site, sum) -> print("  %s requests site=%s count=%d bytes=%d", name, site,
                        sum.count(), sum.bytes()));
            }
        }
        if (networks.size() > 1) {
            print("  %s largest accounted_peak=%d", name, peak);
        }
    }

    private static void print(String format, Object... values) {
        System.out.println(String.format(Locale.ROOT, format, values));
    }
}
