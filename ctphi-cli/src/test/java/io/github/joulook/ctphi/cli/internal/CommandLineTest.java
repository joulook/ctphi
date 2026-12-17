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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.api.ExitCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests the help, version and usage behaviour of the {@code ctphi} command line. */
class CommandLineTest {

    /** The outcome of one run: its exit code and what it wrote to each stream. */
    private record Outcome(ExitCode code, String out, String err) {
    }

    private static Outcome run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ExitCode code = Cli.run(List.of(args), utf8(out), utf8(err));
        return new Outcome(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static PrintStream utf8(OutputStream stream) {
        return new PrintStream(stream, false, StandardCharsets.UTF_8);
    }

    @Test
    void noArgumentsPrintsUsageAndExitsWithUsageError() {
        Outcome outcome = run();
        assertEquals(ExitCode.USAGE_ERROR, outcome.code());
        assertEquals(5, outcome.code().code());
        assertEquals("", outcome.out());
        assertTrue(outcome.err().startsWith("Usage: ctphi check "), outcome.err());
    }

    @Test
    void versionPrintsTheBuildVersionAndSucceeds() {
        String expected = System.getProperty("ctphi.expectedVersion");
        assertNotNull(expected, "the build passes the expected version to the tests");
        Outcome outcome = run("--version");
        assertEquals(ExitCode.SUCCESS, outcome.code());
        assertEquals(0, outcome.code().code());
        assertEquals("ctphi " + expected + "\n", outcome.out());
        assertEquals("", outcome.err());
    }

    @Test
    void helpPrintsSynopsisCommandsOptionsAndExitCodesAndSucceeds() {
        String expected = ""
                + "ctphi: a model checker for colored timed properties of discrete timed graphs\n"
                + "and of networks of timed automata.\n"
                + "\n"
                + "Usage: ctphi check   [options] <model-file>... <property.ctp>\n"
                + "       ctphi compose [options] <model-file>... --output <file.ctm>\n"
                + "       ctphi replay  [options] <model-file>... <property.ctp> <certificate.ctc>...\n"
                + "       ctphi --help | --version\n"
                + "\n"
                + "Commands:\n"
                + "  check     check the properties of a property file on a model\n"
                + "  compose   write the discrete timed graph of a network as a model file\n"
                + "  replay    re-check certificates written by 'ctphi check'\n"
                + "No command is implemented in this build yet.\n"
                + "\n"
                + "Options:\n"
                + "  --check ID            run only this check (check, replay; repeatable, each id once)\n"
                + "  --model ID            the network of the .ctm files to compose (compose)\n"
                + "  --model-name ID       the name of the network of .tg files, or of the composed graph\n"
                + "  --format text|json    the format of the report (default: text)\n"
                + "  --output FILE         the report file, or the model file of compose (default: standard\n"
                + "                        output; compose needs one)\n"
                + "  --evidence DIR        write certificates into DIR, absent or empty (check)\n"
                + "  --max-states N        the most states of any graph the run builds\n"
                + "  --max-memory SIZE     the most accounted memory, in bytes or with K, M, G or T\n"
                + "  --timeout DURATION    the time limit, in seconds or with ms, s, m or h\n"
                + "  --warnings-as-errors  treat warnings as errors\n"
                + "  --                    end of options: every later argument is a file\n"
                + "  --help                print this help and exit\n"
                + "  --version             print the version and exit\n"
                + "\n"
                + "Exit codes (when several apply, the largest is used):\n"
                + "  0  every selected check holds, the model was composed, or every certificate was confirmed\n"
                + "  1  some check fails, or some certificate is rejected\n"
                + "  2  some check has no verdict in the requested semantics\n"
                + "  3  a resource limit (states, memory or time) ended a check or the run\n"
                + "  4  an input was rejected: unreadable, ill-formed, or not supported\n"
                + "  5  usage error in the command line\n"
                + "  6  internal error, output failure, or a request this build does not implement\n";
        Outcome outcome = run("--help");
        assertEquals(ExitCode.SUCCESS, outcome.code());
        assertEquals("", outcome.err());
        assertEquals(expected, outcome.out());
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "compose", "replay"})
    void unimplementedCommandIsRefusedWithToolError(String command) {
        Outcome outcome = switch (command) {
            case "check" -> run(command, "model.ctm", "property.ctp");
            case "compose" -> run(command, "model.ctm", "--output", "composed.ctm");
            default -> run(command, "model.ctm", "property.ctp", "certificate.ctc");
        };
        assertEquals(ExitCode.TOOL_ERROR, outcome.code());
        assertEquals("", outcome.out());
        assertEquals("ctphi: the command '" + command + "' is not implemented in this build\n", outcome.err());
    }

