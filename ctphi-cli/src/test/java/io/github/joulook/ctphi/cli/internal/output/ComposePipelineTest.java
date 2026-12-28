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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.output.FaultyFiles.Fault;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.frontend.api.NetworkComposer;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.testkit.Composed;
import io.github.joulook.ctphi.testkit.ComposedFiles;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the run of {@code compose} where it does not go well: failing files, limits and interrupts at every
 * point, failing closings, and a failing standard error. Each run is also checked to hold no accounted
 * memory at its end.
 */
class ComposePipelineTest {

    private static final String EARLIER = "an earlier file\n";
    /** One automaton with 14 composed states and 14 edges. */
    private static final String CYCLE = "network N { events a, b; clocks x; automaton A { location l0 inv x <= 4;"
            + " location l1 inv x <= 3; location l2 inv x <= 1; location l3 inv x <= 3; init l0;"
            + " edge l0 -> l1 guard x == 4 reset x emit {a}; edge l1 -> l2 guard x == 3 reset x emit {a};"
            + " edge l2 -> l3 guard x == 1 emit {b}; edge l3 -> l2 guard x == 3 reset x emit {a}; } }";
    /** The second error is reported while the network is read, the first only at the end of the file. */
    private static final String TWO_ERRORS =
            "network N { events a, a; clocks true; automaton A { location l; init l; } }";
    private static final String TIME = "the limit on time was reached; no model written";
    private static final String INTERRUPTED = "interrupted; no model written";
    private static final String CLOSING = "internal error: java.lang.AssertionError: 'injected: closing';"
            + " no model written";

    @TempDir
    Path directory;

    private Path in;
    private Path out;
    private Path output;

    /** What a run ended with: its exit code, the lines on standard error and the files beside the output. */
    private record Outcome(int exit, List<String> lines, List<Path> files) {
    }

    @BeforeEach
    void createDirectories() throws IOException {
        in = Files.createDirectory(directory.resolve("in"));
        out = Files.createDirectory(directory.resolve("out"));
        output = out.resolve("o.ctm");
    }

    @AfterEach
    void removeTheHook() {
        HeldResults.closingHook = null;
    }

    private Path file(String name, String text) throws IOException {
        return Files.writeString(in.resolve(name), text);
    }

    private static List<InputFile> inputs(List<Path> paths) {
        return paths.stream().map(path -> new InputFile(path.toString(),
                InputKind.ofFileName(path.toString()).orElseThrow(), null)).toList();
    }

    private Outcome run(RunControl control, FileOps files, PrintStream err, ByteArrayOutputStream text, Path... inputs)
            throws IOException {
        int exit = ComposePipeline.run(new ComposeSpec(inputs(List.of(inputs)), null, null, false, output, err,
                control, files)).code();
        assertEquals(0, control.budget().accountedMemory());
        List<String> lines = new ArrayList<>();
        for (String line : text.toString(StandardCharsets.UTF_8).lines().toList()) {
            assertTrue(line.startsWith("ctphi: "), line);
            lines.add(line.substring("ctphi: ".length()));
        }
        try (Stream<Path> left = Files.list(out)) {
            return new Outcome(exit, lines, left.sorted().toList());
        }
    }

    private Outcome run(RunControl control, FileOps files, Path... inputs) throws IOException {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        return run(control, files, new PrintStream(text, false, StandardCharsets.UTF_8), text, inputs);
    }

    private Outcome run(Budget budget, Path... inputs) throws IOException {
        return run(new RunControl(budget), FileOps.SYSTEM, inputs);
    }

    private void ends(int exit, List<String> lines, Outcome outcome) {
        assertEquals(lines, outcome.lines());
        assertEquals(exit, outcome.exit());
        assertEquals(exit == 0 ? List.of(output) : List.of(), outcome.files());
    }

    private String wrote(String rest) {
        return "wrote '" + output + "': network " + rest;
    }

    private static String chain(int length) {
        return "network N { events ; clocks x; automaton A { location l; location dead inv x <= " + length
                + "; init l; } }";
    }

    // ------------------------------------------------------------------ failing files

