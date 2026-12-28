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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.api.ComposedModelWriter;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Measures the files of composed graphs. For each input it prints:
 * <ul>
 *   <li>the numbers of states and edges, and the times of composing the graph, writing the file, and forcing it
 *       to the disk;</li>
 *   <li>the size of the file, whole and divided by the number of states and by that of edges;</li>
 *   <li>the accounted bytes that the composition keeps, and the exact peak of composing and writing;</li>
 *   <li>the time of reading the file, the accounted bytes that the result of reading keeps, the exact peak, and
 *       the ratio of that peak to what the composition keeps;</li>
 *   <li>the heap in use after a collection while only the composed graph, or only the graph read, is held, less
 *       that before.</li>
 * </ul>
 * The times are those of a run with a budget without limits; the peaks come from a second run, which counts
 * every request. For the component models, the sizes, times and accounted bytes are sums over the groups, and
 * the ratio is the largest one of a group.
 *
 * <p>Not a test: run by hand like {@link CompositionMeasurement}, whose description gives the class path. Each
 * argument is the name of an input: chain-N for a graph with N states and N edges, clock-and-automata,
 * many-origins or models; without an argument all are measured, with chains of a million and ten million states.
 * The files are made in the directory for temporary files, one at a time, and deleted.
 */
public final class ComposedFileMeasurement {

    private ComposedFileMeasurement() {
    }

    /**
     * Measures the inputs.
     *
     * @param args the names of the inputs
     * @throws IOException if a file cannot be read or written
     */
    public static void main(String[] args) throws IOException {
        print("heap_max=%d collectors=%s jvm_flags_given=%s", Runtime.getRuntime().maxMemory(),
                ManagementFactory.getGarbageCollectorMXBeans().stream().map(GarbageCollectorMXBean::getName).toList(),
                ManagementFactory.getRuntimeMXBean().getInputArguments());
        // The classes are loaded before the first baseline.
        try (Composed.Input small = Composed.read(Composed.HANDSHAKE, Budget.unlimited())) {
            small.dump();
        }
        List<String> names = args.length > 0 ? List.of(args)
                : List.of("chain-1000000", "chain-10000000", "clock-and-automata", "many-origins", "models");
        for (String name : names) {
            Sums sums = new Sums();
            for (Supplier<Composed.Input> input : inputs(name)) {
                try (Composed.Input network = input.get()) {
                    measure(network, sums);
                }
            }
            sums.print(name);
        }
    }

    private static List<Supplier<Composed.Input>> inputs(String name) throws IOException {
        if (name.startsWith("chain-")) {
            int constant = Integer.parseInt(name.substring(6)) - 2;
            return List.of(network("network N { events ; clocks x; automaton A { location l; location dead inv x <= "
                    + constant + "; init l; } }"));
        }
        switch (name) {
            case "clock-and-automata" -> {
                StringBuilder text = new StringBuilder("network N { events ; clocks x;");
                for (int i = 0; i < 10; i++) {
                    text.append((" automaton A# { location l#" + (i == 0 ? "; location m# inv x <= 100" : "; location m#")
                            + "; init l#; edge l# -> m#; edge m# -> l#; }").replace("#", Integer.toString(i)));
                }
                return List.of(network(text + " }"));
            }
            case "many-origins" -> {
                return List.of(network("network N { events ; clocks ; channels c; automaton A { location l;"
                        + " location m; init l;" + " edge l -> m sync c!;".repeat(1000)
                        + " } automaton B { location u; location v; init u;" + " edge u -> v sync c?;".repeat(1000)
                        + " } }"));
            }
            case "models" -> {
                try (Stream<Path> all = Files.walk(Composed.METRO.getParent())) {
                    Map<Path, List<Path>> groups = new LinkedHashMap<>();
                    all.filter(path -> path.toString().endsWith(".tg")).sorted()
                            .forEach(path -> groups.computeIfAbsent(path.getParent(), key -> new ArrayList<>()).add(path));
                    List<Supplier<Composed.Input>> inputs = new ArrayList<>();
                    groups.values().forEach(files -> inputs.add(() -> Composed.read(files, Budget.unlimited())));
                    return inputs;
                }
            }
            default -> throw new IllegalArgumentException("no input " + name);
        }
    }

