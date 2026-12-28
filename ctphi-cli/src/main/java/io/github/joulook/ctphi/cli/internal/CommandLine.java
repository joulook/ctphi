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

import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.syntax.api.NetworkStep;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The parsed command line of one of the commands {@code check}, {@code compose} and
 * {@code replay}.
 *
 * <p>The grammar: the command, then options and input files in any order, where {@code --} ends
 * the options and every later argument is a file. Each option takes its value from the next
 * argument, except {@code --warnings-as-errors}, which takes none; {@code --check} may be repeated,
 * each time with a different id, and every other option given at most once. Files are recognised by their extensions
 * {@code .tg}, {@code .ctm}, {@code .ctp} and {@code .ctc}. The model files come first, all
 * {@code .tg} or all {@code .ctm}; {@code check} then takes one property file, {@code replay} one
 * property file and one or more certificates, and {@code compose} nothing more.
 *
 * <p>Limits: {@code --max-states N} takes a natural number; {@code --max-memory SIZE} a natural
 * number of bytes, optionally followed by {@code K}, {@code M}, {@code G} or {@code T} for powers of
 * 1024; {@code --timeout DURATION} a natural number of seconds, optionally followed by {@code ms},
 * {@code s}, {@code m} or {@code h}. A value that does not fit in 64 bits is refused.
 *
 * @param command the command
 * @param inputs the input files in command-line order, without digests
 * @param checks the check ids given with {@code --check}, in order
 * @param model the network given with {@code --model}, or null
 * @param modelName the name given with {@code --model-name}, or null
 * @param format the report format; {@code compose} writes no report and does not take the option
 * @param output the output file, or null for standard output
 * @param evidence the evidence directory, or null
 * @param maxStates the state limit, {@link Budget#NO_LIMIT} if none
 * @param maxMemory the memory limit in bytes, {@link Budget#NO_LIMIT} if none
 * @param timeoutNanos the time limit in nanoseconds, {@link Budget#NO_LIMIT} if none
 * @param warningsAsErrors whether warnings are errors
 */
record CommandLine(Command command, List<InputFile> inputs, List<String> checks, String model, String modelName,
        ReportFormat format, Path output, Path evidence, long maxStates, long maxMemory, long timeoutNanos,
        boolean warningsAsErrors) {

    /** The commands that take input files. */
    enum Command {
        /** Checks properties. */
        CHECK("check"),
        /** Writes the composed graph of a network. */
        COMPOSE("compose"),
        /** Replays certificates. */
        REPLAY("replay");

        private final String id;

        Command(String id) {
            this.id = id;
        }

        /**
         * Returns the command's name on the command line.
         *
         * @return the name
         */
        String id() {
            return id;
        }
    }

    /** A usage error found while parsing; its message is for standard error. */
    static final class UsageError extends Exception {

        private static final long serialVersionUID = 1L;

        /**
         * Creates the error.
         *
         * @param message the message, without the program name
         */
        UsageError(String message) {
            super(message);
        }
    }

    /**
     * Parses the arguments that follow the command.
     *
     * @param command the command
     * @param args the arguments after it
     * @return the command line
     * @throws UsageError if the arguments do not follow the grammar
     */
    static CommandLine parse(Command command, List<String> args) throws UsageError {
        List<String> files = new ArrayList<>();
        List<String> checks = new ArrayList<>();
        Set<String> given = new HashSet<>();
        Set<String> checkIds = new HashSet<>();
        String model = null;
        String modelName = null;
        ReportFormat format = ReportFormat.TEXT;
        String output = null;
        String evidence = null;
        long maxStates = Budget.NO_LIMIT;
        long maxMemory = Budget.NO_LIMIT;
        long timeout = Budget.NO_LIMIT;
        boolean warningsAsErrors = false;
        boolean optionsEnded = false;
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (optionsEnded || !arg.startsWith("-")) {
                files.add(arg);
                continue;
            }
            if (arg.equals("--")) {
                optionsEnded = true;
                continue;
            }
            boolean flag = arg.equals("--warnings-as-errors");
            if (!flag && !isValueOption(arg)) {
                throw new UsageError("unknown option " + Diagnostics.quote(arg));
            }
            if (!arg.equals("--check") && !given.add(arg)) {
                throw new UsageError("the option " + arg + " is given twice");
            }
            if (flag) {
                warningsAsErrors = true;
                continue;
            }
            if (!appliesTo(arg, command)) {
                throw new UsageError("the option " + arg + " does not apply to '" + command.id() + "'");
            }
            if (i + 1 == args.size()) {
                throw new UsageError("the option " + arg + " needs a value");
            }
            String value = args.get(++i);
            switch (arg) {
                case "--check" -> {
                    String id = identifier(arg, value);
                    if (!checkIds.add(id)) {
                        throw new UsageError("the check " + Diagnostics.quote(id) + " is given twice");
                    }
                    checks.add(id);
                }
                case "--model" -> model = identifier(arg, value);
                case "--model-name" -> modelName = networkName(arg, value);
                case "--format" -> format = format(value);
                case "--output" -> output = value;
                case "--evidence" -> evidence = value;
                case "--max-states" -> maxStates = number(arg, value, "", 1);
                case "--max-memory" -> maxMemory = size(arg, value);
                case "--timeout" -> timeout = duration(arg, value);
                default -> throw new AssertionError(arg);
            }
        }
        List<InputFile> inputs = inputs(command, files);
        if (model != null && inputs.get(0).kind() == InputKind.TG) {
            throw new UsageError("--model selects a network of .ctm files and does not apply to .tg files");
        }
        if (command == Command.COMPOSE) {
            if (output == null) {
                throw new UsageError("'compose' needs --output <file.ctm>");
            }
            if (InputKind.ofFileName(output).orElse(null) != InputKind.CTM) {
                throw new UsageError("the --output of 'compose' is a .ctm file");
            }
        }
        return new CommandLine(command, inputs, List.copyOf(checks), model, modelName, format,
                output == null ? null : path("--output", output),
                evidence == null ? null : path("--evidence", evidence),
                maxStates, maxMemory, timeout, warningsAsErrors);
    }

    private static boolean isValueOption(String option) {
        return switch (option) {
            case "--check", "--model", "--model-name", "--format", "--output", "--evidence", "--max-states",
                    "--max-memory", "--timeout" -> true;
            default -> false;
        };
    }

    private static boolean appliesTo(String option, Command command) {
        return switch (option) {
            case "--check", "--format" -> command != Command.COMPOSE;
            case "--model" -> command == Command.COMPOSE;
            case "--evidence" -> command == Command.CHECK;
            default -> true;
        };
    }

    /** Checks the order and kinds of the input files. */
    private static List<InputFile> inputs(Command command, List<String> files) throws UsageError {
        List<InputFile> inputs = new ArrayList<>();
        for (String file : files) {
            InputKind kind = InputKind.ofFileName(file).orElseThrow(() -> new UsageError("the file "
                    + Diagnostics.quotePath(file) + " has none of the extensions .tg, .ctm, .ctp and .ctc"));
            path("the file", file);
            inputs.add(new InputFile(file, kind, null));
        }
        int models = 0;
        while (models < inputs.size()
                && (inputs.get(models).kind() == InputKind.TG || inputs.get(models).kind() == InputKind.CTM)) {
            models++;
        }
        if (models == 0) {
            throw new UsageError("'" + command.id() + "' needs one or more model files (.tg or .ctm) first");
        }
        for (int i = 1; i < models; i++) {
            if (inputs.get(i).kind() != inputs.get(0).kind()) {
                throw new UsageError("the model files are all .tg files or all .ctm files");
            }
        }
        List<InputKind> rest = new ArrayList<>();
        for (int i = models; i < inputs.size(); i++) {
            rest.add(inputs.get(i).kind());
        }
        boolean valid = switch (command) {
            case CHECK -> rest.equals(List.of(InputKind.CTP));
            case COMPOSE -> rest.isEmpty();
            case REPLAY -> rest.size() >= 2 && rest.get(0) == InputKind.CTP
                    && rest.subList(1, rest.size()).stream().allMatch(kind -> kind == InputKind.CTC);
        };
        if (!valid) {
            throw new UsageError(switch (command) {
                case CHECK -> "'check' takes model files, then one property file (.ctp)";
                case COMPOSE -> "'compose' takes model files only";
                case REPLAY -> "'replay' takes model files, then one property file (.ctp), then certificates (.ctc)";
            });
        }
        return inputs;
    }

    private static String identifier(String option, String value) throws UsageError {
        if (value.isEmpty()) {
            throw new UsageError("the option " + option + " needs a non-empty value");
        }
        return value;
    }

    private static String networkName(String option, String value) throws UsageError {
        if (!NetworkStep.isNetworkName(identifier(option, value))) {
            throw new UsageError("the option " + option + " needs an identifier that is no reserved word, not "
                    + Diagnostics.quote(value));
        }
        return value;
    }

    private static ReportFormat format(String value) throws UsageError {
        return switch (value) {
            case "text" -> ReportFormat.TEXT;
            case "json" -> ReportFormat.JSON;
            default -> throw new UsageError("--format is text or json, not " + Diagnostics.quote(value));
        };
    }

    private static long size(String option, String value) throws UsageError {
        String[] suffixes = {"K", "M", "G", "T"};
        for (int i = 0; i < suffixes.length; i++) {
            if (value.endsWith(suffixes[i])) {
                return number(option, value, suffixes[i], 1L << (10 * (i + 1)));
            }
        }
        return number(option, value, "", 1);
    }

    private static long duration(String option, String value) throws UsageError {
        long seconds = 1_000_000_000L;
        String[] suffixes = {"ms", "s", "m", "h"};
        long[] units = {1_000_000L, seconds, 60 * seconds, 3600 * seconds};
        for (int i = 0; i < suffixes.length; i++) {
            if (value.endsWith(suffixes[i])) {
                return number(option, value, suffixes[i], units[i]);
            }
        }
        return number(option, value, "", seconds);
    }

    /** Parses {@code value} without {@code suffix} as decimal digits and multiplies it by {@code unit}. */
    private static long number(String option, String value, String suffix, long unit) throws UsageError {
        String digits = value.substring(0, value.length() - suffix.length());
        if (digits.isEmpty() || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new UsageError("the value of " + option + " is not a natural number with an allowed unit: "
                    + Diagnostics.quote(value));
        }
        try {
            return Math.multiplyExact(Long.parseLong(digits), unit);
        } catch (NumberFormatException | ArithmeticException e) {
            throw new UsageError("the value of " + option + " is too large: " + Diagnostics.quote(value));
        }
    }

    private static Path path(String what, String value) throws UsageError {
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            throw new UsageError(what + " is not a valid path: " + Diagnostics.quotePath(value));
        }
    }
}