    /**
     * Runs with failing files, with and without an earlier file at the output.
     *
     * @param kept whether an earlier file is still there afterwards
     * @param message the last line without its end; {@code @tmp} is the temporary file
     */
    private void fails(FaultyFiles files, boolean kept, String message, List<String> cleanup, Path input)
            throws IOException {
        for (boolean earlier : new boolean[] {false, true}) {
            Files.deleteIfExists(output);
            if (earlier) {
                Files.writeString(output, EARLIER);
            }
            Outcome outcome = run(new RunControl(Budget.unlimited()), files, input);
            Path temporary = files.creations().get(files.creations().size() - 1);
            List<String> expected = new ArrayList<>(List.of(message + "; no model written"));
            expected.addAll(cleanup);
            expected.replaceAll(line -> line.replace("@tmp", temporary.toString()));
            assertEquals(expected, outcome.lines());
            assertEquals(6, outcome.exit());
            List<Path> left = new ArrayList<>();
            if (cleanup.stream().anyMatch(line -> line.contains("left"))) {
                left.add(temporary);
            }
            if (earlier && kept) {
                left.add(output);
                assertEquals(EARLIER, Files.readString(output));
            }
            assertEquals(left, outcome.files());
            Files.deleteIfExists(temporary);
        }
    }

    /** Checks a fault as an I/O failure with one message and as an error with the reason. */
    private void fails(Fault fault, long writeLimit, boolean kept, String message, String reason) throws IOException {
        Path input = file("n.ctm", Composed.HANDSHAKE);
        fails(new FaultyFiles(writeLimit, fault), kept, message, List.of(), input);
        fails(new FaultyFiles(writeLimit, fault).asErrors(), kept, "internal error: java.lang.InternalError: '"
                + reason + "'", List.of(), input);
    }

    @Test
    void theTemporaryFileCannotBeMade() throws IOException {
        fails(Fault.CREATE, 0, true, "I/O error: cannot create the temporary file '@tmp':"
                + " 'injected: read-only directory'", "injected: read-only directory");
        fails(new FaultyFiles(0).errorAfterCreation(), true,
                "internal error: java.lang.OutOfMemoryError: 'injected: after the creation'", List.of(),
                in.resolve("n.ctm"));
        fails(new FaultyFiles(0, Fault.DELETE_TEMPORARY).errorAfterCreation(), true,
                "internal error: java.lang.OutOfMemoryError: 'injected: after the creation'",
                List.of("cleanup failed: left '@tmp'"), in.resolve("n.ctm"));
        fails(new FaultyFiles(0).collide(1000), true, "I/O error: cannot create a temporary file next to '" + output
                + "': 8 names were taken", List.of(), in.resolve("n.ctm"));
    }

    @Test
    void theEarlierFileCannotBeRemoved() throws IOException {
        fails(Fault.DELETE_DESTINATION, 0, true, "I/O error: cannot remove the existing output file '" + output
                + "', which is not this run's: 'injected: deletion refused'", "injected: deletion refused");
    }

    @Test
    void writingFails() throws IOException {
        fails(Fault.WRITE, 0, false, "I/O error: 'injected: no space left on device'",
                "injected: no space left on device");
        fails(new FaultyFiles(0, Fault.WRITE, Fault.DELETE_TEMPORARY), false,
                "I/O error: 'injected: no space left on device'", List.of("cleanup failed: left '@tmp'"),
                in.resolve("n.ctm"));
    }

    @Test
    void writingFailsAtEveryBlock() throws IOException {
        Path input = file("n.ctm", chain(1000));
        ends(0, List.of(wrote("'N' composed, 1002 states, 1002 edges, constraints closed")),
                run(Budget.unlimited(), input));
        long size = Files.size(output);
        assertTrue(size > 4 * 8192, "size: " + size);
        for (long limit = 0; limit < size; limit += 8192) {
            fails(new FaultyFiles(limit, Fault.WRITE), false, "I/O error: 'injected: no space left on device'",
                    List.of(), input);
        }
        ends(0, List.of(wrote("'N' composed, 1002 states, 1002 edges, constraints closed")),
                run(new RunControl(Budget.unlimited()), new FaultyFiles(size, Fault.WRITE), input));
    }

