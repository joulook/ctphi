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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.cli.internal.output.RunControl;
import io.github.joulook.ctphi.core.api.Budget;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Tests the process entry point: internal errors of every kind, and the real process exit status. */
class EntryPointTest {

    /** The stream for a report in runs that write none: every write fails the test. */
    private static final OutputStream NONE = new OutputStream() {
        @Override
        public void write(int b) {
            throw new AssertionError("a report is written");
        }
    };

    private static PrintStream utf8(OutputStream stream) {
        return new PrintStream(stream, false, StandardCharsets.UTF_8);
    }

    @Test
    void internalErrorStatusIsTheToolErrorCode() {
        assertEquals(ExitCode.TOOL_ERROR.code(), Main.INTERNAL_ERROR_STATUS);
    }

    /** Returns a stream on which every print throws {@code failure}, as a failing command would. */
    private static PrintStream throwingOnPrint(Error failure) {
        return new PrintStream(OutputStream.nullOutputStream()) {
            @Override
            public void print(String s) {
                throw failure;
            }
        };
    }

    @Test
    void errorThrownWhileTheCommandRunsIsAnInternalErrorOnOneLine() {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = Main.run(new String[] {"--help"}, throwingOnPrint(new StackOverflowError()), NONE, utf8(err));
        assertEquals(6, status);
        assertEquals("ctphi: internal error: java.lang.StackOverflowError\n", err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void exceptionMessageIsEscapedInTheInternalError() {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = Main.run(new String[] {"--version"},
                throwingOnPrint(new NoClassDefFoundError("io/example/Missing\nat line two")), NONE, utf8(err));
        assertEquals(6, status);
        assertEquals("ctphi: internal error: java.lang.NoClassDefFoundError: 'io/example/Missing\\u000aat line two'\n",
                err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void failureToReportAnInternalErrorKeepsTheStatus() {
        PrintStream out = throwingOnPrint(new OutOfMemoryError("test"));
        PrintStream err = throwingOnPrint(new OutOfMemoryError("cannot print either"));
        assertEquals(6, Main.run(new String[] {"--help"}, out, NONE, err));
    }

    /** After a signal the JVM is already shutting down, and the entry point does not exit it. */
    @Test
    void entryPointExitsTheJvmUnlessShutdownIsInProgress() {
        assertTrue(Main.exitsTheJvm(null));
        RunControl control = new RunControl(Budget.unlimited());
        assertTrue(Main.exitsTheJvm(control));
        control.signal();
        assertFalse(Main.exitsTheJvm(control));
    }

    @Test
    void runReturnsTheStatusOfTheCommand() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"--version"}, utf8(out), NONE, utf8(err)));
        assertEquals(5, Main.run(new String[0], utf8(out), NONE, utf8(err)));
        assertEquals(5, Main.run(new String[] {"replay"}, utf8(out), NONE, utf8(err)));
        assertEquals(6, Main.run(new String[] {"check", "m.ctm", "p.ctp"}, utf8(out), NONE, utf8(err)));
        // The files are missing, which the report says.
        ByteArrayOutputStream report = new ByteArrayOutputStream();
        assertEquals(4, Main.run(new String[] {"replay", "m.ctm", "p.ctp", "c.ctc"}, utf8(out), report, utf8(err)));
        assertTrue(report.toString(StandardCharsets.UTF_8).endsWith("exit=4\nEND ctphi-report-1\n"));
    }

    @Test
    void processExitsWithTheStatusOfTheCommand() throws IOException, InterruptedException {
        assertEquals(5, runProcess());
        assertEquals(0, runProcess("--version"));
        assertEquals(0, runProcess("--help"));
        assertEquals(6, runProcess("check", "model.ctm", "property.ctp"));
        assertEquals(4, runProcess("replay", "model.ctm", "property.ctp", "certificate.ctc"));
        assertEquals(5, runProcess("--bogus"));
    }

    /** Runs the entry point in a new JVM with the test class path and returns its exit status. */
    private static int runProcess(String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(Main.class.getName());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "the process ends");
        return process.exitValue();
    }
}
