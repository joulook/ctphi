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

import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs the read step of {@code check} without the command, which this build refuses at its start,
 * by two routes; for tests only.
 *
 * <ul>
 *   <li>Route R, for inputs that are rejected or stopped: the report pipeline with a running phase
 *       that runs the read step and then rejects the inputs when an error was recorded; it gives
 *       the published text report and the exit code.</li>
 *   <li>Route A, for accepted inputs: a run context of its own, the read step with a sink that
 *       forwards to the context and keeps a copy, the acceptance of the selected checks, and the
 *       release of the context; it gives the diagnostics and the selection.</li>
 * </ul>
 *
 * <p>Each route takes the level of the build whose availability is judged; there is no default.
 */
final class ReadStepRoutes {

    /** A quoted string's contents, matched without backtracking so that long paths do not recurse deeply. */
    private static final String QUOTED = "([^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+)";
    private static final Pattern DIAGNOSTIC = Pattern.compile(
            "diagnostic: (error|warning) (\\S+) (?:-|\"" + QUOTED + "\"(?::(\\d+))?(?::(\\d+))?) \"" + QUOTED + "\"");

    private ReadStepRoutes() {
    }

    /**
     * What route R published.
     *
     * @param exit the exit code, or empty when the report says the run was interrupted
     * @param report the text report
     * @param diagnostics each diagnostic of the report as {@code name line:column severity CODE
     *     message}, where name is the file name of the file, or {@code -}
     * @param rejected whether the running phase rejected the inputs
     * @param totalAfterReading the accounted total when the read step had returned or thrown, or -1 if it
     *     never ran
     * @param totalAfterRejection the accounted total after the rejection, or -1 if there was none
     */
    record Published(OptionalInt exit, String report, List<String> diagnostics, boolean rejected,
            long totalAfterReading, long totalAfterRejection) {

        /**
         * Returns the report line that starts with a prefix.
         *
         * @param prefix the prefix
         * @return the line
         */
        String line(String prefix) {
            return report.lines().filter(line -> line.startsWith(prefix)).findFirst().orElseThrow();
        }
    }

    /**
     * What route A gives.
     *
     * @param diagnostics each diagnostic as route R lists it, in the order recorded
     * @param selected the accepted selection
     */
    record Accepted(List<String> diagnostics, List<String> selected) {
    }

    /** The inputs of a run: model files, then the property file. */
    static List<InputFile> inputs(List<Path> models, Path property) {
        return argumentInputs(strings(models), property.toString());
    }

    /**
     * The inputs of a run from the arguments as given on a command line, each passed unchanged:
     * model files, then the property file.
     *
     * @param models the model arguments
     * @param property the property argument
     * @return the inputs
     */
    static List<InputFile> argumentInputs(List<String> models, String property) {
        List<InputFile> inputs = new ArrayList<>();
        for (String model : models) {
            inputs.add(new InputFile(model, InputKind.ofFileName(model).orElse(InputKind.CTM), null));
        }
        inputs.add(new InputFile(property, InputKind.CTP, null));
        return inputs;
    }

    private static List<String> strings(List<Path> paths) {
        return paths.stream().map(Path::toString).toList();
    }

    /**
     * Route R.
     *
     * @param budget the run's budget
     * @param level the level of the build
     * @param models the model files
     * @param property the property file
     * @param selection the selected check names, or null for all
     * @param warningsAsErrors whether warnings are published as errors
     * @param beforeRejection run after the read step and before the rejection
     * @return what was published
     */
    static Published routeR(Budget budget, int level, List<Path> models, Path property, List<String> selection,
            boolean warningsAsErrors, Runnable beforeRejection) {
        return argumentRouteR(budget, level, strings(models), property.toString(), selection, warningsAsErrors,
                beforeRejection);
    }