    @Test
    void publishingFails() throws IOException {
        fails(Fault.FORCE, 0, false, "I/O error: 'injected: force failed'", "injected: force failed");
        fails(Fault.CLOSE, 0, false, "I/O error: 'injected: close failed'", "injected: close failed");
        fails(Fault.MOVE, 0, false, "I/O error: '@tmp' and '" + output + "': 'injected'", "injected");
    }

    @Test
    void theDirectoryOfTheOutput() throws IOException {
        Path input = file("n.ctm", Composed.HANDSHAKE);
        Path real = output;
        FaultyFiles files = new FaultyFiles(0);
        output = out.resolve("none").resolve("o.ctm");
        Outcome missing = run(new RunControl(Budget.unlimited()), files, input);
        ends(6, List.of("I/O error: cannot create the temporary file '" + files.creations().get(0)
                + "': 'no such file or directory'; no model written"), missing);
        output = real;
        Files.writeString(output, EARLIER);
        Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            Assumptions.assumeFalse(Files.isWritable(out), "the file system lets this user write anyway");
            Outcome locked = run(new RunControl(Budget.unlimited()), files, input);
            assertEquals(List.of("I/O error: cannot create the temporary file '" + files.creations().get(1)
                    + "': 'permission denied'; no model written"), locked.lines());
            assertEquals(6, locked.exit());
            assertEquals(List.of(output), locked.files());
            assertEquals(EARLIER, Files.readString(output));
        } finally {
            Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    // ------------------------------------------------------------------ limits and interrupts

    @Test
    void theLimitOnStates() throws IOException {
        Path input = file("n.ctm", CYCLE);
        ends(0, List.of(wrote("'N' composed, 14 states, 14 edges, constraints closed")),
                run(Budget.of(14, Budget.NO_LIMIT, Budget.NO_LIMIT), input));
        ends(3, List.of("the limit on states was reached; no model written"),
                run(Budget.of(13, Budget.NO_LIMIT, Budget.NO_LIMIT), input));
        // The states of a graph in the same files count, too.
        Path graph = file("d.ctm", "dtg D { events a; state q; init q; }");
        ends(0, List.of(wrote("'N' composed, 14 states, 14 edges, constraints closed")),
                run(Budget.of(15, Budget.NO_LIMIT, Budget.NO_LIMIT), graph, input));
        ends(3, List.of("the limit on states was reached; no model written"),
                run(Budget.of(14, Budget.NO_LIMIT, Budget.NO_LIMIT), graph, input));
    }

    @Test
    void everyRequestForMemoryCanFail() throws IOException {
        Path[] metro = Composed.METRO_FILES.toArray(Path[]::new);
        String warning = "'" + metro[1] + "':3:9: warning W-TG-COUNT: '#clocks' gives 2, but the file has 1";
        String memory = "the limit on memory was reached; no model written";
        String success = wrote("'system' composed, 31 states, 31 edges, constraints closed");
        MemoryFaults recording = MemoryFaults.recording();
        ends(0, List.of(warning, success), run(recording.budget(), metro));
        assertTrue(recording.requests().size() > 100);
        boolean warned = false;
        for (int request = 1; request <= recording.requests().size(); request++) {
            Outcome outcome = run(MemoryFaults.failingAt(request).budget(), metro);
            warned |= outcome.lines().size() > 1;
            ends(3, warned ? List.of(warning, memory) : List.of(memory), outcome);
        }
        assertTrue(warned);
        ends(3, List.of(warning, memory), run(Budget.of(Budget.NO_LIMIT, recording.peak() - 1, Budget.NO_LIMIT),
                metro));
        ends(0, List.of(warning, success), run(Budget.of(Budget.NO_LIMIT, recording.peak(), Budget.NO_LIMIT),
                metro));
    }

    /** Returns a budget that calls {@code atPoll} with the number of each poll, from 1, and ends at one of them. */
    private static Budget polled(long deadline, LongConsumer atPoll) {
        long[] polls = {0};
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, deadline, () -> {
            atPoll.accept(++polls[0]);
            return polls[0];
        });
    }

    private long polls(Path... inputs) throws IOException {
        long[] polls = {0};
        run(polled(Budget.NO_LIMIT - 1, poll -> polls[0] = poll), inputs);
        return polls[0];
    }