    private static Supplier<Composed.Input> network(String text) {
        return () -> Composed.read(text, Budget.unlimited());
    }

    /** Returns the heap in use after a collection. */
    private static long heap() {
        System.gc();
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static final class Sums {
        private int inputs;
        private long states;
        private long edges;
        private long composing;
        private long writing;
        private long forcing;
        private long bytes;
        private long kept;
        private long peak;
        private long keptHeap;
        private long reading;
        private long read;
        private long readPeak;
        private long readHeap;
        private double ratio;

        private void print(String name) {
            ComposedFileMeasurement.print("%s inputs=%d states=%d edges=%d compose_ms=%d write_ms=%d force_ms=%d", name,
                    inputs, states, edges, composing / 1_000_000, writing / 1_000_000, forcing / 1_000_000);
            ComposedFileMeasurement.print("  %s file=%d per_state=%.1f per_edge=%.1f", name, bytes,
                    (double) bytes / states, (double) bytes / edges);
            ComposedFileMeasurement.print("  %s composed: accounted=%d accounted_peak=%d heap=%d", name, kept, peak,
                    keptHeap);
            ComposedFileMeasurement.print("  %s read: ms=%d accounted=%d accounted_peak=%d heap=%d"
                    + " peak_per_composed=%.2f", name, reading / 1_000_000, read, readPeak, readHeap, ratio);
        }
    }

    private static void write(Composed.Input input, ComposedGraph composed, FileChannel channel, Budget budget)
            throws IOException {
        ComposedModelWriter.write(composed, input.network(), "N", List.of("// a graph"),
                Channels.newOutputStream(channel), budget);
    }

    private static ModelFile read(Path file, Budget budget) throws IOException {
        ModelFile model = ModelReader.readCtm(file, file.toString(), budget, diagnostic -> {
            throw new IllegalStateException(diagnostic.toString());
        });
        if (!model.parsed()) {
            throw new IllegalStateException(file + " was not read to its end");
        }
        return model;
    }

    private static void measure(Composed.Input input, Sums sums) throws IOException {
        Path file = Files.createTempFile("composed", ".ctm");
        try {
            long before = heap();
            Budget budget = Budget.unlimited();
            long start = System.nanoTime();
            ComposedGraph composed = input.compose(budget);
            sums.composing += System.nanoTime() - start;
            long kept = budget.accountedMemory();
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                start = System.nanoTime();
                write(input, composed, channel, budget);
                long written = System.nanoTime();
                channel.force(true);
                sums.writing += written - start;
                sums.forcing += System.nanoTime() - written;
            }
            long states = composed.graph().stateCount();
            long edges = composed.graph().edgeCount();
            sums.keptHeap += heap() - before;
            Reference.reachabilityFence(composed);
            composed.close();
            composed = null;

            before = heap();
            Budget reading = Budget.unlimited();
            start = System.nanoTime();
            ModelFile model = read(file, reading);
            sums.reading += System.nanoTime() - start;
            sums.read += reading.accountedMemory();
            if (!(model.declarations().get(0) instanceof DtgDeclaration graph) || graph.dtg().stateCount() != states
                    || graph.dtg().edgeCount() != edges) {
                throw new IllegalStateException("another graph was read");
            }
            sums.readHeap += heap() - before;
            Reference.reachabilityFence(model);
            model.close();

            MemoryFaults composing = MemoryFaults.summing();
            try (ComposedGraph again = input.compose(composing.budget());
                    FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                write(input, again, channel, composing.budget());
            }
            MemoryFaults counting = MemoryFaults.summing();
            read(file, counting.budget()).close();

            sums.inputs++;
            sums.states += states;
            sums.edges += edges;
            sums.bytes += Files.size(file);
            sums.kept += kept;
            sums.peak += composing.peak();
            sums.readPeak += counting.peak();
            sums.ratio = Math.max(sums.ratio, (double) counting.peak() / kept);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            Files.delete(file);
        }
    }

    private static void print(String format, Object... values) {
        System.out.println(String.format(Locale.ROOT, format, values));
    }
}
