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
import io.github.joulook.ctphi.cli.internal.output.ComposePipeline;
import io.github.joulook.ctphi.cli.internal.output.ComposeSpec;
import io.github.joulook.ctphi.cli.internal.output.FileOps;
import io.github.joulook.ctphi.cli.internal.output.OutputSpec;
import io.github.joulook.ctphi.cli.internal.output.ReplayBody;
import io.github.joulook.ctphi.cli.internal.output.ReportPipeline;
import io.github.joulook.ctphi.cli.internal.output.RunControl;
import io.github.joulook.ctphi.cli.internal.output.StartValidation;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.core.api.Budget;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;

/**
 * Handles the arguments of the {@code ctphi} command and decides its exit code.
 *
 * <p>This build answers {@code --help} and {@code --version}, runs {@code compose} by
 * {@link ComposePipeline} and {@code replay} by {@link ReportPipeline} with a {@link ReplayBody}. The
 * command {@code check} is parsed by the grammar of {@link CommandLine}, as the others are, and its
 * output paths are validated as the start of a run does; then it is refused with
 * {@link ExitCode#TOOL_ERROR} as not implemented, before anything is read, created or removed. Anything
 * else is a usage error.
 *
 * <p>Text goes to the given streams with Unix line ends. The class never exits the JVM; it returns
 * the exit code to its caller.
 */
final class Cli {

