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
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.replay.api.CertificateFile;
import io.github.joulook.ctphi.replay.api.CertificateReader;
import io.github.joulook.ctphi.replay.api.Replay;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Measures the reading and the replay of large certificates. For each input it prints:
 *
 * <ul>
 *   <li>the size of the file, the time of reading it, the accounted bytes that the result keeps, the exact
 *       peak while reading, and the heap in use after a collection while only the result is held, less that
 *       before;
 *   <li>the time of the replay, its exact peak beside the certificate, and its outcome;
 *   <li>the longest time between two checks of the time limit, over all replays with a clock: those that are
 *       timed and those with a time limit;
 *   <li>how late the replay stopped at worst for a number of time limits spread evenly over the duration of
 *       the last timed run, with the number of them that were reached. A replay can end before its limit, if it
 *       is faster than that run. There are ten limits, or as many as the system property
 *       {@code ctphi.deadlines} says;
 *   <li>the time after which it stopped at a memory limit of half its peak.
 * </ul>
 *
 * <p>The times of reading and replay are given as FIRST/LAST, for the first and the last of three runs, or of
 * fewer if they take more than ten seconds together. The first is what a program needs that replays one
 * certificate; the JVM has then not compiled everything yet. The peaks come from another run, which counts
 * every request.
 *
 * <p>Not a test: run by hand like {@link CompositionMeasurement}, whose description gives the class path, with a
 * JVM for each input. Each argument is the name of an input:
 *
 * <ul>
 *   <li>steps-N: N steps and N parts;
 *   <li>doubles-N: N sequences, each of them twice the one before;
 *   <li>powers-N-D: N repetitions nested in each other, each with a number of D digits;
 *   <li>copies-N-D-M: the same, and then M sequences that each add one step to the outermost repetition;
 *   <li>parts-N-D-M: the N repetitions, and a path with M parts that are the outermost one.
 * </ul>
 */
public final class CertificateMeasurement {

    /** Both events occur in the state that is repeated, so that a repetition makes three long numbers. */
    private static final String MODEL = "dtg model { events a, b; state q0 {a}; state q1 {a, b}; "
            + "edge q0 -> q1 [1,1]; edge q1 -> q1 [1,1]; init q0; }";
    private static final String PROPERTY = "check c1 { clauseI(a, b; #a <= #b); }";

    private static final int DEADLINES = Integer.getInteger("ctphi.deadlines", 10);

    /** A clock that starts at 0 and keeps the longest time between two readings. */
    private static final class Clock implements LongSupplier {
        private final long start = System.nanoTime();
        private long last;
        private long longest;

        @Override
        public long getAsLong() {
            long now = System.nanoTime() - start;
            longest = Math.max(longest, now - last);
            last = now;
            return now;
        }
    }

    private CertificateMeasurement() {
    }

    /**
     * Measures the inputs.
     *
     * @param args the names of the inputs
     * @throws IOException if a file cannot be read or written
     */
    public static void main(String[] args) throws IOException {
        print("heap_max=%d processors=%d collectors=%s jvm_flags_given=%s", Runtime.getRuntime().maxMemory(),
                Runtime.getRuntime().availableProcessors(),
                ManagementFactory.getGarbageCollectorMXBeans().stream().map(GarbageCollectorMXBean::getName).toList(),
                ManagementFactory.getRuntimeMXBean().getInputArguments());
        Path directory = Files.createTempDirectory("certificates");
        Path modelPath = directory.resolve("model.ctm");
        Path propertyPath = directory.resolve("property.ctp");
        Path path = directory.resolve("certificate.ctc");
        try {
            Files.writeString(modelPath, MODEL);
            Files.writeString(propertyPath, PROPERTY);
            try (ModelFile model = ModelReader.readCtm(modelPath, Budget.unlimited(), diagnostic -> { });
                    PropertyFile property = PropertyReader.readCtp(propertyPath, Budget.unlimited(), diagnostic -> { })) {
                // The classes are loaded before the first baseline.
                Files.writeString(path, certificate("steps-10"));
                measure("steps-10", path, model, property);
                for (String name : args) {
                    Files.writeString(path, certificate(name), StandardCharsets.US_ASCII);
                    measure(name, path, model, property);
                }
            }
        } finally {
            for (Path file : List.of(path, propertyPath, modelPath, directory)) {
                Files.deleteIfExists(file);
            }
        }
    }

