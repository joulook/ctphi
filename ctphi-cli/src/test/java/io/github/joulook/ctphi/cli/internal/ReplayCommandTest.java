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

package io.github.joulook.ctphi.cli.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.cli.internal.output.ReplayFiles;
import io.github.joulook.ctphi.cli.internal.output.RunControl;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the way of {@code replay} from the arguments to its report: the stream that the report goes to,
 * a failing one, an interrupt before the run, and the output file.
 */
class ReplayCommandTest {

    @TempDir
    Path directory;

    private List<String> arguments;
    private Path certificate;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void createFiles() throws IOException {
        ReplayFiles files = new ReplayFiles(directory, ReplayFiles.MODEL, ReplayFiles.PROPERTY);
        certificate = files.tooLate("c5.ctc", "within5", "5");
        arguments = List.of("replay", files.model().toString(), files.property().toString(), certificate.toString());
    }

    private int run(OutputStream report, String... options) {
        List<String> all = new ArrayList<>(arguments);
        all.addAll(List.of(options));
        return Main.run(all.toArray(String[]::new), new PrintStream(out, true, StandardCharsets.UTF_8), report,
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void theReportGoesToItsOwnStream() {
        ByteArrayOutputStream report = new ByteArrayOutputStream();
        assertEquals(0, run(report));
        assertEquals(List.of("inputs: accepted", "stop: none", "model: dtg \"waiting\", states 2, edges 2",
                "c5.ctc CONFIRMED", "status: interrupted=no exit=0"),
                ReplayFiles.summary(report.toString(StandardCharsets.UTF_8)));
        assertEquals("", out.toString(StandardCharsets.UTF_8) + err.toString(StandardCharsets.UTF_8));
    }

    /** A failed write is an error of the run, so no stream that hides it stands in between. */
    @Test
    void aFailingStreamOfTheReportIsAnError() {
        OutputStream closed = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("closed");
            }
        };
        assertEquals(6, run(closed));
        assertEquals("ctphi: I/O error on standard output: 'closed'; delivery of the report could not be confirmed\n",
                err.toString(StandardCharsets.UTF_8));
        assertEquals("", out.toString(StandardCharsets.UTF_8));
    }

    /** The process writes the report to its standard output and says so if that fails. */
    @Test
    void theProcessReportsAFailingStandardOutput() throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("java.class.path"), Main.class.getName()));
        command.addAll(arguments);
        Path report = directory.resolve("report.txt");
        assertEquals(0, process(command, report.toFile()));
        assertTrue(Files.readString(report).endsWith("exit=0\nEND ctphi-report-1\n"));
        Path full = Path.of("/dev/full");
        if (Files.exists(full)) {
            assertEquals(6, process(command, full.toFile()));
            String message = Files.readString(directory.resolve("err.txt"));
            assertTrue(message.startsWith("ctphi: I/O error on standard output: "), message);
            assertTrue(message.endsWith("; delivery of the report could not be confirmed\n"), message);
        }
    }

    private int process(List<String> command, File standardOutput) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectOutput(standardOutput)
                .redirectError(directory.resolve("err.txt").toFile()).start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "the process ends");
        return process.exitValue();
    }

    @Test
    void anInterruptBeforeTheRunIsReported() throws CommandLine.UsageError {
        CommandLine line = CommandLine.parse(CommandLine.Command.REPLAY, arguments.subList(1, arguments.size()));
        RunControl control = Cli.control(line);
        control.signal();
        ByteArrayOutputStream report = new ByteArrayOutputStream();
        assertEquals(ExitCode.TOOL_ERROR, Cli.start(line, report, new PrintStream(err, true, StandardCharsets.UTF_8),
                control));
        assertEquals(List.of("inputs: not accepted", "stop: INTERRUPTED", "model: none (not built)",
                "status: interrupted=yes exit=none"), ReplayFiles.summary(report.toString(StandardCharsets.UTF_8)));
        assertTrue(report.toString(StandardCharsets.UTF_8).contains("\"" + certificate + "\" ctc none\n"));
        assertEquals("", err.toString(StandardCharsets.UTF_8));
    }

    /** An earlier report is removed at the start, also if the inputs are then rejected. */
    @Test
    void aRejectedRunReplacesAnEarlierReport() throws IOException {
        Path output = Files.writeString(directory.resolve("r.txt"), "an earlier report\n");
        Files.writeString(certificate, "x");
        assertEquals(4, run(OutputStream.nullOutputStream(), "--output", output.toString()));
        assertEquals(List.of("E-CTC-SYNTAX", "inputs: not accepted", "stop: none", "model: none (not built)",
                "status: interrupted=no exit=4"), ReplayFiles.summary(Files.readString(output)));
        assertEquals("", err.toString(StandardCharsets.UTF_8));
    }

    /** The limits of the command line reach the run. */
    @Test
    void theLimitsOfTheCommandLineHold() {
        assertEquals(3, run(OutputStream.nullOutputStream(), "--max-states", "1"));
        assertEquals(0, run(OutputStream.nullOutputStream(), "--max-states", "2"));
        assertEquals(3, run(OutputStream.nullOutputStream(), "--max-memory", "100"));
        assertEquals(3, run(OutputStream.nullOutputStream(), "--timeout", "0"));
    }
}