    /** The name of the command, as it appears in messages. */
    static final String PROGRAM = "ctphi";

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
     * {@link ExitCode#TOOL_ERROR}. A report goes to {@code reportOut}, unless {@code --output} names a
     * file for it.
     *
     * @param args the command-line arguments, without the program name
     * @param out the standard output stream for help and version
     * @param reportOut the standard output stream for a report. It must report its errors by
     *     exceptions, which a {@link PrintStream} does not do. A run writes to one of the two streams only
     * @param err the standard error stream
     * @return the exit code of the run
     */
    static ExitCode run(List<String> args, PrintStream out, OutputStream reportOut, PrintStream err) {
        Invocation invocation = parse(args, out, err);
        if (invocation.line() == null) {
            return invocation.code();
        }
        return start(invocation.line(), reportOut, err, control(invocation.line()));
    }

    /**
     * Creates the flags and the budget of a command's run; its time limit counts from here.
     *
     * @param line the command line
     * @return the control, with the limits of the command line
     */
    static RunControl control(CommandLine line) {
        return new RunControl(Budget.of(line.maxStates(), line.maxMemory(), line.timeoutNanos()));
    }

    /**
     * The result of parsing: a command line to start, or the exit code of a run that ended while
     * parsing (help, version, or a usage error).
     *
     * @param line the command line, or null
     * @param code the exit code when {@code line} is null, otherwise null
     */
    record Invocation(CommandLine line, ExitCode code) {
    }

    /**
     * Parses the command line, answers {@code --help} and {@code --version}, and reports a usage
     * error. Nothing is created or removed.
     *
     * @param args the command-line arguments, without the program name
     * @param out the standard output stream
     * @param err the standard error stream
     * @return the command line of a command, or the exit code of a run that ended here
     */
    static Invocation parse(List<String> args, PrintStream out, PrintStream err) {
        if (args.isEmpty()) {
            err.print(SYNOPSIS);
            err.print("Run 'ctphi --help' for more information.\n");
            err.flush();
            return new Invocation(null, ExitCode.USAGE_ERROR);
        }
        String first = args.get(0);
        for (CommandLine.Command command : CommandLine.Command.values()) {
            if (command.id().equals(first)) {
                try {
                    return new Invocation(CommandLine.parse(command, args.subList(1, args.size())), null);
                } catch (CommandLine.UsageError e) {
                    return new Invocation(null, usageError(err, e.getMessage()));
                }
            }
        }
        return new Invocation(null, information(args, out, err));
    }

    /**
     * Runs {@code compose} or {@code replay}. For {@code check}, validates the output paths against the
     * inputs, and the inputs against each other, then refuses the command, since this build does not
     * implement it; nothing is then read, created or removed.
     *
     * @param line the command line
     * @param reportOut the standard output stream for a report, which reports its errors by exceptions
     * @param err the standard error stream
     * @param control the run's flags and budget
     * @return the exit code of {@code compose} or {@code replay}; {@link ExitCode#TOOL_ERROR} also if the
     *     run was interrupted, when no exit code is used; for {@code check} {@link ExitCode#USAGE_ERROR}
     *     if the paths are refused, otherwise {@link ExitCode#TOOL_ERROR}
     */
    static ExitCode start(CommandLine line, OutputStream reportOut, PrintStream err, RunControl control) {
        if (line.command() == CommandLine.Command.COMPOSE) {
            return ComposePipeline.run(new ComposeSpec(line.inputs(), line.model(), line.modelName(),
                    line.warningsAsErrors(), line.output(), err, control, FileOps.SYSTEM));
        }
        if (line.command() == CommandLine.Command.REPLAY) {
            return replay(line, reportOut, err, control);
        }
        List<Path> inputs = new ArrayList<>();
        for (InputFile input : line.inputs()) {
            inputs.add(Path.of(input.path()));
        }
        Optional<StartValidation.Refusal> refusal = StartValidation.validate(inputs, line.output(), line.evidence());
        if (refusal.isPresent()) {
            err.print(PROGRAM + ": " + refusal.get().message() + "\n");
            err.flush();
            return refusal.get().code();
        }
        err.print(PROGRAM + ": the command '" + line.command().id() + "' is not implemented in this build\n");
        err.flush();
        return ExitCode.TOOL_ERROR;
    }

    /**
     * Runs {@code replay}. A build without a recorded version is refused first, since the report must
     * state the version; nothing is then created or removed.
     */
    private static ExitCode replay(CommandLine line, OutputStream reportOut, PrintStream err, RunControl control) {
        Optional<String> version = version();
        if (version.isEmpty()) {
            return versionMissing(err);
        }
        List<String> models = new ArrayList<>();
        String property = null;
        List<String> certificates = new ArrayList<>();
        for (InputFile input : line.inputs()) {
            switch (input.kind()) {
                case CTP -> property = input.path();
                case CTC -> certificates.add(input.path());
                default -> models.add(input.path());
            }
        }
        OptionalInt code = ReportPipeline.run(new OutputSpec(Report.Kind.REPLAY, line.format(), line.inputs(),
                line.output(), line.evidence(), version.get(), reportOut, err, control, FileOps.SYSTEM),
                new ReplayBody(models, property, certificates, line.modelName(),
                        line.checks().isEmpty() ? null : line.checks(), line.warningsAsErrors()));
        for (ExitCode exit : ExitCode.values()) {
            if (code.isPresent() && exit.code() == code.getAsInt()) {
                return exit;
            }
        }
        // Interrupted: the process ends by the signal, so no exit code is used.
        return ExitCode.TOOL_ERROR;
    }

    private static ExitCode versionMissing(PrintStream err) {
        err.print(PROGRAM + ": internal error: the version of this build is not recorded\n");
        err.flush();
        return ExitCode.TOOL_ERROR;
    }

    /** Answers {@code --help} and {@code --version}, or reports an unknown command or option. */
    private static ExitCode information(List<String> args, PrintStream out, PrintStream err) {
        String first = args.get(0);
        if (first.equals("--help") || first.equals("--version")) {
            if (args.size() > 1) {
                return usageError(err, first + " takes no further arguments");
            }
            if (first.equals("--help")) {
                return write(help(), out, err);
            }
            Optional<String> version = version();
            if (version.isEmpty()) {
                return versionMissing(err);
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
                .append("  replay    replay certificates that show violations of checks\n")
                .append("The command 'check' is not implemented in this build yet.\n")
                .append("\nOptions:\n")
                .append("  --check ID            run only this check (check, replay; repeatable, each id once)\n")
                .append("  --model ID            the network of the .ctm files to compose (compose)\n")
                .append("  --model-name ID       the name of the network of .tg files, or of the composed graph\n")
                .append("  --format text|json    the format of the report (check, replay; default: text)\n")
                .append("  --output FILE         the report file, or the model file of compose (default: standard\n")
                .append("                        output; compose needs one)\n")
                .append("  --evidence DIR        write certificates into DIR, absent or empty (check)\n")
                .append("  --max-states N        the most states of all graphs read or built, together\n")
                .append("  --max-memory SIZE     the most accounted memory, in bytes or with K, M, G or T\n")
                .append("  --timeout DURATION    the time limit, in seconds or with ms, s, m or h\n")
                .append("  --warnings-as-errors  treat warnings as errors\n")
                .append("  --                    end of options: every later argument is a file\n")
                .append("  --help                print this help and exit\n")
                .append("  --version             print the version and exit\n")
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
