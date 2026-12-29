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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.output.FaultyFiles.Fault;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.replay.api.Replay;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.function.LongConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the run of {@code replay} where it does not go well: limits and interrupts at every point,
 * failing closings and failing outputs, files that cannot be read; and what it accounts and counts. Each
 * run is also checked to hold no accounted memory at its end.
 */
class ReplayBodyTest {

    private static final String EARLIER = "an earlier file\n";
    private static final String MODEL_LINE = "model: dtg \"waiting\", states 2, edges 2";
    private static final List<String> BOTH = List.of("inputs: accepted", "stop: none", MODEL_LINE,
            "c5.ctc CONFIRMED", "c7.ctc CONFIRMED", "status: interrupted=no exit=0");
    private static final String CLOSING = "ctphi: internal error: java.lang.AssertionError: 'injected: closing 1';"
            + " no report published";

    @TempDir
    Path directory;

    private Path out;
    private Path output;
    private ReplayFiles files;
    private Path c5;
    private Path c7;

    /**
     * What a run ended with.
     *
     * @param exit the exit code, or empty
     * @param report the report at the output, or null if there is no file
     * @param lines the lines of standard error
     * @param left every file beside the output, the output included
     */
    private record Outcome(OptionalInt exit, String report, List<String> lines, List<Path> left) {

        List<String> summary() {
            return ReplayFiles.summary(report);
        }
    }

    @BeforeEach
    void createFiles() throws IOException {
        out = Files.createDirectory(directory.resolve("out"));
        output = out.resolve("r.txt");
        files = new ReplayFiles(directory, ReplayFiles.MODEL, ReplayFiles.PROPERTY);
        c5 = files.tooLate("c5.ctc", "within5", "5");
        c7 = files.tooLate("c7.ctc", "within7", "7");
    }

    @AfterEach
    void removeTheHooks() {
        HeldResults.closingHook = null;
        ReadStep.handOverHook = null;
    }

    private OutputSpec spec(RunControl control, FileOps operations, Path to, OutputStream standardOutput,
            PrintStream err, List<String> certificates) {
        List<InputFile> inputs = new ArrayList<>();
        inputs.add(new InputFile(files.model().toString(), InputKind.CTM, null));
        inputs.add(new InputFile(files.property().toString(), InputKind.CTP, null));
        certificates.forEach(certificate -> inputs.add(new InputFile(certificate, InputKind.CTC, null)));
        return new OutputSpec(Report.Kind.REPLAY, ReportFormat.TEXT, inputs, to, null, "test", standardOutput, err,
                control, operations);
    }

    private ReplayBody body(List<String> certificates, List<String> selection) {
        return new ReplayBody(List.of(files.model().toString()), files.property().toString(), certificates, null,
                selection, false);
    }

    private static List<String> strings(Path... paths) {
        return Stream.of(paths).map(Path::toString).toList();
    }

    private Outcome run(RunControl control, FileOps operations, List<String> certificates) throws IOException {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        OptionalInt exit = ReportPipeline.run(spec(control, operations, output, OutputStream.nullOutputStream(),
                new PrintStream(err, false, StandardCharsets.UTF_8), certificates), body(certificates, null));
        assertEquals(0, control.budget().accountedMemory());
        try (Stream<Path> left = Files.list(out)) {
            return new Outcome(exit, Files.exists(output) ? Files.readString(output) : null,
                    err.toString(StandardCharsets.UTF_8).lines().toList(), left.sorted().toList());
        }
    }

    private Outcome run(Budget budget, Path... certificates) throws IOException {
        Files.deleteIfExists(output);
        Outcome outcome = run(new RunControl(budget), FileOps.SYSTEM, strings(certificates));
        assertEquals(List.of(), outcome.lines());
        assertEquals(List.of(output), outcome.left());
        return outcome;
    }

    /** Checks that a run ended with an internal or output error: exit 6, one message, no file left. */
    private void aborts(String message, Outcome outcome) {
        assertEquals(List.of(message), outcome.lines());
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(List.of(), outcome.left());
    }

    @Test
    void theRunWithoutAFailure() throws IOException {
        assertEquals(BOTH, run(Budget.unlimited(), c5, c7).summary());
    }

