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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.output.FaultyFiles.Fault;
import io.github.joulook.ctphi.cli.internal.output.SyntheticRuns.Outcome;
import io.github.joulook.ctphi.cli.internal.output.SyntheticRuns.Scenario;
import io.github.joulook.ctphi.cli.internal.report.Caveat;
import io.github.joulook.ctphi.cli.internal.report.ClauseResult;
import io.github.joulook.ctphi.cli.internal.report.Compiled;
import io.github.joulook.ctphi.cli.internal.report.CompletedCheck;
import io.github.joulook.ctphi.cli.internal.report.DenseResult;
import io.github.joulook.ctphi.cli.internal.report.DiagnosticCodes;
import io.github.joulook.ctphi.cli.internal.report.Guarantee;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import io.github.joulook.ctphi.cli.internal.report.Semantics;
import io.github.joulook.ctphi.cli.internal.report.Stats;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interrupted;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Component tests of the report pipeline, run through {@link ReportPipeline#run} with synthetic
 * running phases: the exit code and the status fields of every scenario, publication to a file,
 * and every failure path of publication and delivery.
 */
class ReportPipelineTest {

    private static final OptionalInt NONE = OptionalInt.empty();

    /** The exit code of every scenario; empty for a report that says the run was interrupted. */
    private static final Map<String, OptionalInt> EXITS = Map.ofEntries(
            Map.entry("check-interrupted-at-entry", NONE),
            Map.entry("check-unreadable-model", OptionalInt.of(4)),
            Map.entry("check-feature-refused", OptionalInt.of(6)),
            Map.entry("check-limit-time-in-model", OptionalInt.of(3)),
            Map.entry("check-limit-states-in-model", OptionalInt.of(3)),
            Map.entry("check-limit-memory-in-model", OptionalInt.of(3)),
            Map.entry("check-interrupted-while-reading", NONE),
            Map.entry("check-time-limit-while-reading", OptionalInt.of(3)),
            Map.entry("check-time-limit-in-second-check", OptionalInt.of(3)),
            Map.entry("check-interrupted-in-second-check", NONE),
            Map.entry("check-unknown-check-id", OptionalInt.of(4)),
            Map.entry("check-record-variants", OptionalInt.of(3)),
            Map.entry("check-holds-only", OptionalInt.of(0)),
            Map.entry("check-fails-and-unknown", OptionalInt.of(2)),
            Map.entry("check-fails-only", OptionalInt.of(1)),
            Map.entry("check-network-invalid-init", OptionalInt.of(0)),
            Map.entry("check-pattern-caveat", OptionalInt.of(0)),
            Map.entry("check-distinct-timestamps-unknown", OptionalInt.of(2)),
            Map.entry("check-failed-precheck-decided", OptionalInt.of(0)),
            Map.entry("check-decided-with-no-obtained-value", OptionalInt.of(0)),
            Map.entry("check-unknown-for-two-reasons", OptionalInt.of(2)),
            Map.entry("check-states-limit-between-checks", OptionalInt.of(3)),
            Map.entry("check-time-limit-between-checks", OptionalInt.of(3)),
            Map.entry("check-time-limit-after-last-check", OptionalInt.of(3)),
            Map.entry("check-interrupted-after-last-check", NONE),
            Map.entry("check-no-checks-selected", OptionalInt.of(0)),
            Map.entry("check-escaped-text", OptionalInt.of(4)),
            Map.entry("replay-all-confirmed", OptionalInt.of(0)),
            Map.entry("replay-one-rejected", OptionalInt.of(1)),
            Map.entry("replay-unselected-check-not-mentioned", OptionalInt.of(0)),
            Map.entry("replay-interrupted-before-acceptance", NONE),
            Map.entry("replay-states-limit-between-replays", OptionalInt.of(3)),
            Map.entry("replay-limit-in-model", OptionalInt.of(3)));

    static Stream<Arguments> scenariosInBothFormats() {
        return SyntheticRuns.all().stream().flatMap(scenario -> Stream.of(ReportFormat.values())
                .map(format -> Arguments.of(scenario.name(), scenario, format)));
    }

    @Test
    void everyScenarioHasAnExpectedExitCode() {
        assertEquals(EXITS.keySet(), SyntheticRuns.all().stream().map(Scenario::name)
                .collect(java.util.stream.Collectors.toSet()));
    }

    @ParameterizedTest(name = "{0} {2}")
    @MethodSource("scenariosInBothFormats")
    void exitCodeAndStatusFieldsAgree(String name, Scenario scenario, ReportFormat format) {
        Outcome outcome = SyntheticRuns.toStandardOutput(scenario, format);
        OptionalInt expected = EXITS.get(name);
        assertEquals(expected, outcome.exit(), outcome.stderr());
        assertEquals("", outcome.stderr());
        String report = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        boolean interrupted = expected.isEmpty();
        if (format == ReportFormat.TEXT) {
            assertTrue(report.startsWith("CTPHI-REPORT ctphi-report-1 " + scenario.kind().id() + "\n"), report);
            assertTrue(report.endsWith("status: interrupted=" + (interrupted ? "yes" : "no") + " exit="
                    + (interrupted ? "none" : String.valueOf(expected.getAsInt())) + "\nEND ctphi-report-1\n"),
                    report);
        } else {
            assertTrue(report.startsWith("{\n  \"schema\": \"ctphi-report-1\",\n"), report);
            assertTrue(report.endsWith("  \"interrupted\": " + interrupted + ",\n  \"exit\": "
                    + (interrupted ? "null" : String.valueOf(expected.getAsInt()))
                    + ",\n  \"end\": \"ctphi-report-1\"\n}\n"), report);
        }
        for (int i = 0; i < outcome.stdout().length; i++) {
            assertTrue(outcome.stdout()[i] >= 0, "every byte is ASCII");
        }
    }

    /** A published file holds exactly the bytes that standard output receives for the same run. */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void publishedFileReplacesTheExistingDestination(ReportFormat format, @TempDir Path dir) throws IOException {
        Scenario scenario = scenario("check-unknown-check-id");
        Path output = dir.resolve("report.out");
        Files.writeString(output, "an old report");
        Outcome published = SyntheticRuns.run(scenario, format, output, new ByteArrayOutputStream(),
                FileOps.SYSTEM);
        assertEquals(OptionalInt.of(4), published.exit());
        assertEquals(0, published.stdout().length);
        assertArrayEquals(SyntheticRuns.toStandardOutput(scenario, format).stdout(), Files.readAllBytes(output));
        assertEquals(List.of(output), list(dir));
    }

    /** A file left by an earlier run, under any earlier name, does not block publication. */
    @Test
    void leftoverTemporaryFileDoesNotBlockPublication(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        String prefix = ".r.json.ctphi-" + ProcessHandle.current().pid();
        Path oldName = Files.writeString(dir.resolve(prefix + ".tmp"), "not ours");
        Path sameProcess = Files.writeString(dir.resolve(prefix + "-0000000000000000.tmp"), "not ours");
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(0), outcome.exit(), outcome.stderr());
        assertEquals("not ours", Files.readString(oldName));
        assertEquals("not ours", Files.readString(sameProcess));
        assertEquals(List.of(sameProcess, oldName, output), list(dir));
    }

    /**
     * A taken temporary name is replaced by a new random one, for 8 names in all, as the schema
     * document states: with the first 7 taken, the eighth is used. The name keeps its fixed parts.
     */
    @Test
    void takenTemporaryNameIsRetriedWithANewName(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        FaultyFiles files = new FaultyFiles(0).collide(7);
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        assertEquals(OptionalInt.of(0), outcome.exit(), outcome.stderr());
        assertEquals(8, files.creations().size());
        assertEquals(8, new java.util.HashSet<>(files.creations()).size());
        String name = "\\.r\\.json\\.ctphi-" + ProcessHandle.current().pid() + "-[0-9a-f]{16}\\.tmp";
        for (Path temporary : files.creations()) {
            assertEquals(dir, temporary.getParent());
            assertTrue(temporary.getFileName().toString().matches(name), temporary.toString());
        }
        assertEquals(List.of(output), list(dir));
    }

    /** When every name tried is taken, nothing is created and the old report stays unchanged. */
    @Test
    void everyTemporaryNameTakenPublishesNothing(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        Files.writeString(output, "an old report");
        FaultyFiles files = new FaultyFiles(0).collide(Publisher.ATTEMPTS);
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(Publisher.ATTEMPTS, files.creations().size());
        assertTrue(outcome.stderr().contains(Publisher.ATTEMPTS + " names were taken; no report published\n"),
                outcome.stderr());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(output), list(dir));
    }

    /** A signal after entry to the commit step changes neither the report nor its publication. */
    @Test
    void lateSignalChangesNoReport(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.txt");
        RunControl[] control = new RunControl[1];
        AtomicSignal signal = new AtomicSignal();
        FaultyFiles files = new FaultyFiles(0).beforeForce(signal::fire);
        Outcome outcome = SyntheticRuns.run(scenarioWith("check-holds-only", control, signal), ReportFormat.TEXT,
                output, new ByteArrayOutputStream(), files);
        assertTrue(signal.fired);
        assertTrue(control[0].shutdownInProgress());
        assertFalse(control[0].budget().isInterrupted());
        assertEquals(OptionalInt.of(0), outcome.exit());
        assertTrue(Files.readString(output).endsWith("status: interrupted=no exit=0\nEND ctphi-report-1\n"));
    }

    /** A signal before the commit step makes the report say so, with no exit code. */
    @Test
    void signalBeforeCommitMakesTheReportInterrupted() {
        Outcome outcome = SyntheticRuns.toStandardOutput(scenario("check-interrupted-in-second-check"),
                ReportFormat.TEXT);
        String report = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        assertEquals(NONE, outcome.exit());
        assertTrue(report.contains("CTPHI-CHECK \"c3\" not evaluated\n  status:     INTERRUPTED\n"), report);
    }

    // ------------------------------------------------------------------ the running phase's own rules

    @Test
    void bodyThatEndsBeforeEveryCheckIsAnInternalError() {
        Outcome outcome = runBody((context, env) -> {
            SyntheticRuns.readAll(context, 2);
            context.acceptChecks(List.of("c1"));
            context.modelBuilt(SyntheticRuns.holdsModel());
        });
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().startsWith("ctphi: internal error: java.lang.IllegalStateException"),
                outcome.stderr());
        assertTrue(outcome.stderr().endsWith("; no complete report was delivered\n"), outcome.stderr());
        assertEquals(0, outcome.stdout().length);
    }

    @Test
    void bodyThatReturnsWithoutDecidingIsAnInternalError() {
        Outcome outcome = runBody((context, env) -> { });
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(0, outcome.stdout().length);
    }

    @Test
    void interruptRaisedWithTheFlagClearIsAnInternalError() {
        Outcome outcome = runBody((context, env) -> {
            throw new Interrupted("not from the flag");
        });
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().contains("IllegalStateException"), outcome.stderr());
    }

    @Test
    void rejectionNeedsAnErrorDiagnostic() {
        Outcome outcome = runBody((context, env) -> {
            context.diagnostic(new Diagnostic(Diagnostic.Severity.WARNING, "W-TG-COUNT", "a.tg", 1, 0, "count"));
            context.reject();
        });
        assertEquals(OptionalInt.of(6), outcome.exit());
    }

    /** Inputs with an error diagnostic are never accepted: the body is an internal error. */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void acceptanceDespiteAnErrorIsAnInternalError(ReportFormat format, @TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.out");
        Scenario scenario = new Scenario("ad-hoc", Report.Kind.CHECK, scenario("check-holds-only").inputs(),
                List.of("c1"), false, (context, env) -> {
                    SyntheticRuns.readAll(context, 2);
                    context.diagnostic(new Diagnostic(Diagnostic.Severity.ERROR, "E-CTP-SYNTAX", "props/p.ctp", 1, 1,
                            "syntax error"));
                    context.acceptChecks(List.of("c1"));
                    context.modelBuilt(SyntheticRuns.holdsModel());
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> SyntheticRuns.holds("c1"));
                });
        Outcome outcome = SyntheticRuns.run(scenario, format, output, new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().startsWith("ctphi: internal error: java.lang.IllegalStateException"),
                outcome.stderr());
        assertEquals(List.of(), list(dir));
    }

    /** Inputs are accepted only once each was read completely. */
    @Test
    void acceptanceOfAnUnreadInputIsAnInternalError() {
        Outcome outcome = runBody((context, env) -> {
            context.inputRead(0, SyntheticRuns.sha256("input 0"));
            context.acceptChecks(List.of());
            context.modelBuilt(SyntheticRuns.holdsModel());
        });
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().contains("read completely"), outcome.stderr());
        assertEquals(0, outcome.stdout().length);
    }

    @Test
    void checksAreEvaluatedInSelectionOrder() {
        Outcome outcome = runBody((context, env) -> {
            SyntheticRuns.readAll(context, 2);
            context.acceptChecks(List.of("c1", "c2"));
            context.modelBuilt(SyntheticRuns.holdsModel());
            context.runCheck("c2", io.github.joulook.ctphi.cli.internal.report.Semantics.INTEGER, List.of(),
                    m -> SyntheticRuns.holds("c2"));
        });
        assertEquals(OptionalInt.of(6), outcome.exit());
    }

    // ------------------------------------------------------------------ an internal error in the running phase

    /** An internal error with an existing destination: it was removed at start and nothing new appears. */
    @Test
    void internalErrorPublishesNothing(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        Files.writeString(output, "an old report");
        Outcome outcome = SyntheticRuns.run(SyntheticRuns.independentCheckerRejects(), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().endsWith("; no report published\n"), outcome.stderr());
        assertEquals(List.of(), list(dir));
    }

    /** The same on standard output: the bytes delivered carry no end-of-report marker. */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void internalErrorDeliversNoMarker(ReportFormat format) {
        Outcome outcome = SyntheticRuns.toStandardOutput(SyntheticRuns.independentCheckerRejects(), format);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertFalse(new String(outcome.stdout(), StandardCharsets.US_ASCII).contains("ctphi-report-1\n"));
        assertTrue(outcome.stderr().endsWith("; no complete report was delivered\n"), outcome.stderr());
    }

    // ------------------------------------------------------------------ publication failures

    static Stream<Arguments> publicationFaults() {
        return Stream.of(
                Arguments.of("refused atomic move", Fault.MOVE),
                Arguments.of("write failure in the body", Fault.WRITE),
                Arguments.of("failed force", Fault.FORCE),
                Arguments.of("failed close", Fault.CLOSE),
                Arguments.of("temporary file not created", Fault.CREATE),
                Arguments.of("destination not removable", Fault.DELETE_DESTINATION));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("publicationFaults")
    void publicationFailurePublishesNothing(String name, Fault fault, @TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.txt");
        Files.writeString(output, "an old report");
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.TEXT, output,
                new ByteArrayOutputStream(), new FaultyFiles(100, fault));
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().startsWith("ctphi: I/O error"), outcome.stderr());
        assertTrue(outcome.stderr().endsWith("; no report published\n"), outcome.stderr());
        assertEquals(1, outcome.stderr().split("\n").length, outcome.stderr());
        if (fault == Fault.DELETE_DESTINATION || fault == Fault.CREATE) {
            assertTrue(outcome.stderr().contains(fault == Fault.CREATE ? "cannot create the temporary file"
                    : "cannot remove the existing output file"), outcome.stderr());
            assertEquals("an old report", Files.readString(output));
            assertEquals(List.of(output), list(dir));
        } else {
            assertEquals(List.of(), list(dir));
        }
    }

    /** A body write fails and the temporary file cannot be deleted: exit 6 stays, the file is named. */
    @Test
    void cleanupFailureNamesTheLeftoverFile(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        FaultyFiles files = new FaultyFiles(100, Fault.WRITE, Fault.DELETE_TEMPORARY);
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        Path temporary = files.creations().get(0);
        assertEquals(OptionalInt.of(6), outcome.exit());
        String[] lines = outcome.stderr().split("\n");
        assertEquals(2, lines.length, outcome.stderr());
        assertTrue(lines[0].startsWith("ctphi: I/O error: "), lines[0]);
        assertTrue(lines[0].endsWith("; no report published"), lines[0]);
        assertEquals("ctphi: cleanup failed: left '" + temporary + "'", lines[1]);
        assertEquals(List.of(temporary), list(dir));
        assertFalse(Files.exists(output));
    }

    /**
     * A body write fails and then closing the temporary file fails too: the write failure stays the
     * primary cause with exit 6, the close failure is reported, and the deletion is still made.
     */
    @Test
    void closeFailureDuringCleanupIsReported(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        FaultyFiles files = new FaultyFiles(100, Fault.WRITE, Fault.CLOSE);
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        Path temporary = files.creations().get(0);
        assertEquals(OptionalInt.of(6), outcome.exit());
        String[] lines = outcome.stderr().split("\n");
        assertEquals(2, lines.length, outcome.stderr());
        assertTrue(lines[0].startsWith("ctphi: I/O error: 'injected: no space left on device'"), lines[0]);
        assertTrue(lines[0].endsWith("; no report published"), lines[0]);
        assertEquals("ctphi: cleanup failed: cannot close the temporary file "
                + "'" + temporary + "': 'injected: close failed'", lines[1]);
        assertEquals(List.of(), list(dir));
    }

    /** Every cleanup step fails: each is reported, in order, after the primary cause. */
    @Test
    void everyFailedCleanupStepIsReported(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        FaultyFiles files = new FaultyFiles(100, Fault.WRITE, Fault.CLOSE, Fault.DELETE_TEMPORARY);
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        Path temporary = files.creations().get(0);
        assertEquals(OptionalInt.of(6), outcome.exit());
        String[] lines = outcome.stderr().split("\n");
        assertEquals(3, lines.length, outcome.stderr());
        assertTrue(lines[0].endsWith("; no report published"), lines[0]);
        assertTrue(lines[1].startsWith("ctphi: cleanup failed: cannot close the temporary file"), lines[1]);
        assertEquals("ctphi: cleanup failed: left '" + temporary + "'", lines[2]);
        assertEquals(List.of(temporary), list(dir));
    }

    /**
     * A file left in a directory whose path is far longer than a diagnostic's usual limit is named
     * whole, so that it can be found and removed.
     */
    @Test
    void leftoverFileInADeepDirectoryIsNamedWhole(@TempDir Path dir) throws IOException {
        Path deep = Files.createDirectories(dir.resolve("n".repeat(100)).resolve("m".repeat(100)));
        FaultyFiles files = new FaultyFiles(100, Fault.WRITE, Fault.DELETE_TEMPORARY);
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON,
                deep.resolve("r.json"), new ByteArrayOutputStream(), files);
        Path temporary = files.creations().get(0);
        assertTrue(temporary.toString().length() > 200, temporary.toString());
        assertEquals(OptionalInt.of(6), outcome.exit());
        String[] lines = outcome.stderr().split("\n");
        assertEquals(2, lines.length, outcome.stderr());
        assertEquals("ctphi: cleanup failed: left '" + temporary + "'", lines[1]);
        assertEquals(List.of(temporary), list(deep));
    }

    /**
     * An existing output whose name is close to the file system's limit is replaced: the temporary
     * name keeps only the first characters of the destination's name, so it is short enough.
     */
    @Test
    void existingOutputWithALongNameIsReplaced(@TempDir Path dir) throws IOException {
        String name = "r".repeat(245) + ".json";
        Path output = Files.writeString(dir.resolve(name), "an old report");
        FaultyFiles files = new FaultyFiles(0);
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        assertEquals(OptionalInt.of(0), outcome.exit(), outcome.stderr());
        assertArrayEquals(SyntheticRuns.toStandardOutput(scenario("check-holds-only"), ReportFormat.JSON).stdout(),
                Files.readAllBytes(output));
        String temporary = files.creations().get(0).getFileName().toString();
        assertTrue(temporary.matches("\\." + "r".repeat(Publisher.NAME_CODE_POINTS) + "\\.ctphi-"
                + ProcessHandle.current().pid() + "-[0-9a-f]{16}\\.tmp"), temporary);
        assertEquals(List.of(output), list(dir));
    }

    /**
     * Errors, not only I/O exceptions, during writing and every cleanup step: the cause is named
     * first, then each failed step, and the leftover file.
     */
    @Test
    void errorsDuringWritingAndCleanupAreReported(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("r.json");
        FaultyFiles files = new FaultyFiles(100, Fault.WRITE, Fault.CLOSE, Fault.DELETE_TEMPORARY).asErrors();
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), files);
        Path temporary = files.creations().get(0);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals("ctphi: internal error: java.lang.InternalError: 'injected: no space left on device'"
                + "; no report published\n"
                + "ctphi: cleanup failed: cannot close the temporary file '" + temporary
                + "': 'injected: close failed'\n"
                + "ctphi: cleanup failed: left '" + temporary + "'\n", outcome.stderr());
        assertEquals(List.of(temporary), list(dir));
    }

    /**
     * Failures whose message cannot be read, during writing and every cleanup step: the deletion is
     * still attempted, and every message is written, with a fixed text in place of the detail.
     */
    @Test
    void failuresWithUnreadableMessagesAreReported(@TempDir Path dir) throws IOException {
        String unreadable = "'(the message could not be read)'";
        String error = FaultyFiles.UnreadableError.class.getName();
        FaultyFiles all = new FaultyFiles(100, Fault.WRITE, Fault.CLOSE, Fault.DELETE_TEMPORARY).asUnreadableErrors();
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON, dir.resolve("r.json"),
                new ByteArrayOutputStream(), all);
        Path temporary = all.creations().get(0);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals("ctphi: internal error: " + error + ": " + unreadable + "; no report published\n"
                + "ctphi: cleanup failed: cannot close the temporary file '" + temporary + "': " + unreadable + "\n"
                + "ctphi: cleanup failed: left '" + temporary + "'\n", outcome.stderr());
        assertEquals(List.of(temporary), list(dir));

        FaultyFiles closeOnly = new FaultyFiles(100, Fault.WRITE, Fault.CLOSE).asUnreadableErrors();
        outcome = SyntheticRuns.run(scenario("check-record-variants"), ReportFormat.JSON, dir.resolve("s.json"),
                new ByteArrayOutputStream(), closeOnly);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(2, outcome.stderr().split("\n").length, outcome.stderr());
        assertEquals(List.of(temporary), list(dir), "the second temporary file was deleted");
    }

    /**
     * The temporary file is created before the existing destination is removed: when the removal
     * fails, the old report stays and the temporary file is deleted, or named when that fails too.
     */
    @Test
    void failedRemovalKeepsTheOldReportAndDeletesTheTemporaryFile(@TempDir Path dir) throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        FaultyFiles removalOnly = new FaultyFiles(0, Fault.DELETE_DESTINATION);
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), removalOnly);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(1, removalOnly.creations().size(), "the temporary file was created first");
        assertTrue(outcome.stderr().startsWith("ctphi: I/O error: cannot remove the existing output file '" + output
                + "', which is not this run's: "), outcome.stderr());
        assertTrue(outcome.stderr().endsWith("; no report published\n"), outcome.stderr());
        assertEquals(List.of(output), list(dir));

        FaultyFiles both = new FaultyFiles(0, Fault.DELETE_DESTINATION, Fault.DELETE_TEMPORARY);
        outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), both);
        Path temporary = both.creations().get(0);
        String[] lines = outcome.stderr().split("\n");
        assertEquals(2, lines.length, outcome.stderr());
        assertEquals("ctphi: cleanup failed: left '" + temporary + "'", lines[1]);
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(temporary, output), list(dir));
    }

    /**
     * An error thrown after the file system created the temporary file, before the creation
     * returned: the file of the candidate name is deleted before the failure is reported, or named
     * when that fails too, and the old report stays.
     */
    @Test
    void errorAfterTheCreationDeletesOrNamesTheTemporaryFile(@TempDir Path dir) throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        FaultyFiles deleted = new FaultyFiles(0).errorAfterCreation();
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), deleted);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals(1, deleted.creations().size());
        assertEquals("ctphi: internal error: java.lang.OutOfMemoryError: 'injected: after the creation'; "
                + "no report published\n", outcome.stderr());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(output), list(dir));

        FaultyFiles left = new FaultyFiles(0, Fault.DELETE_TEMPORARY).errorAfterCreation();
        outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), left);
        Path temporary = left.creations().get(0);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals("ctphi: internal error: java.lang.OutOfMemoryError: 'injected: after the creation'; "
                + "no report published\nctphi: cleanup failed: left '" + temporary + "'\n", outcome.stderr());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(temporary, output), list(dir));
    }

    /** An error while the output is prepared is reported as such, and nothing is published. */
    @ParameterizedTest
    @EnumSource(value = Fault.class, names = {"DELETE_DESTINATION", "CREATE"})
    void errorWhilePreparingIsReported(Fault fault, @TempDir Path dir) throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), new FaultyFiles(0, fault).asErrors());
        assertEquals(OptionalInt.of(6), outcome.exit());
        String reason = fault == Fault.CREATE ? "read-only directory" : "deletion refused";
        assertEquals("ctphi: internal error: java.lang.InternalError: 'injected: " + reason
                + "'; no report published\n", outcome.stderr());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(output), list(dir));
    }

    // ------------------------------------------------------------------ memory accounting

    /**
     * The selection's records are counted against the memory limit when the inputs are accepted:
     * a selection that does not fit stops the run there, before any check, and the report says so.
     */
    @Test
    void selectionBeyondTheMemoryLimitStopsTheRunAtAcceptance() {
        List<String> ids = java.util.stream.IntStream.range(0, 4000).mapToObj(i -> "check" + i).toList();
        Budget[] budget = new Budget[1];
        Outcome outcome = runBody((context, env) -> {
            budget[0] = env.control().budget();
            SyntheticRuns.readAll(context, 2);
            context.acceptChecks(ids);
            throw new AssertionError("the selection fits");
        });
        assertEquals(OptionalInt.of(3), outcome.exit(), outcome.stderr());
        String text = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        assertTrue(text.contains("inputs:     not accepted\n"), text);
        assertTrue(text.contains("stop:       LIMIT (memory)\n"), text);
        assertFalse(text.contains("CTPHI-CHECK"), text);
        assertEquals(0, budget[0].accountedMemory());
    }

    /**
     * A states limit after the model was built and before the first check is the run's stop: every
     * check is not evaluated, with that limit, and the exit code is 3.
     */
    @Test
    void statesLimitBeforeTheFirstCheckIsTheRunsStop() {
        Outcome outcome = runBody((context, env) -> {
            SyntheticRuns.readAll(context, 2);
            context.acceptChecks(List.of("c1"));
            context.modelBuilt(SyntheticRuns.holdsModel());
            context.budget().claimStates(SyntheticRuns.STATE_LIMIT + 1);
            throw new AssertionError("the states limit is reached first");
        });
        assertEquals(OptionalInt.of(3), outcome.exit(), outcome.stderr());
        String text = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        assertTrue(text.contains("inputs:     accepted\nstop:       LIMIT (states)\nmodel:      "), text);
        assertTrue(text.contains("CTPHI-CHECK \"c1\" not evaluated\n  status:     LIMIT (states)\n"), text);
    }

    /**
     * A returned record is counted with the measurement names and the numbers it holds, also when
     * it did not record them through its measurements: a record whose measurement name, lag bound
     * or budget does not fit in the memory limit of 1 MiB ends its check with a memory limit, the
     * next check still runs, and everything is given back when the run ends.
     */
    @Test
    void recordsAreCountedWithTheirMeasurementNamesAndNumbers() {
        BigInteger huge = BigInteger.ONE.shiftLeft(8 * (int) SyntheticRuns.MEMORY_LIMIT);
        List<CompletedCheck> records = List.of(
                record("c1", new Stats(Map.of("a".repeat((int) SyntheticRuns.MEMORY_LIMIT), 1L)), Ext.of(7), null),
                record("c2", Stats.NONE, Ext.of(huge), null),
                record("c3", Stats.NONE, Ext.of(7), huge));
        Budget[] budget = new Budget[1];
        Outcome outcome = runBody((context, env) -> {
            budget[0] = env.control().budget();
            SyntheticRuns.readAll(context, 2);
            context.acceptChecks(List.of("c1", "c2", "c3", "c4"));
            context.modelBuilt(SyntheticRuns.holdsModel());
            for (CompletedCheck record : records) {
                context.runCheck(record.id(), Semantics.INTEGER, List.of(), m -> record);
            }
            context.runCheck("c4", Semantics.INTEGER, List.of(), m -> SyntheticRuns.holds("c4"));
        });
        assertEquals(OptionalInt.of(3), outcome.exit(), outcome.stderr());
        String text = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        for (String id : List.of("c1", "c2", "c3")) {
            assertTrue(text.contains("CTPHI-CHECK \"" + id + "\" on \"D_ex\"\n  semantics:  integer\n"
                    + "  status:     LIMIT (memory), started, no verdict\n"), text);
        }
        assertTrue(text.substring(text.indexOf("CTPHI-CHECK \"c4\"")).contains("  verdict:    HOLDS\n"), text);
        assertEquals(0, budget[0].accountedMemory());
    }

    /**
     * The amounts reserved follow the documented estimate of 64 bytes per object and 2 bytes per
     * character: an input digest is an object and a text of 64 characters; the caveats of a check
     * are a list with an object per caveat and a text per event; a completed record counts an
     * object, the property, each job with its two texts, each pair with its two events, each
     * clause, and each basis identifier.
     */
    @Test
    void reservationsFollowTheDocumentedEstimate() {
        long[] reserved = new long[4];
        CompletedCheck plain = record("c", Stats.NONE, Ext.of(7), null);
        Caveat tg = new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of());
        CompletedCheck withCaveat = new CompletedCheck("c", plain.verdict(), plain.semantics(), plain.property(),
                plain.compiled(), plain.dense(), plain.unknownReasons(), plain.basis(), List.of(tg),
                plain.prechecks(), plain.clauses(), plain.stats());
        runBody((context, env) -> {
            Budget budget = env.control().budget();
            long before = budget.accountedMemory();
            context.inputRead(0, SyntheticRuns.sha256("input 0"));
            reserved[0] = budget.accountedMemory() - before;
            context.inputRead(1, SyntheticRuns.sha256("input 1"));
            context.acceptChecks(List.of("c"));
            context.modelBuilt(SyntheticRuns.holdsModel());
            long beforeCheck = budget.accountedMemory();
            context.runCheck("c", Semantics.INTEGER, List.of(tg), m -> {
                reserved[1] = budget.accountedMemory() - beforeCheck;
                reserved[2] = budget.accountedMemory();
                return withCaveat;
            });
            reserved[3] = budget.accountedMemory() - reserved[2];
        });
        assertEquals(64 + 64 + 2 * 64, reserved[0], "an input digest");
        assertEquals(64 + 64, reserved[1], "a list of one caveat without events");
        long property = 64 + 2 * "sd(a,b,4,8)".length();
        long job = 64 + (64 + 2 * "c.1".length()) + (64 + 2 * "clauseR on the observer".length());
        long pair = 64 + (64 + 2) + (64 + 2);
        assertEquals(64 + property + job + pair + 64 + 64, reserved[3], "a completed record");
    }

    /**
     * The context refuses three misuses itself, before any report is made: accepting the inputs
     * before each was read, rejecting them without an error diagnostic, and selecting a check twice.
     */
    @Test
    void theContextRefusesMisuseItself() {
        List<String> refusals = new ArrayList<>();
        runBody((context, env) -> {
            context.inputRead(0, SyntheticRuns.sha256("input 0"));
            refusals.add(refusal(() -> context.acceptChecks(List.of("c"))));
            refusals.add(refusal(context::reject));
            context.inputRead(1, SyntheticRuns.sha256("input 1"));
            refusals.add(refusal(() -> context.acceptChecks(List.of("c", "c"))));
            context.acceptChecks(List.of());
        });
        assertEquals(List.of("IllegalStateException: inputs are accepted only once each was read completely",
                "IllegalStateException: a rejection states its error",
                "IllegalArgumentException: a check is selected once"), refusals);
    }

    /** The inputs of a replay are not accepted without a certificate to replay. */
    @Test
    void aReplayNeedsACertificate() {
        List<InputFile> inputs = SyntheticRuns.inputs("m.ctm", "p.ctp", "c.ctc");
        Outcome outcome = SyntheticRuns.run(new Scenario("none", Report.Kind.REPLAY, inputs, List.of(), false,
                (context, env) -> {
                    SyntheticRuns.readAll(context, 3);
                    context.acceptCertificates(List.of());
                }), ReportFormat.TEXT, null, new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertEquals("ctphi: internal error: java.lang.IllegalStateException: 'a replay run has at least one"
                + " certificate to replay'; no complete report was delivered\n", outcome.stderr());
    }

    /** Runs {@code misuse} and names the exception it throws, or says that it threw none. */
    private static String refusal(Runnable misuse) {
        try {
            misuse.run();
            return "no exception";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    /** The pipeline refuses one certificate given twice at its start, before anything is created. */
    @Test
    void certificateGivenTwiceIsRefusedAtTheStart(@TempDir Path dir) throws IOException {
        List<InputFile> inputs = SyntheticRuns.inputs("models/d.ctm", "props/p.ctp", "certs/a.ctc", "certs/b.ctc",
                "certs/../certs/a.ctc");
        Scenario twice = new Scenario("twice", Report.Kind.REPLAY, inputs, List.of(), false, (context, env) -> {
            throw new AssertionError("the run does not start");
        });
        Outcome outcome = SyntheticRuns.run(twice, ReportFormat.JSON, dir.resolve("r.json"),
                new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(5), outcome.exit());
        assertEquals("ctphi: the input 'certs/../certs/a.ctc' is the input 'certs/a.ctc', given before\n",
                outcome.stderr());
        assertEquals(List.of(), list(dir));
    }

    /** The pipeline refuses one model file given twice at its start, before anything is created. */
    @Test
    void modelFileGivenTwiceIsRefusedAtTheStart(@TempDir Path dir) throws IOException {
        List<InputFile> inputs = SyntheticRuns.inputs("models/a.tg", "models/b.tg", "models/./a.tg", "props/p.ctp");
        Scenario twice = new Scenario("twice", Report.Kind.CHECK, inputs, List.of(), false, (context, env) -> {
            throw new AssertionError("the run does not start");
        });
        Outcome outcome = SyntheticRuns.run(twice, ReportFormat.TEXT, dir.resolve("r.txt"),
                new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(5), outcome.exit());
        assertEquals("ctphi: the input 'models/./a.tg' is the input 'models/a.tg', given before\n",
                outcome.stderr());
        assertEquals(List.of(), list(dir));
    }

    /** A record that holds, with the given measurements, lag bound and budget of its one pair. */
    private static CompletedCheck record(String id, Stats stats, Ext lagBound, BigInteger budget) {
        return new CompletedCheck(id, CompletedCheck.Verdict.HOLDS, Semantics.INTEGER, "sd(a,b,4,8)",
                new Compiled(List.of(new Compiled.Job(id + ".1", "clauseR on the observer")),
                        List.of(new Compiled.Pair("a", "b", lagBound, budget, budget == null ? null : true))),
                DenseResult.NOT_REQUESTED, List.of(), List.of(Guarantee.SD_OBSERVER_EXACT), List.of(), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.TRUE, true, null, List.of())), stats);
    }

    /** Everything the context reserved during a run is given back when the run ends. */
    @Test
    void reservedMemoryIsGivenBackWhenTheRunEnds() {
        Budget[] budget = new Budget[1];
        long[] during = new long[1];
        Scenario base = scenario("check-record-variants");
        Scenario scenario = new Scenario(base.name(), base.kind(), base.inputs(), base.selection(), false,
                (context, env) -> {
                    budget[0] = env.control().budget();
                    base.body().run(context, env);
                    during[0] = budget[0].accountedMemory();
                });
        Outcome outcome = SyntheticRuns.toStandardOutput(scenario, ReportFormat.JSON);
        assertEquals(OptionalInt.of(3), outcome.exit(), outcome.stderr());
        assertTrue(during[0] > 0, "the records are counted while the run goes on");
        assertEquals(0, budget[0].accountedMemory());
    }

    /**
     * Measurements are counted against the memory limit: an evaluation whose measurements do not
     * fit ends with a record of its own memory limit, and the next check still runs. Each name here
     * is counted at about 400 KB, so the third does not fit in the limit of 1 MiB and leaves room
     * for the next check.
     */
    @Test
    void measurementsBeyondTheMemoryLimitEndOnlyTheirCheck() {
        Outcome outcome = runBody((context, env) -> {
            SyntheticRuns.readAll(context, 2);
            context.acceptChecks(List.of("c1", "c2"));
            context.modelBuilt(SyntheticRuns.holdsModel());
            context.runCheck("c1", Semantics.INTEGER, List.of(), measurements -> {
                for (int i = 0; ; i++) {
                    measurements.put("m" + i + "x".repeat(100_000), i);
                }
            });
            context.runCheck("c2", Semantics.INTEGER, List.of(), m -> SyntheticRuns.holds("c2"));
        });
        assertEquals(OptionalInt.of(3), outcome.exit(), outcome.stderr());
        String text = new String(outcome.stdout(), StandardCharsets.US_ASCII);
        assertTrue(text.contains("CTPHI-CHECK \"c1\" on \"D_ex\"\n  semantics:  integer\n"
                + "  status:     LIMIT (memory), started, no verdict\n"), text);
        assertTrue(text.substring(text.indexOf("CTPHI-CHECK \"c2\"")).contains("  verdict:    HOLDS\n"), text);
        assertTrue(text.contains("stop:       none\n"), text);
    }

    // ------------------------------------------------------------------ real directories

    /** The output's directory does not exist: nothing is created, exit 6. */
    @Test
    void missingOutputDirectoryPublishesNothing(@TempDir Path dir) throws IOException {
        Path output = dir.resolve("missing").resolve("r.json");
        Outcome outcome = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, output,
                new ByteArrayOutputStream(), FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().contains("cannot create the temporary file"), outcome.stderr());
        assertTrue(outcome.stderr().endsWith("; no report published\n"), outcome.stderr());
        assertEquals(List.of(), list(dir));
    }

    /**
     * The output's directory may not be written: the temporary file cannot be created, so an
     * existing report there stays unchanged, and nothing is created. Either way exit 6.
     */
    @Test
    void readOnlyOutputDirectoryPublishesNothing(@TempDir Path dir) throws IOException {
        Path readOnly = Files.createDirectory(dir.resolve("read-only"));
        Path existing = Files.writeString(readOnly.resolve("old.json"), "an old report");
        Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            Assumptions.assumeFalse(Files.isWritable(readOnly), "the file system lets this user write anyway");
            Outcome replacing = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON, existing,
                    new ByteArrayOutputStream(), FileOps.SYSTEM);
            assertEquals(OptionalInt.of(6), replacing.exit());
            assertTrue(replacing.stderr().contains("cannot create the temporary file"), replacing.stderr());
            Outcome creating = SyntheticRuns.run(scenario("check-holds-only"), ReportFormat.JSON,
                    readOnly.resolve("new.json"), new ByteArrayOutputStream(), FileOps.SYSTEM);
            assertEquals(OptionalInt.of(6), creating.exit());
            assertTrue(creating.stderr().contains("cannot create the temporary file"), creating.stderr());
            for (String stderr : List.of(replacing.stderr(), creating.stderr())) {
                assertTrue(stderr.endsWith("': 'permission denied'; no report published\n"), stderr);
                assertEquals(2, stderr.split(Pattern.quote(readOnly.toString()), -1).length, stderr);
            }
            assertEquals(List.of(existing), list(readOnly));
            assertEquals("an old report", Files.readString(existing));
        } finally {
            Files.setPosixFilePermissions(readOnly, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    /**
     * An input under a directory that may not be searched cannot be inspected at the start; it is
     * compared by its path only, the run goes on, and reading it fails later: the report says so,
     * with exit 4, and is published.
     */
    @Test
    void uninspectableInputIsRejectedInTheReport(@TempDir Path dir) throws IOException {
        Path locked = Files.createDirectory(dir.resolve("locked"));
        Path model = Files.writeString(locked.resolve("m.ctm"), "dtg D { }\n");
        Path output = dir.resolve("r.txt");
        List<InputFile> inputs = List.of(new InputFile(model.toString(), InputKind.CTM, null),
                new InputFile(dir.resolve("p.ctp").toString(), InputKind.CTP, null));
        Scenario scenario = new Scenario("ad-hoc", Report.Kind.CHECK, inputs, List.of(), false, (context, env) -> {
            context.diagnostic(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.IO_READ, model.toString(),
                    0, 0, "cannot read the file: permission denied"));
            context.reject();
        });
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try {
            Assumptions.assumeFalse(Files.isReadable(model), "the file system lets this user search anyway");
            Outcome outcome = SyntheticRuns.run(scenario, ReportFormat.TEXT, output, new ByteArrayOutputStream(),
                    FileOps.SYSTEM);
            assertEquals(OptionalInt.of(4), outcome.exit(), outcome.stderr());
            assertEquals("", outcome.stderr());
            assertTrue(Files.readString(output).contains("diagnostic: error E-IO-READ"));
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    // ------------------------------------------------------------------ a signal while the report is written

    /**
     * A signal from another thread while the body of a long report is being written, before the
     * commit step: the report states the interrupt and has no exit code.
     */
    @Test
    void signalWhileTheBodyIsWrittenInterruptsTheReport() {
        RunControl[] control = new RunControl[1];
        SignallingSink sink = new SignallingSink(control, false);
        Scenario base = manyChecks();
        Scenario scenario = new Scenario(base.name(), base.kind(), base.inputs(), base.selection(), false,
                (context, env) -> {
                    control[0] = env.control();
                    base.body().run(context, env);
                });
        Outcome outcome = SyntheticRuns.run(scenario, ReportFormat.TEXT, null, sink, FileOps.SYSTEM);
        assertTrue(sink.signalled);
        assertEquals(NONE, outcome.exit(), outcome.stderr());
        assertTrue(sink.delivered.toString(StandardCharsets.US_ASCII).endsWith(
                "status: interrupted=yes exit=none\nEND ctphi-report-1\n"));
    }

    /**
     * A signal from another thread while the write that carries the report's last bytes is in
     * progress: the commit step was entered, so the report is unchanged and complete, the flag stays
     * clear, and the process is only told that a shutdown is in progress.
     */
    @Test
    void signalWhileTheFinalBytesAreWrittenChangesNothing() {
        RunControl[] control = new RunControl[1];
        SignallingSink sink = new SignallingSink(control, true);
        Scenario base = scenario("check-holds-only");
        Scenario scenario = new Scenario(base.name(), base.kind(), base.inputs(), base.selection(), false,
                (context, env) -> {
                    control[0] = env.control();
                    base.body().run(context, env);
                });
        Outcome outcome = SyntheticRuns.run(scenario, ReportFormat.TEXT, null, sink, FileOps.SYSTEM);
        assertTrue(sink.signalled);
        assertEquals(OptionalInt.of(0), outcome.exit(), outcome.stderr());
        assertTrue(control[0].shutdownInProgress());
        assertFalse(control[0].budget().isInterrupted());
        assertArrayEquals(SyntheticRuns.toStandardOutput(base, ReportFormat.TEXT).stdout(),
                sink.delivered.toByteArray());
    }

    // ------------------------------------------------------------------ standard-output failures

    /**
     * The consumer closes the pipe before the body ends, so a write before the report's last bytes
     * fails: the bytes it read lack the marker, and standard error says no complete report was
     * delivered.
     */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void brokenPipeInTheBodyDeliversNoReport(ReportFormat format) {
        Sink sink = new Sink(200, false, false);
        Outcome outcome = SyntheticRuns.run(manyChecks(), format, null, sink, FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().startsWith("ctphi: I/O error on standard output: "), outcome.stderr());
        assertTrue(outcome.stderr().endsWith("; no complete report was delivered\n"), outcome.stderr());
        assertEquals(1, outcome.stderr().split("\n").length, outcome.stderr());
        assertEquals(0, sink.delivered.size());
    }

    /**
     * The pipe breaks during the write of the report's last bytes, after a prefix was read: the
     * bytes lack the marker, and since that write may have delivered them, standard error says
     * delivery could not be confirmed.
     */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void brokenPipeInTheFinalWriteDeliversAPrefix(ReportFormat format) {
        Sink sink = new Sink(200, true, false);
        Outcome outcome = SyntheticRuns.run(scenario("check-record-variants"), format, null, sink, FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().endsWith("; delivery of the report could not be confirmed\n"),
                outcome.stderr());
        assertEquals(200, sink.delivered.size());
        assertFalse(sink.delivered.toString(StandardCharsets.US_ASCII).contains("END ctphi-report-1"));
        assertFalse(sink.delivered.toString(StandardCharsets.US_ASCII).contains("\"end\""));
    }

    /** The final write delivers every byte and then throws: the document is complete. */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void finalWriteThatThrowsAfterDeliveryLeavesACompleteDocument(ReportFormat format) {
        Sink sink = new Sink(Long.MAX_VALUE, false, true);
        Scenario scenario = scenario("check-record-variants");
        Outcome outcome = SyntheticRuns.run(scenario, format, null, sink, FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().endsWith("; delivery of the report could not be confirmed\n"),
                outcome.stderr());
        assertArrayEquals(SyntheticRuns.toStandardOutput(scenario, format).stdout(), sink.delivered.toByteArray());
    }

    /** The final flush fails after every byte was delivered: the document is complete. */
    @ParameterizedTest
    @EnumSource(ReportFormat.class)
    void failedFinalFlushLeavesACompleteDocument(ReportFormat format) {
        Sink sink = new Sink(Long.MAX_VALUE, false, false);
        sink.failFlush = true;
        Scenario scenario = scenario("check-record-variants");
        Outcome outcome = SyntheticRuns.run(scenario, format, null, sink, FileOps.SYSTEM);
        assertEquals(OptionalInt.of(6), outcome.exit());
        assertTrue(outcome.stderr().endsWith("; delivery of the report could not be confirmed\n"),
                outcome.stderr());
        assertTrue(sink.flushFailed);
        byte[] complete = SyntheticRuns.toStandardOutput(scenario, format).stdout();
        assertArrayEquals(complete, sink.delivered.toByteArray());
    }

    // ------------------------------------------------------------------ helpers

    private static Scenario scenario(String name) {
        return SyntheticRuns.all().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    /** A run whose report is larger than the writer's buffer. */
    private static Scenario manyChecks() {
        List<String> ids = java.util.stream.IntStream.range(0, 200).mapToObj(i -> "c" + i).toList();
        return new Scenario("many-checks", Report.Kind.CHECK, scenario("check-holds-only").inputs(), ids, false,
                (context, env) -> {
                    SyntheticRuns.readAll(context, 2);
                    context.acceptChecks(ids);
                    context.modelBuilt(SyntheticRuns.holdsModel());
                    for (String id : ids) {
                        context.runCheck(id, io.github.joulook.ctphi.cli.internal.report.Semantics.INTEGER,
                                List.of(), m -> SyntheticRuns.holds(id));
                    }
                });
    }

    private static Outcome runBody(SyntheticRuns.Body body) {
        Scenario scenario = new Scenario("ad-hoc", Report.Kind.CHECK, scenario("check-holds-only").inputs(),
                List.of(), false, body);
        return SyntheticRuns.toStandardOutput(scenario, ReportFormat.TEXT);
    }

    /** Wraps a scenario so that the test sees its run control and can signal it later. */
    private static Scenario scenarioWith(String name, RunControl[] control, AtomicSignal signal) {
        Scenario base = scenario(name);
        return new Scenario(name, base.kind(), base.inputs(), base.selection(), false, (context, env) -> {
            control[0] = env.control();
            signal.control = env.control();
            base.body().run(context, env);
        });
    }

    private static List<Path> list(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.sorted().toList();
        }
    }

    /** Signals the run once, from inside the commit step. */
    private static final class AtomicSignal {
        private RunControl control;
        private boolean fired;

        void fire() {
            fired = true;
            control.signal();
        }
    }

    /**
     * Standard output that, in its first write or in the write that carries the end-of-report
     * marker, has another thread signal the run and waits until that signal has returned.
     */
    private static final class SignallingSink extends OutputStream {
        private final RunControl[] control;
        private final boolean atTheEnd;
        private final ByteArrayOutputStream delivered = new ByteArrayOutputStream();
        private boolean signalled;

        SignallingSink(RunControl[] control, boolean atTheEnd) {
            this.control = control;
            this.atTheEnd = atTheEnd;
        }

        @Override
        public void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            boolean last = new String(bytes, offset, length, StandardCharsets.US_ASCII).contains("END ctphi-report-1");
            if (!signalled && (atTheEnd ? last : !last)) {
                Thread signaller = new Thread(control[0]::signal);
                signaller.start();
                try {
                    signaller.join(60_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                assertFalse(signaller.isAlive(), "the signal returns while the write is in progress");
                signalled = true;
            }
            delivered.write(bytes, offset, length);
        }
    }

    /**
     * Standard output whose consumer stops reading after {@code capacity} bytes, or whose write
     * fails after delivering its bytes, or whose flush fails.
     */
    private static final class Sink extends OutputStream {
        private final long capacity;
        private final boolean deliverPrefix;
        private final boolean throwAfterDelivery;
        private final ByteArrayOutputStream delivered = new ByteArrayOutputStream();
        private boolean failFlush;
        private boolean flushFailed;

        /**
         * Creates the sink.
         *
         * @param capacity the bytes the consumer reads before it closes the pipe
         * @param deliverPrefix whether the write that crosses the capacity delivers the bytes up to
         *     it before it fails; otherwise it delivers none
         * @param throwAfterDelivery whether every write fails after delivering all its bytes
         */
        Sink(long capacity, boolean deliverPrefix, boolean throwAfterDelivery) {
            this.capacity = capacity;
            this.deliverPrefix = deliverPrefix;
            this.throwAfterDelivery = throwAfterDelivery;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (delivered.size() + (long) length > capacity) {
                if (deliverPrefix) {
                    delivered.write(bytes, offset, (int) (capacity - delivered.size()));
                }
                throw new IOException("Broken pipe");
            }
            delivered.write(bytes, offset, length);
            if (throwAfterDelivery) {
                throw new IOException("injected: failed after delivery");
            }
        }

        @Override
        public void flush() throws IOException {
            if (failFlush) {
                flushFailed = true;
                throw new IOException("injected: flush failed");
            }
        }
    }
}
