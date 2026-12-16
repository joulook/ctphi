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

import io.github.joulook.ctphi.cli.api.ExitCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

/**
 * Handles the arguments of the {@code ctphi} command and decides its exit code.
 *
 * <p>This build answers {@code --help} and {@code --version}. The commands {@code check},
 * {@code compose} and {@code replay} are recognised but not implemented: they are refused with
 * {@link ExitCode#TOOL_ERROR} before anything is read, created or removed. Anything else is a usage
 * error.
 *
 * <p>Text goes to the given streams with Unix line ends. The class never exits the JVM; it returns
 * the exit code to its caller.
 */
final class Cli {

    /** The name of the command, as it appears in messages. */
    static final String PROGRAM = "ctphi";

    /** The commands of ctphi, in the order in which the help lists them. */
    static final List<String> COMMANDS = List.of("check", "compose", "replay");

    /** The resource, next to this class, that records the version of the build. */
    private static final String VERSION_RESOURCE = "version.properties";

    private static final String SYNOPSIS =
            "Usage: ctphi check   [options] <model-file>... <property.ctp>\n"
            + "       ctphi compose [options] <model-file>... --output <file.ctm>\n"
            + "       ctphi replay  [options] <model-file>... <property.ctp> <certificate.ctc>...\n"
            + "       ctphi --help | --version\n";

    private Cli() {
    }

    /**
     * Runs the command line {@code args} and returns its exit code.
     *
     * <p>{@code --help} and {@code --version} write to {@code out}; every diagnostic and the usage
     * text after a usage error go to {@code err}. If writing to {@code out} fails, the result is
     * {@link ExitCode#TOOL_ERROR}.
     *
     * @param args the command-line arguments, without the program name
     * @param out the standard output stream
     * @param err the standard error stream
     * @return the exit code of the run
     */
    static ExitCode run(List<String> args, PrintStream out, PrintStream err) {
        if (args.isEmpty()) {
            err.print(SYNOPSIS);
            err.print("Run 'ctphi --help' for more information.\n");
            err.flush();
            return ExitCode.USAGE_ERROR;
        }
        String first = args.get(0);
        if (COMMANDS.contains(first)) {
            err.print(PROGRAM + ": the command '" + first + "' is not implemented in this build\n");
            err.flush();
            return ExitCode.TOOL_ERROR;
        }
        if (first.equals("--help") || first.equals("--version")) {
            if (args.size() > 1) {
                return usageError(err, first + " takes no further arguments");
            }
            if (first.equals("--help")) {
                return write(help(), out, err);
            }
            Optional<String> version = version();
            if (version.isEmpty()) {
                err.print(PROGRAM + ": internal error: the version of this build is not recorded\n");
                err.flush();
                return ExitCode.TOOL_ERROR;
            }
            return write(PROGRAM + " " + version.get() + "\n", out, err);
        }
        String kind = first.startsWith("-") ? "option" : "command";
        return usageError(err, "unknown " + kind + " " + Diagnostics.quote(first));
    }

    /**
     * Returns the text printed by {@code ctphi --help}.
     *
     * @return the help text, ending with a line end
     */
    static String help() {
        StringBuilder text = new StringBuilder();
        text.append("ctphi: a model checker for colored timed properties of discrete timed graphs\n")
                .append("and of networks of timed automata.\n\n")
                .append(SYNOPSIS)
                .append("\nCommands:\n")
                .append("  check     check the properties of a property file on a model\n")
                .append("  compose   write the discrete timed graph of a network as a model file\n")
                .append("  replay    re-check certificates written by 'ctphi check'\n")
                .append("No command is implemented in this build yet.\n")
                .append("\nOptions:\n")
                .append("  --help     print this help and exit\n")
                .append("  --version  print the version and exit\n")
                .append("\nExit codes (when several apply, the largest is used):\n");
        for (ExitCode code : ExitCode.values()) {
            text.append("  ").append(code.code()).append("  ").append(code.description()).append('\n');
        }
        return text.toString();
    }

    /**
     * Returns the version of this build, as recorded in the resource {@code version.properties} next to
     * this class.
     *
     * @return the version, or empty if the resource is missing, unreadable or has no version
     */
    static Optional<String> version() {
        try (InputStream in = Cli.class.getResourceAsStream(VERSION_RESOURCE)) {
            if (in == null) {
                return Optional.empty();
            }
            Properties properties = new Properties();
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            String version = properties.getProperty("version");
            return version == null || version.isBlank() ? Optional.empty() : Optional.of(version.strip());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Reports a usage error and the synopsis on {@code err}, and returns {@link ExitCode#USAGE_ERROR}. */
    private static ExitCode usageError(PrintStream err, String message) {
        err.print(PROGRAM + ": " + message + "\n");
        err.print(SYNOPSIS);
        err.print("Run 'ctphi --help' for more information.\n");
        err.flush();
        return ExitCode.USAGE_ERROR;
    }

    /**
     * Writes {@code text} to {@code out} and returns {@link ExitCode#SUCCESS}, or reports the failure
     * on {@code err} and returns {@link ExitCode#TOOL_ERROR} if the text could not be written.
     */
    private static ExitCode write(String text, PrintStream out, PrintStream err) {
        out.print(text);
        out.flush();
        if (out.checkError()) {
            err.print(PROGRAM + ": could not write to standard output\n");
            err.flush();
            return ExitCode.TOOL_ERROR;
        }
        return ExitCode.SUCCESS;
    }
}