    private Outcome interruptedAt(long poll, Path... inputs) throws IOException {
        // The flag is set in the poll before, after its own check of the flag.
        Budget[] budget = {null};
        budget[0] = polled(Budget.NO_LIMIT - 1, number -> {
            if (number == poll - 1) {
                budget[0].interrupt();
            }
        });
        if (poll == 1) {
            budget[0].interrupt();
        }
        return run(budget[0], inputs);
    }

    /**
     * Ends a run at every poll, by the time limit and by an interrupt. The diagnostics are told as soon as
     * they are recorded, each once and in their order, and then the cause.
     *
     * @param diagnostics what is recorded in the end
     * @param rejected the exit code after a limit once the first of them is recorded
     * @param leastWith the least number of polls at which all of them are recorded
     */
    private void stopsAtEveryPoll(List<String> diagnostics, int rejected, int leastWith, Path... inputs)
            throws IOException {
        long polls = polls(inputs);
        int seen = 0;
        int complete = 0;
        for (long poll = 1; poll <= polls; poll++) {
            Outcome late = run(polled(poll - 1, number -> { }), inputs);
            int size = late.lines().size();
            assertTrue(size > seen, "poll " + poll + ": " + late.lines());
            seen = size - 1;
            complete += seen == diagnostics.size() ? 1 : 0;
            List<String> expected = new ArrayList<>(diagnostics);
            expected.retainAll(late.lines());
            assertEquals(seen, expected.size());
            expected.add(TIME);
            ends(seen == 0 ? 3 : rejected, expected, late);
            expected.set(seen, INTERRUPTED);
            ends(6, expected, interruptedAt(poll, inputs));
        }
        assertTrue(complete >= leastWith, complete + " of " + polls);
    }

    @Test
    void theRunStopsAtEveryPoll() throws IOException {
        stopsAtEveryPoll(List.of(), 3, 1, file("n.ctm", Composed.HANDSHAKE));
        stopsAtEveryPoll(List.of(), 3, 1, file("chain.ctm", chain(300)));
    }

    @Test
    void whatWasRecordedIsToldBeforeTheCause() throws IOException {
        Path wrong = file("wrong.ctm", "dtg true { events a; state q; init q; }");
        stopsAtEveryPoll(List.of("'" + wrong + "':1:5: error E-CTM-RESERVED: 'true' is a reserved word and cannot be"
                + " a name"), 4, 2, wrong, file("n.ctm", Composed.HANDSHAKE));
        Path first = Composed.METRO_FILES.get(1);
        stopsAtEveryPoll(List.of("'" + first + "':3:9: warning W-TG-COUNT: '#clocks' gives 2, but the file has 1"),
                3, 2, first, Composed.METRO_FILES.get(0));
    }

    @Test
    void diagnosticsAreSortedAlsoWhenTheCountOfTheirSortStops() throws IOException {
        Path input = file("n.ctm", TWO_ERRORS);
        List<String> lines = List.of(
                "'" + input + "':1:23: error E-CTM-DUP: event 'a' is declared twice in network N (first at line 1)",
                "'" + input + "':1:33: error E-CTM-RESERVED: 'true' is a reserved word and cannot be a name");
        ends(4, List.of(lines.get(0), lines.get(1), "inputs rejected; no model written"),
                run(Budget.unlimited(), input));
        // The count of the sort is the last poll of a run that is rejected.
        stopsAtEveryPoll(lines, 4, 1, input);
    }

    @Test
    void theTimeLimitIsReachedInTheLastWrite() throws IOException {
        boolean[] late = {false};
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> late[0] ? 1 : 0);
        FileOps files = new FileOps() {
            @Override
            public WritableFile createNew(Path path) throws IOException {
                WritableFile file = SYSTEM.createNew(path);
                return new WritableFile() {
                    @Override
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        // The file is shorter than one block, so this is its only write.
                        file.write(bytes, offset, length);
                        late[0] = true;
                    }

                    @Override
                    public void force() throws IOException {
                        file.force();
                    }

                    @Override
                    public void close() throws IOException {
                        file.close();
                    }
                };
            }

            @Override
            public void delete(Path path) throws IOException {
                SYSTEM.delete(path);
            }