    /**
     * Route R with the model and property arguments as given on a command line, each passed
     * unchanged to the read step and to the run's inputs.
     *
     * @param budget the run's budget
     * @param level the level of the build
     * @param models the model arguments
     * @param property the property argument
     * @param selection the selected check names, or null for all
     * @param warningsAsErrors whether warnings are published as errors
     * @param beforeRejection run after the read step and before the rejection
     * @return what was published
     */
    static Published argumentRouteR(Budget budget, int level, List<String> models, String property,
            List<String> selection, boolean warningsAsErrors, Runnable beforeRejection) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        long[] totals = {-1, -1};
        boolean[] rejected = {false};
        RunBody body = context -> {
            ReadStep.Outcome outcome;
            try {
                outcome = ReadStep.run(context, context::diagnostic, models, property, ReadStep.NETWORK_NAME,
                        selection, warningsAsErrors, level);
            } finally {
                totals[0] = budget.accountedMemory();
            }
            try {
                beforeRejection.run();
                if (!outcome.hasError()) {
                    throw new IllegalStateException("route R is for inputs that are rejected or stopped");
                }
                context.reject();
                rejected[0] = true;
            } finally {
                outcome.close();
            }
            totals[1] = budget.accountedMemory();
        };
        OutputSpec spec = new OutputSpec(Report.Kind.CHECK, ReportFormat.TEXT, argumentInputs(models, property), null,
                null,
                "test", out, new PrintStream(err, true, StandardCharsets.UTF_8), new RunControl(budget),
                FileOps.SYSTEM);
        OptionalInt exit = ReportPipeline.run(spec, body);
        String report = out.toString(StandardCharsets.UTF_8);
        if (report.isEmpty()) {
            throw new AssertionError("no report: " + err.toString(StandardCharsets.UTF_8));
        }
        List<String> diagnostics = new ArrayList<>();
        for (String line : report.lines().toList()) {
            Matcher matcher = DIAGNOSTIC.matcher(line);
            if (matcher.matches()) {
                String file = matcher.group(3) == null ? "-" : Path.of(unescape(matcher.group(3))).getFileName()
                        .toString();
                String position = matcher.group(4) == null ? "" : " " + matcher.group(4) + ":"
                        + (matcher.group(5) == null ? "0" : matcher.group(5));
                diagnostics.add(file + position + " " + matcher.group(1) + " " + matcher.group(2) + " "
                        + unescape(matcher.group(6)));
            } else if (line.startsWith("diagnostic:")) {
                throw new AssertionError("unparsed: " + line);
            }
        }
        return new Published(exit, report, diagnostics, rejected[0], totals[0], totals[1]);
    }

    /**
     * Route A. Fails if the read step records an error. The context is released in every case.
     *
     * @param budget the run's budget
     * @param level the level of the build
     * @param models the model files
     * @param property the property file
     * @param selection the selected check names, or null for all
     * @param warningsAsErrors whether warnings are published as errors
     * @return the diagnostics and the accepted selection
     */
    static Accepted routeA(Budget budget, int level, List<Path> models, Path property, List<String> selection,
            boolean warningsAsErrors) {
        return argumentRouteA(budget, level, strings(models), property.toString(), selection, warningsAsErrors);
    }

    /**
     * Route A with the model and property arguments as given on a command line, each passed
     * unchanged to the read step and to the run's inputs.
     *
     * @param budget the run's budget
     * @param level the level of the build
     * @param models the model arguments
     * @param property the property argument
     * @param selection the selected check names, or null for all
     * @param warningsAsErrors whether warnings are published as errors
     * @return the diagnostics and the accepted selection
     */
    static Accepted argumentRouteA(Budget budget, int level, List<String> models, String property,
            List<String> selection, boolean warningsAsErrors) {
        long start = budget.accountedMemory();
        RunContext context = new RunContext(Report.Kind.CHECK, "test", argumentInputs(models, property), budget);
        List<String> diagnostics = new ArrayList<>();
        try {
            ReadStep.Outcome outcome = ReadStep.run(context, diagnostic -> {
                context.diagnostic(diagnostic);
                diagnostics.add(listed(diagnostic));
            }, models, property, ReadStep.NETWORK_NAME, selection, warningsAsErrors, level);
            try {
                if (outcome.hasError()) {
                    throw new AssertionError("route A is for accepted inputs: " + diagnostics);
                }
                context.acceptChecks(outcome.selected());
                return new Accepted(diagnostics, List.copyOf(outcome.selected()));
            } finally {
                outcome.close();
            }
        } finally {
            context.release();
            if (budget.accountedMemory() != start) {
                throw new AssertionError("the run left " + (budget.accountedMemory() - start) + " bytes accounted");
            }
        }
    }

    private static String listed(Diagnostic diagnostic) {
        String file = diagnostic.file() == null ? "-" : Path.of(diagnostic.file()).getFileName().toString();
        String position = diagnostic.file() == null ? "" : " " + diagnostic.line() + ":" + diagnostic.column();
        return file + position + " " + diagnostic.severity().name().toLowerCase(java.util.Locale.ROOT) + " "
                + diagnostic.code() + " " + diagnostic.message();
    }

    /** Undoes the escapes of a JSON string. */
    private static String unescape(String text) {
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\') {
                plain.append(c);
                continue;
            }
            char next = text.charAt(++i);
            switch (next) {
                case 'n' -> plain.append('\n');
                case 'r' -> plain.append('\r');
                case 't' -> plain.append('\t');
                case 'b' -> plain.append('\b');
                case 'f' -> plain.append('\f');
                case 'u' -> {
                    plain.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> plain.append(next);
            }
        }
        return plain.toString();
    }
}