    /** A model with more edges than states. */
    @Test
    void theReportHasTheFactsOfTheModel() throws IOException {
        Files.writeString(files.model(), ReplayFiles.MODEL.replace("init q0;", "edge q1 -> q1 [2,2]; init q0;"));
        c5 = files.tooLate("c5.ctc", "within5", "5");
        assertEquals("model: dtg \"waiting\", states 2, edges 3", run(Budget.unlimited(), c5).summary().get(2));
    }

    // ------------------------------------------------------------------ limits and interrupts

    /** Returns a budget that calls {@code atPoll} with the number of each poll, from 1, and ends at one of them. */
    private static Budget polled(long deadline, LongConsumer atPoll) {
        long[] polls = {0};
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, deadline, () -> {
            atPoll.accept(++polls[0]);
            return polls[0];
        });
    }

    private long polls(Path... certificates) throws IOException {
        long[] polls = {0};
        run(polled(Budget.NO_LIMIT - 1, poll -> polls[0] = poll), certificates);
        return polls[0];
    }

    private Outcome interruptedAt(long poll, Path... certificates) throws IOException {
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
        return run(budget[0], certificates);
    }

    private static List<String> summary(String accepted, String stop, String model, String status, String... records) {
        List<String> lines = new ArrayList<>(List.of("inputs: " + accepted, "stop: " + stop, model));
        lines.addAll(List.of(records));
        lines.add("status: " + status);
        return lines;
    }

    /**
     * The reports of a run on two certificates that is ended ever later, by the end of the whole run:
     * before the inputs are accepted, before the model is recorded, before the first replay, in it,
     * between the two and in the second.
     */
    private static List<List<String>> endings(String cause, String status) {
        String none = "model: none (not built)";
        return List.of(
                summary("not accepted", cause, none, status),
                summary("accepted", cause, none, status, "c5.ctc " + cause + ", not started",
                        "c7.ctc " + cause + ", not started"),
                summary("accepted", cause, MODEL_LINE, status, "c5.ctc " + cause + ", not started",
                        "c7.ctc " + cause + ", not started"),
                summary("accepted", "none", MODEL_LINE, status, "c5.ctc " + cause + ", started",
                        "c7.ctc " + cause + ", not started"),
                summary("accepted", cause, MODEL_LINE, status, "c5.ctc CONFIRMED", "c7.ctc " + cause + ", not started"),
                summary("accepted", "none", MODEL_LINE, status, "c5.ctc CONFIRMED", "c7.ctc " + cause + ", started"));
    }

    private static void addNew(List<List<String>> seen, List<String> summary) {
        if (seen.isEmpty() || !seen.get(seen.size() - 1).equals(summary)) {
            seen.add(summary);
        }
    }

    @Test
    void theRunStopsAtEveryPoll() throws IOException {
        long polls = polls(c5, c7);
        List<List<String>> late = new ArrayList<>();
        List<List<String>> interrupted = new ArrayList<>();
        for (long poll = 1; poll <= polls; poll++) {
            Outcome outcome = run(polled(poll - 1, number -> { }), c5, c7);
            assertEquals(OptionalInt.of(3), outcome.exit());
            addNew(late, outcome.summary());
            outcome = interruptedAt(poll, c5, c7);
            assertEquals(OptionalInt.empty(), outcome.exit());
            addNew(interrupted, outcome.summary());
        }
        assertEquals(endings("LIMIT (time)", "interrupted=no exit=3"), late);
        assertEquals(endings("INTERRUPTED", "interrupted=yes exit=none"), interrupted);
    }

    /** What was recorded before the run was ended is in the report, and an error decides the exit code. */
    @Test
    void aRunWithAnErrorStopsAtEveryPoll() throws IOException {
        Path broken = Files.writeString(directory.resolve("broken.ctc"),
                Files.readString(c5).replace("end\n", ""));
        List<String> whole = List.of("E-CTC-SYNTAX", "inputs: not accepted", "stop: none",
                "model: none (not built)", "status: interrupted=no exit=4");
        assertEquals(whole, run(Budget.unlimited(), broken, c7).summary());
        long polls = polls(broken, c7);
        List<List<String>> late = new ArrayList<>();
        List<List<String>> interrupted = new ArrayList<>();
        for (long poll = 1; poll <= polls; poll++) {
            addNew(late, run(polled(poll - 1, number -> { }), broken, c7).summary());
            addNew(interrupted, interruptedAt(poll, broken, c7).summary());
        }
        List<String> before = endings("LIMIT (time)", "interrupted=no exit=3").get(0);
        List<String> after = new ArrayList<>(endings("LIMIT (time)", "interrupted=no exit=4").get(0));
        after.add(0, "E-CTC-SYNTAX");
        assertEquals(List.of(before, after), late);
        before = endings("INTERRUPTED", "interrupted=yes exit=none").get(0);
        after = new ArrayList<>(before);
        after.add(0, "E-CTC-SYNTAX");
        assertEquals(List.of(before, after), interrupted);
    }

    /** A limit on memory inside a replay ends this replay only; one before the first replay ends the run. */
    @Test
    void everyRequestForMemoryCanFail() throws IOException {
        MemoryFaults recording = MemoryFaults.recording();
        assertEquals(BOTH, run(recording.budget(), c5, c7).summary());
        List<List<String>> seen = new ArrayList<>();
        // The first request, for 0 bytes, is made by the report's own storage before the running phase.
        assertEquals("RunContext.<init>", recording.requests().get(0).site());
        for (int request = 2; request <= recording.requests().size(); request++) {
            MemoryFaults faults = MemoryFaults.failingAt(request);
            Outcome outcome = run(faults.budget(), c5, c7);
            assertEquals(OptionalInt.of(3), outcome.exit(), recording.requests().get(request - 1).toString());
            assertEquals(recording.requests().get(request - 1).site(), faults.failed().orElseThrow().site());
            addNew(seen, outcome.summary());
        }
        String status = "interrupted=no exit=3";
        String cause = "LIMIT (memory)";
        List<List<String>> endings = endings(cause, status);
        assertEquals(List.of(endings.get(0), endings.get(1),
                summary("accepted", "none", MODEL_LINE, status, "c5.ctc " + cause + ", started", "c7.ctc CONFIRMED"),
                summary("accepted", "none", MODEL_LINE, status, "c5.ctc CONFIRMED", "c7.ctc " + cause + ", started")),
                seen);
    }

    @Test
    void theLimitOnMemory() throws IOException {
        Path large = files.doubling("large.ctc", "within5", 3000);
        MemoryFaults recording = MemoryFaults.recording();
        List<String> whole = new ArrayList<>(BOTH);
        whole.set(3, "large.ctc CONFIRMED");
        assertEquals(whole, run(recording.budget(), large, c7).summary());
        long peak = recording.peak();
        assertEquals(whole, run(Budget.of(Budget.NO_LIMIT, peak, Budget.NO_LIMIT), large, c7).summary());
        assertEquals(summary("accepted", "none", MODEL_LINE, "interrupted=no exit=3",
                "large.ctc LIMIT (memory), started", "c7.ctc CONFIRMED"),
                run(Budget.of(Budget.NO_LIMIT, peak - 1, Budget.NO_LIMIT), large, c7).summary());
        // A limit that the reading of this certificate exceeds, and that of the others does not.
        MemoryFaults small = MemoryFaults.recording();
        run(small.budget(), c5, c7);
        Outcome reading = run(Budget.of(Budget.NO_LIMIT, small.peak(), Budget.NO_LIMIT), c7, large);
        assertEquals(endings("LIMIT (memory)", "interrupted=no exit=3").get(0), reading.summary());
        assertTrue(reading.report().contains(ReplayFiles.digest(c7)));
        assertFalse(reading.report().contains(ReplayFiles.digest(large)));
    }

    @Test
    void theLimitOnStates() throws IOException {
        assertEquals(BOTH, run(Budget.of(2, Budget.NO_LIMIT, Budget.NO_LIMIT), c5, c7).summary());
        assertEquals(endings("LIMIT (states)", "interrupted=no exit=3").get(0),
                run(Budget.of(1, Budget.NO_LIMIT, Budget.NO_LIMIT), c5, c7).summary());
    }

    // ------------------------------------------------------------------ failing closings

    /** Makes every closing of a result fail, after the result has given its bytes back. */
    private static List<String> failingClosings() {
        List<String> closed = new ArrayList<>();
        HeldResults.closingHook = result -> {
            closed.add(result.getClass().getSimpleName());
            throw new AssertionError("injected: closing " + closed.size());
        };
        return closed;
    }

    /** Runs with failing closings and checks that the first is reported and the others take place. */
    private void failsToClose(List<String> expected, Budget budget, Path... certificates) throws IOException {
        Files.writeString(output, EARLIER);
        List<String> closed = failingClosings();
        aborts(CLOSING, run(new RunControl(budget), FileOps.SYSTEM, strings(certificates)));
        assertEquals(expected, closed);
    }

    /** The certificates, the last one first; then what the reading of the other files holds. */
    private static final List<String> ALL = List.of("CertificateFile", "CertificateFile", "Inputs",
            "CrossFileResult", "Reservation", "PropertyFile", "ModelFile");

    @Test
    void aFailedClosingIsAnInternalErrorHoweverTheRunEnds() throws IOException {
        failsToClose(ALL, Budget.unlimited(), c5, c7);
        failsToClose(ALL, Budget.unlimited(), c5, Files.writeString(directory.resolve("x.ctc"), "x"));
        // The target may come within 7 time units, and at the decided position only 3 have passed, so the
        // certificate is rejected.
        Path early = files.tooLate("early.ctc", "within7", "2");
        HeldResults.closingHook = null;
        Outcome rejected = run(Budget.unlimited(), c5, early);
        assertEquals(OptionalInt.of(1), rejected.exit());
        assertTrue(rejected.summary().get(4).startsWith("early.ctc REJECTED "), rejected.report());
        failsToClose(ALL, Budget.unlimited(), c5, early);
        long[] replaying = {0};
        HeldResults.closingHook = null;
        Files.deleteIfExists(output);
        run(polled(Budget.NO_LIMIT - 1, poll -> {
            if (StackWalker.getInstance().walk(frames -> frames.anyMatch(
                    frame -> frame.getClassName().equals(Replay.class.getName())))) {
                replaying[0] = poll;
            }
        }), c5, c7);
        assertTrue(replaying[0] > 0, "a replay polls");
        failsToClose(ALL, polled(replaying[0] - 1, poll -> { }), c5, c7);
        Budget[] budget = {null};
        budget[0] = polled(Budget.NO_LIMIT - 1, poll -> {
            if (poll == replaying[0] - 1) {
                budget[0].interrupt();
            }
        });
        failsToClose(ALL, budget[0], c5, c7);
    }

    /** An internal error under way is reported, not the failed closing that follows it. */
    @Test
    void anEarlierInternalErrorStays() throws IOException {
        List<String> handOvers = new ArrayList<>();
        ReadStep.handOverHook = handOvers::add;
        run(Budget.unlimited(), c5, c7);
        assertEquals(ALL.size(), handOvers.size());
        for (int number = 1; number <= ALL.size(); number++) {
            Files.writeString(output, EARLIER);
            int failing = number;
            int[] calls = {0};
            ReadStep.handOverHook = what -> {
                if (++calls[0] == failing) {
                    throw new AssertionError("injected: hand-over");
                }
            };
            List<String> closed = failingClosings();
            aborts("ctphi: internal error: java.lang.AssertionError: 'injected: hand-over'; no report published",
                    run(new RunControl(Budget.unlimited()), FileOps.SYSTEM, strings(c5, c7)));
            assertEquals(ALL.subList(ALL.size() - number, ALL.size()), closed);
        }
    }

    @Test
    void everythingIsClosedBeforeTheReportIsWritten() throws IOException {
        List<String> events = new ArrayList<>();
        HeldResults.closingHook = result -> events.add(result.getClass().getSimpleName());
        FileOps operations = new FileOps() {
            @Override
            public WritableFile createNew(Path path) throws IOException {
                WritableFile file = SYSTEM.createNew(path);
                return new WritableFile() {
                    @Override
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        events.add("write");
                        file.write(bytes, offset, length);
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
        assertEquals(BOTH, run(new RunControl(Budget.unlimited()), operations, strings(c5, c7)).summary());
        assertEquals(ALL, events.subList(0, ALL.size()));
        assertTrue(events.size() > ALL.size());
        assertTrue(events.subList(ALL.size(), events.size()).stream().allMatch("write"::equals), events.toString());
    }

    // ------------------------------------------------------------------ failing outputs

    private void fails(FaultyFiles operations, boolean kept, String message, boolean left) throws IOException {
        for (boolean earlier : new boolean[] {false, true}) {
            Files.deleteIfExists(output);
            if (earlier) {
                Files.writeString(output, EARLIER);
            }
            Outcome outcome = run(new RunControl(Budget.unlimited()), operations, strings(c5, c7));
            Path temporary = operations.creations().get(operations.creations().size() - 1);
            List<String> lines = new ArrayList<>(List.of("ctphi: " + message.replace("@tmp", temporary.toString())
                    + "; no report published"));
            List<Path> expected = new ArrayList<>();
            if (left) {
                lines.add("ctphi: cleanup failed: left '" + temporary + "'");
                expected.add(temporary);
            }
            if (earlier && kept) {
                expected.add(output);
                assertEquals(EARLIER, outcome.report());
            }
            assertEquals(lines, outcome.lines());
            assertEquals(OptionalInt.of(6), outcome.exit());
            assertEquals(expected, outcome.left());
            Files.deleteIfExists(temporary);
        }
    }

    @Test
    void aReportFileThatCannotBePublished() throws IOException {
        fails(new FaultyFiles(0, Fault.CREATE), true, "I/O error: cannot create the temporary file '@tmp':"
                + " 'injected: read-only directory'", false);
        fails(new FaultyFiles(0, Fault.WRITE), false, "I/O error: 'injected: no space left on device'", false);
        fails(new FaultyFiles(0, Fault.WRITE, Fault.DELETE_TEMPORARY), false,
                "I/O error: 'injected: no space left on device'", true);
        fails(new FaultyFiles(0, Fault.FORCE), false, "I/O error: 'injected: force failed'", false);
        fails(new FaultyFiles(0, Fault.CLOSE), false, "I/O error: 'injected: close failed'", false);
        fails(new FaultyFiles(0, Fault.MOVE), false, "I/O error: '@tmp' and '" + output + "': 'injected'", false);
    }

    @Test
    void anEarlierReportThatCannotBeRemoved() throws IOException {
        Files.writeString(output, EARLIER);
        Outcome outcome = run(new RunControl(Budget.unlimited()), new FaultyFiles(0, Fault.DELETE_DESTINATION),
                strings(c5, c7));
        assertEquals(List.of("ctphi: I/O error: cannot remove the existing output file '" + output
                + "', which is not this run's: 'injected: deletion refused'; no report published"), outcome.lines());
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(List.of(output), outcome.left());
        assertEquals(EARLIER, outcome.report());
    }

    /** Runs with standard output for the report and returns the line on standard error. */
    private String toStandardOutput(OutputStream standardOutput, List<String> certificates) {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        RunControl control = new RunControl(Budget.unlimited());
        assertEquals(OptionalInt.of(6), ReportPipeline.run(spec(control, FileOps.SYSTEM, null, standardOutput,
                new PrintStream(err, false, StandardCharsets.UTF_8), certificates), body(certificates, null)));
        assertEquals(0, control.budget().accountedMemory());
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aStandardOutputThatFails() throws IOException {
        // Enough records that the report is longer than one write.
        List<String> certificates = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            certificates.add(files.tooLate("many" + i + ".ctc", "within5", "5").toString());
        }
        ByteArrayOutputStream received = new ByteArrayOutputStream();
        OutputStream closedPipe = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                if (received.size() > 0) {
                    throw new IOException("injected: closed");
                }
                received.write(bytes, offset, length);
            }
        };
        assertEquals("ctphi: I/O error on standard output: 'injected: closed'; no complete report was delivered\n",
                toStandardOutput(closedPipe, certificates));
        assertTrue(received.size() > 0);
        assertFalse(received.toString(StandardCharsets.UTF_8).contains("END ctphi-report-1"));

        ByteArrayOutputStream whole = new ByteArrayOutputStream() {
            @Override
            public void flush() throws IOException {
                throw new IOException("injected: flush");
            }
        };
        assertEquals("ctphi: I/O error on standard output: 'injected: flush'; delivery of the report could not be"
                + " confirmed\n", toStandardOutput(whole, strings(c5, c7)));
        assertEquals(BOTH, ReplayFiles.summary(whole.toString(StandardCharsets.UTF_8)));
    }

    // ------------------------------------------------------------------ files that cannot be read

    /** Every file is read whatever is wrong with the others, and the report has the digests of those read. */
    @Test
    void theOtherFilesAreReadWhenOneCannotBe() throws IOException {
        List<Path> all = List.of(files.model(), files.property(), c5, c7);
        for (Path missing : all) {
            byte[] bytes = Files.readAllBytes(missing);
            Files.delete(missing);
            Outcome outcome = run(Budget.unlimited(), c5, c7);
            Files.write(missing, bytes);
            assertEquals(List.of("E-IO-READ", "inputs: not accepted", "stop: none", "model: none (not built)",
                    "status: interrupted=no exit=4"), outcome.summary());
            assertTrue(outcome.report().contains("diagnostic: error E-IO-READ \"" + missing
                    + "\" \"cannot read the file: no such file\"\n"), outcome.report());
            for (Path path : all) {
                String kind = path.toString().substring(path.toString().length() - 3);
                assertTrue(outcome.report().contains("input:      \"" + path + "\" " + kind + " "
                        + (path.equals(missing) ? "none" : ReplayFiles.digest(path)) + "\n"), outcome.report());
            }
        }
    }

    /** A run whose certificates are all missing ends at a limit or an interrupt between any two of them. */
    @Test
    void theRunStopsBetweenCertificatesThatCannotBeRead() throws IOException {
        Path[] missing = new Path[4];
        for (int i = 0; i < missing.length; i++) {
            missing[i] = directory.resolve("missing" + i + ".ctc");
        }
        List<Long> reading = new ArrayList<>();
        Outcome whole = run(polled(Budget.NO_LIMIT - 1, poll -> {
            if (StackWalker.getInstance().walk(frames -> frames.anyMatch(
                    frame -> frame.getClassName().equals(ReplayBody.class.getName())
                            && frame.getMethodName().equals("read")))) {
                reading.add(poll);
            }
        }), missing);
        assertEquals(OptionalInt.of(4), whole.exit());
        assertEquals(missing.length, reading.size());
        for (int before = 0; before < missing.length; before++) {
            List<String> late = new ArrayList<>(Collections.nCopies(before, "E-IO-READ"));
            late.addAll(endings("LIMIT (time)", "interrupted=no exit=" + (before == 0 ? 3 : 4)).get(0));
            assertEquals(late, run(polled(reading.get(before) - 1, poll -> { }), missing).summary());
            List<String> interrupted = new ArrayList<>(Collections.nCopies(before, "E-IO-READ"));
            interrupted.addAll(endings("INTERRUPTED", "interrupted=yes exit=none").get(0));
            assertEquals(interrupted, interruptedAt(reading.get(before), missing).summary());
        }
    }

    @Test
    void theErrorsOfEveryFileAreReported() throws IOException {
        Files.writeString(files.model(), "dtg {");
        Files.writeString(files.property(), "check {");
        Path broken = Files.writeString(directory.resolve("broken.ctc"), "x");
        List<String> summary = run(Budget.unlimited(), broken, c7).summary();
        assertEquals(List.of("E-CTM-SYNTAX", "E-CTP-SYNTAX", "E-CTC-SYNTAX", "inputs: not accepted", "stop: none",
                "model: none (not built)", "status: interrupted=no exit=4"), summary);
    }

    @Test
    void anArgumentThatIsTooLongIsNotRead() throws IOException {
        // Another spelling of the path of a file that is there.
        String path = c5.toString();
        String padded = "/".repeat(4096 - path.length()) + path;
        assertEquals(4096, padded.length());
        RunControl control = new RunControl(Budget.unlimited());
        assertEquals(OptionalInt.of(0), run(control, FileOps.SYSTEM, List.of(padded)).exit());
        Outcome outcome = run(new RunControl(Budget.unlimited()), FileOps.SYSTEM, List.of("/" + padded));
        assertEquals(OptionalInt.of(4), outcome.exit());
        assertTrue(outcome.report().contains("diagnostic: error E-IO-READ \"/" + padded
                + "\" \"cannot read the file: not a valid path\"\n"), outcome.report());
    }

    // ------------------------------------------------------------------ accounting and counted work

    private static List<Long> requests(MemoryFaults recording, String site) {
        return recording.requests().stream().filter(request -> request.site().equals(site))
                .map(MemoryFaults.Request::bytes).toList();
    }

    @Test
    void theListsOfTheChoiceAreAccounted() throws IOException {
        Files.writeString(files.property(), ReplayFiles.PROPERTY + "check other { sd(a, b, 0, 9); }\n");
        c5 = files.tooLate("c5.ctc", "within5", "5");
        c7 = files.tooLate("c7.ctc", "within7", "7");
        Path other = files.tooLate("other.ctc", "other", "9");
        Path again = files.tooLate("again.ctc", "other", "10");
        MemoryFaults recording = MemoryFaults.recording();
        List<String> certificates = strings(c5, other, c7, again);
        ReportPipeline.run(spec(new RunControl(recording.budget()), FileOps.SYSTEM, output,
                OutputStream.nullOutputStream(), System.err, certificates),
                body(certificates, List.of("other", "within7")));
        assertEquals(List.of("other.ctc CONFIRMED", "c7.ctc CONFIRMED", "again.ctc CONFIRMED"),
                ReplayFiles.summary(Files.readString(output)).subList(3, 6));
        // One digest of 8 bytes per model file, one number of 4 per certificate; two bytes per check;
        // a slot of 8 and an object of 64 per certificate that is replayed.
        assertEquals(List.of(16L + 8, 16L + 4 * 4), requests(recording, "ReplayBody.compare"));
        assertEquals(List.of(16L + 3, 16L + 3), requests(recording, "ReplayBody.choose"));
        assertEquals(List.of(16L + (8 + 64) * 3), requests(recording, "ReplayBody.replay"));
    }

    @Test
    void theWorkOnChecksAndCertificatesIsCounted() throws IOException {
        // With the one model file exactly three times the units between two polls, so that each unit matters.
        int count = 3 * 1024 - 1;
        StringBuilder property = new StringBuilder();
        for (int i = 0; i < count; i++) {
            property.append("check c").append(i).append(" { sd(a, b, 0, 5); }\n");
        }
        Files.writeString(files.property(), property);
        Path[] certificates = new Path[count];
        for (int i = 0; i < count; i++) {
            certificates[i] = files.tooLate("n" + i + ".ctc", "c" + i, "5");
        }
        Map<String, Integer> polls = new TreeMap<>();
        run(polled(Budget.NO_LIMIT - 1, poll -> {
            StackWalker.StackFrame caller = StackWalker.getInstance().walk(frames -> frames
                    .filter(frame -> !frame.getClassName().startsWith(Budget.class.getName())
                            && !frame.getClassName().startsWith(ReplayBodyTest.class.getName()))
                    .findFirst().orElseThrow());
            if (caller.getClassName().equals(ReplayBody.class.getName())
                    || caller.getMethodName().equals("availability")) {
                polls.merge(caller.getMethodName(), 1, Integer::sum);
            }
        }), certificates);
        // One poll before each certificate is read. Then one for each meter made and one for each 1024
        // units: a pass over the certificates and the one model; over checks and certificates; over the
        // checks that may be judged; over certificates; and twice over certificates.
        assertEquals(Map.of("run", 1, "read", count, "compare", 1 + (count + 1) / 1024, "choose", 1 + 2 * count / 1024,
                "availability", 1 + count / 1024, "requireOneModel", 1 + count / 1024,
                "replay", 1 + 2 * count / 1024), polls);
    }

    // ------------------------------------------------------------------ the arguments

    @Test
    void nullArgumentsAreRefused() {
        List<String> none = List.of();
        assertEquals("modelPaths", assertThrows(NullPointerException.class,
                () -> new ReplayBody(null, "p", none, "n", none, false)).getMessage());
        assertEquals("propertyPath", assertThrows(NullPointerException.class,
                () -> new ReplayBody(none, null, none, "n", none, false)).getMessage());
        assertEquals("certificatePaths", assertThrows(NullPointerException.class,
                () -> new ReplayBody(none, "p", null, "n", none, false)).getMessage());
    }
}