            @Override
            public void moveAtomically(Path source, Path target) throws IOException {
                SYSTEM.moveAtomically(source, target);
            }
        };
        ends(3, List.of(TIME), run(new RunControl(budget), files, file("n.ctm", Composed.HANDSHAKE)));
        assertTrue(late[0]);
    }

    @Test
    void anInterruptAtTheCommit() throws IOException {
        Path input = file("n.ctm", Composed.HANDSHAKE);
        long polls = polls(input);
        Budget[] budget = {null};
        budget[0] = polled(Budget.NO_LIMIT - 1, number -> {
            if (number == polls) {
                budget[0].interrupt();
            }
        });
        ends(6, List.of(INTERRUPTED), run(budget[0], input));

        RunControl control = new RunControl(Budget.unlimited());
        ends(0, List.of(wrote("'N' composed, 5 states, 5 edges, constraints closed")),
                run(control, new FaultyFiles(0).beforeForce(control::signal), input));
        assertTrue(control.shutdownInProgress());
        assertFalse(control.budget().isInterrupted());
    }

    // ------------------------------------------------------------------ failing closings and standard error

    /** Makes the first closing of a result fail, after the result has given its bytes back. */
    private static int[] failingClosing() {
        int[] closings = {0};
        HeldResults.closingHook = result -> {
            if (++closings[0] == 1) {
                throw new AssertionError("injected: closing");
            }
        };
        return closings;
    }

    @Test
    void aFailedClosingBeforeThePublication() throws IOException {
        Path cycle = file("n.ctm", CYCLE);
        failingClosing();
        ends(6, List.of(CLOSING), run(Budget.of(13, Budget.NO_LIMIT, Budget.NO_LIMIT), cycle));
        Path wrong = file("wrong.ctm", TWO_ERRORS);
        failingClosing();
        Outcome rejected = run(Budget.unlimited(), wrong);
        assertEquals(3, rejected.lines().size());
        assertTrue(rejected.lines().get(0).contains(":1:23: ") && rejected.lines().get(1).contains(":1:33: "));
        ends(6, List.of(rejected.lines().get(0), rejected.lines().get(1), CLOSING), rejected);
        long[] composing = {0};
        run(polled(Budget.NO_LIMIT - 1, poll -> {
            if (StackWalker.getInstance().walk(frames -> frames.anyMatch(
                    frame -> frame.getClassName().equals(NetworkComposer.class.getName())))) {
                composing[0] = poll;
            }
        }), cycle);
        assertTrue(composing[0] > 0, "the composition polls");
        failingClosing();
        ends(6, List.of(CLOSING), interruptedAt(composing[0], cycle));
        failingClosing();
        ends(6, List.of("I/O error: 'injected: no space left on device'; no model written"),
                run(new RunControl(Budget.unlimited()), new FaultyFiles(0, Fault.WRITE), cycle));
    }

    @Test
    void aFailedClosingAfterThePublication() throws IOException {
        Path input = file("n1.ctm", Composed.HANDSHAKE);
        int[] closings = failingClosing();
        ends(0, List.of(wrote("'N' composed, 5 states, 5 edges, constraints closed")),
                run(Budget.unlimited(), input));
        assertEquals(2, closings[0], "the graph and the file");
        assertEquals(ComposedFiles.expected("handshake"), Files.readString(output));
    }

    @Test
    void theGraphIsClosedFirst() throws IOException {
        List<String> closed = new ArrayList<>();
        HeldResults.closingHook = result -> closed.add(result.getClass().getSimpleName());
        run(Budget.unlimited(), Composed.METRO_FILES.toArray(Path[]::new));
        assertEquals(List.of("ComposedGraph", "NetworkDeclaration", "ComponentFile", "ComponentFile"), closed);
    }

    /** Runs with a standard error that behaves as {@code atWrite} at each print, given its number. */
    private Outcome runWithError(IntConsumer atWrite, Path... inputs) throws IOException {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        int[] prints = {0};
        PrintStream err = new PrintStream(text, false, StandardCharsets.UTF_8) {
            @Override
            public void print(String line) {
                atWrite.accept(++prints[0]);
                super.print(line);
            }
        };
        return run(new RunControl(Budget.unlimited()), FileOps.SYSTEM, err, text, inputs);
    }

    @Test
    void aStandardErrorThatFails() throws IOException {
        Path input = file("n1.ctm", Composed.HANDSHAKE);
        PrintStream broken = new PrintStream(new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("closed");
            }
        }, false, StandardCharsets.UTF_8);
        ends(0, List.of(), run(new RunControl(Budget.unlimited()), FileOps.SYSTEM, broken,
                new ByteArrayOutputStream(), input));
        assertEquals(ComposedFiles.expected("handshake"), Files.readString(output));
        IntConsumer error = number -> {
            throw new AssertionError("injected: printing");
        };
        ends(0, List.of(), runWithError(error, input));
        assertEquals(ComposedFiles.expected("handshake"), Files.readString(output));

        // An error while the diagnostics are told comes before the publication.
        Path[] metro = Composed.METRO_FILES.toArray(Path[]::new);
        Files.delete(output);
        ends(6, List.of("internal error: java.lang.AssertionError: 'injected: printing'; no model written"),
                runWithError(number -> {
                    if (number == 1) {
                        error.accept(1);
                    }
                }, metro));
        ends(6, List.of(), runWithError(error, metro));
    }

    // ------------------------------------------------------------------ accounting

    @Test
    void theDiagnosticsAndTheHeaderAreAccounted() throws IOException {
        MemoryFaults recording = MemoryFaults.recording();
        run(recording.budget(), Composed.METRO_FILES.toArray(Path[]::new));
        String warning = "'#clocks' gives 2, but the file has 1";
        assertEquals(List.of(RunContext.diagnosticBytes(new Diagnostic(Diagnostic.Severity.WARNING, "W-TG-COUNT",
                Composed.METRO_FILES.get(1).toString(), 3, 9, warning))), requests(recording, "ComposePipeline.keep"));
        List<String> lines = ComposedFiles.expected("METRO").lines().toList();
        List<Long> header = new ArrayList<>();
        // The title, the line before the sources, two sources, two lines on components and two on the graph.
        for (String line : lines.subList(0, 8)) {
            header.add(8 + Estimates.string(line.length()));
        }
        assertTrue(lines.get(8).startsWith("// A state's label "));
        assertEquals(header, requests(recording, "ComposeTexts.charge"));
    }

    private static List<Long> requests(MemoryFaults recording, String site) {
        return recording.requests().stream().filter(request -> request.site().equals(site))
                .map(MemoryFaults.Request::bytes).toList();
    }

    @Test
    void theWorkOfTheHeaderAndOfTheSelectionIsCounted() throws IOException {
        long[] polls = {0};
        Budget budget = polled(Budget.NO_LIMIT - 1, poll -> polls[0] = poll);
        List<Path> sources = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            sources.add(Path.of("s" + "x".repeat(200) + i + ".ctm"));
        }
        Budget.Meter meter = budget.meter();
        try (Reservation storage = budget.reserve(0)) {
            long before = polls[0];
            List<String> lines = ComposeTexts.header(inputs(sources), false, "N", false, storage, meter);
            long size = lines.stream().mapToLong(String::length).sum();
            assertTrue(polls[0] - before >= size / 2048, polls[0] - before + " polls for " + size);
        }
        Path many = file("many.ctm", "dtg D%d { events a; state q; init q; }\n".repeat(5000).lines()
                .reduce(new StringBuilder(), (text, line) -> text.append(line.replace("%d", "" + text.length()))
                        .append('\n'), StringBuilder::append).toString());
        try (ModelFile model = ModelReader.readCtm(many, "many.ctm", Budget.unlimited(), diagnostic -> { })) {
            assertEquals(5000, model.declarations().size());
            long before = polls[0];
            List<Diagnostic> diagnostics = new ArrayList<>();
            assertNull(NetworkSelection.select(List.of(model), "N", budget.meter(), diagnostics::add));
            assertEquals(1, diagnostics.size());
            assertTrue(polls[0] - before - 1 >= 5000 / 1024, "polls: " + (polls[0] - before));
        }
        assertEquals(0, budget.accountedMemory());
    }
}