    @ParameterizedTest
    @ValueSource(strings = {"--frobnicate", "-v", "verify", "model.ctm"})
    void unknownArgumentIsAUsageError(String argument) {
        Outcome outcome = run(argument);
        assertEquals(ExitCode.USAGE_ERROR, outcome.code());
        assertEquals("", outcome.out());
        assertTrue(outcome.err().startsWith("ctphi: unknown "), outcome.err());
        assertTrue(outcome.err().contains("'" + argument + "'"), outcome.err());
    }

    @ParameterizedTest
    @ValueSource(strings = {"--help", "--version"})
    void informationOptionWithFurtherArgumentsIsAUsageError(String option) {
        Outcome outcome = run(option, "extra");
        assertEquals(ExitCode.USAGE_ERROR, outcome.code());
        assertEquals("", outcome.out());
        assertTrue(outcome.err().startsWith("ctphi: " + option + " takes no further arguments\n"), outcome.err());
    }

    @Test
    void failureToWriteStandardOutputIsAToolError() {
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("closed");
            }
        };
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ExitCode code = Cli.run(List.of("--version"), utf8(broken), utf8(err));
        assertEquals(ExitCode.TOOL_ERROR, code);
        assertEquals("ctphi: could not write to standard output\n", err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void failureToFlushStandardOutputIsAToolError() {
        OutputStream unflushable = new OutputStream() {
            @Override
            public void write(int b) {
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("flush failed");
            }
        };
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ExitCode code = Cli.run(List.of("--help"), utf8(unflushable), utf8(err));
        assertEquals(ExitCode.TOOL_ERROR, code);
        assertEquals("ctphi: could not write to standard output\n", err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void failureToWriteStandardErrorKeepsTheExitCode() {
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("closed");
            }
        };
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(ExitCode.USAGE_ERROR, Cli.run(List.of(), utf8(out), utf8(broken)));
        assertEquals(ExitCode.USAGE_ERROR, Cli.run(List.of("--bogus"), utf8(out), utf8(broken)));
        assertEquals(ExitCode.USAGE_ERROR, Cli.run(List.of("check"), utf8(out), utf8(broken)));
        assertEquals(ExitCode.TOOL_ERROR, Cli.run(List.of("check", "m.ctm", "p.ctp"), utf8(out), utf8(broken)));
        assertEquals("", out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void unknownArgumentIsEscapedAndShortenedInTheDiagnostic() {
        Outcome escaped = run("\u001b[31mRED\u001b[0m\n");
        assertEquals(ExitCode.USAGE_ERROR, escaped.code());
        assertTrue(escaped.err().startsWith("ctphi: unknown command '\\u001b[31mRED\\u001b[0m\\u000a'\n"),
                escaped.err());

        Outcome shortened = run("-" + "x".repeat(130_000));
        assertEquals(ExitCode.USAGE_ERROR, shortened.code());
        String firstLine = shortened.err().substring(0, shortened.err().indexOf('\n'));
        assertEquals("ctphi: unknown option '-" + "x".repeat(119) + "'... (130001 characters)", firstLine);
    }
}