    private static String certificate(String name) {
        String[] words = name.split("-");
        int count = Integer.parseInt(words[1]);
        String digest = "0".repeat(64);
        StringBuilder text = new StringBuilder("ctphi-certificate-1\ntool 1\nmodel " + digest + "\nproperty " + digest
                + "\ncheck c1\njob c1.1\nwitness condition-violated\nstart q0\nnode 1 step q0 1 1\n"
                + "node 2 step q1 1 1\n");
        int node = 2;
        switch (words[0]) {
            case "steps" -> {
                while (node < count) {
                    text.append("node ").append(++node).append(" step q1 1 1\n");
                }
            }
            case "doubles" -> {
                for (int i = 0; i < count; i++) {
                    text.append("node ").append(++node).append(" cat ").append(node - 1).append(' ').append(node - 1)
                            .append('\n');
                }
            }
            case "powers", "copies", "parts" -> {
                String exponent = " " + "9".repeat(Integer.parseInt(words[2])) + "\n";
                for (int i = 0; i < count; i++) {
                    text.append("node ").append(++node).append(" pow ").append(node - 1).append(exponent);
                }
                int outermost = node;
                for (int i = words[0].equals("copies") ? Integer.parseInt(words[3]) : 0; i > 0; i--) {
                    text.append("node ").append(++node).append(" cat ").append(outermost).append(" 2\n");
                }
            }
            default -> throw new IllegalArgumentException("no input " + name);
        }
        int parts;
        text.append("part 1\n");
        if (words[0].equals("steps")) {
            for (int part = 2; part < node; part++) {
                text.append("part ").append(part).append('\n');
            }
            parts = node;
        } else {
            int uses = words[0].equals("parts") ? Integer.parseInt(words[3]) : 1;
            text.append(("part " + node + "\n").repeat(uses));
            parts = uses + 2;
        }
        return text.append("part 2\ntrigger 0\ndecided 0\nloop ").append(parts - 1).append("\nend\n").toString();
    }

    private static CertificateFile read(Path path, Budget budget) throws IOException {
        CertificateFile certificate = CertificateReader.readCtc(path, "certificate", budget, diagnostic -> {
            throw new IllegalStateException(diagnostic.toString());
        });
        if (!certificate.parsed()) {
            throw new IllegalStateException("the certificate was not read to its end");
        }
        return certificate;
    }

    private static String replay(ModelFile model, PropertyFile property, CertificateFile certificate, Budget budget) {
        return Replay.replay((DtgDeclaration) model.declarations().get(0), property.checks().get(0).check(), certificate,
                budget).orElse("CONFIRMED");
    }

    /** Returns the heap in use after a collection. */
    private static long heap() {
        System.gc();
        System.gc();
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static void measure(String name, Path path, ModelFile model, PropertyFile property) throws IOException {
        long firstReading = 0;
        long firstReplaying = 0;
        long reading = 0;
        long replaying = 0;
        long kept = 0;
        long longest = 0;
        long total = 0;
        String outcome = "";
        for (int run = 0; run < 3 && total < 10_000_000_000L; run++) {
            Budget budget = Budget.unlimited();
            long start = System.nanoTime();
            try (CertificateFile certificate = read(path, budget)) {
                reading = System.nanoTime() - start;
                kept = budget.accountedMemory();
                Clock clock = new Clock();
                // A deadline that is never reached, so that the clock is read.
                outcome = replay(model, property, certificate,
                        new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, clock));
                replaying = clock.getAsLong();
                longest = Math.max(longest, clock.longest);
                total += reading + replaying;
            }
            if (run == 0) {
                firstReading = reading;
                firstReplaying = replaying;
            }
        }
        long before = heap();
        CertificateFile held = read(path, Budget.unlimited());
        long heap = heap() - before;
        Reference.reachabilityFence(held);
        MemoryFaults counting = MemoryFaults.summing();
        read(path, counting.budget()).close();
        MemoryFaults replayed = MemoryFaults.summing();
        replay(model, property, held, replayed.budget());
        long late = 0;
        int reached = 0;
        for (int i = 1; i <= DEADLINES; i++) {
            long limit = replaying * i / (DEADLINES + 1);
            Clock clock = new Clock();
            if (stops(model, property, held, new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, limit, clock))) {
                late = Math.max(late, clock.getAsLong() - limit);
                reached++;
            } else {
                clock.getAsLong();
            }
            longest = Math.max(longest, clock.longest);
        }
        long start = System.nanoTime();
        boolean stopped = stops(model, property, held,
                new Budget(Budget.NO_LIMIT, replayed.peak() / 2, Budget.NO_LIMIT, () -> 0));
        long memory = System.nanoTime() - start;
        held.close();
        print("%s file=%d read_ms=%d/%d accounted=%d accounted_peak=%d heap=%d replay_ms=%d/%d "
                + "replay_accounted_peak=%d %s longest_unchecked_ms=%.1f late_ms=%.1f reached=%d/%d "
                + "half_the_peak=%s after_ms=%d",
                name, Files.size(path), firstReading / 1_000_000, reading / 1_000_000, kept, counting.peak(), heap,
                firstReplaying / 1_000_000, replaying / 1_000_000, replayed.peak(), outcome, longest / 1e6, late / 1e6,
                reached, DEADLINES, stopped ? "stopped" : "not-stopped", memory / 1_000_000);
    }

    /** Tells whether a limit of the budget ends a replay. */
    private static boolean stops(ModelFile model, PropertyFile property, CertificateFile certificate, Budget budget) {
        try {
            replay(model, property, certificate, budget);
            return false;
        } catch (LimitExceeded e) {
            return true;
        }
    }

    private static void print(String format, Object... values) {
        System.out.println(String.format(Locale.ROOT, format, values));
    }
}
