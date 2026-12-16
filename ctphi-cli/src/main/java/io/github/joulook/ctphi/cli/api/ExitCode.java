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

package io.github.joulook.ctphi.cli.api;

/**
 * The exit codes of the {@code ctphi} command.
 *
 * <p>When several codes apply to one run, the run exits with the largest of them. The exit code
 * summarises the run; the status of each individual check is in the report.
 *
 * <p>These are the codes of a run that completes. A process that is ended by an external signal,
 * or a JVM that fails to start, ends with a status chosen by the JVM and the platform instead,
 * which may coincide with one of these codes. The same holds when the JVM itself fails while
 * exiting, for example when its class metadata space is exhausted: the run then ends with status
 * 1, possibly without any report. A status of 1 without a report is therefore not a negative
 * answer; consumers take the verdict from the report.
 */
public enum ExitCode {

    /**
     * Success: for {@code check}, every selected check holds; for {@code compose}, the composed
     * model was written; for {@code replay}, every replayed certificate was confirmed.
     */
    SUCCESS(0, "every selected check holds, the model was composed, or every certificate was confirmed"),

    /** A negative answer: some check fails ({@code check}) or some certificate is rejected ({@code replay}). */
    NEGATIVE(1, "some check fails, or some certificate is rejected"),

    /** Some check has no verdict in the semantics it requests ({@code check} only). */
    NO_VERDICT(2, "some check has no verdict in the requested semantics"),

    /** A resource limit on states, memory or time ended a check or the whole run. */
    RESOURCE_LIMIT(3, "a resource limit (states, memory or time) ended a check or the run"),

    /**
     * An input was rejected: a file could not be read, contains a syntax or static error, or asks
     * for something outside the supported fragment, or a selection names nothing in the inputs.
     */
    INPUT_REJECTED(4, "an input was rejected: unreadable, ill-formed, or not supported"),

    /**
     * A usage error: the command line is wrong, as found from the arguments and file metadata
     * alone, before any input is read and before anything is created or removed.
     */
    USAGE_ERROR(5, "usage error in the command line"),

    /**
     * The tool could not do what was asked: an internal error, a failure to write the output, or a
     * command or feature that this build does not implement.
     */
    TOOL_ERROR(6, "internal error, output failure, or a request this build does not implement");

    private final int code;
    private final String description;

    ExitCode(int code, String description) {
        this.code = code;
        this.description = description;
    }

    /**
     * Returns the numeric process exit status of this code.
     *
     * @return the exit status, between 0 and 6
     */
    public int code() {
        return code;
    }

    /**
     * Returns a one-line description of this code, as printed by {@code ctphi --help}.
     *
     * @return the description, without a trailing period
     */
    public String description() {
        return description;
    }
}
