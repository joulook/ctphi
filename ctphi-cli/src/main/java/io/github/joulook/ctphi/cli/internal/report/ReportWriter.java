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

package io.github.joulook.ctphi.cli.internal.report;

import io.github.joulook.ctphi.cli.api.ExitCode;
import java.io.IOException;
import java.io.Writer;

/**
 * Writes one report in one format, in two steps: the body, then the status fields and the
 * end-of-report marker. Both formats write ASCII only.
 *
 * <p>A writer is used once, by one thread: {@link #writeBody} once, then {@link #writeTail} once.
 * It neither flushes nor closes the underlying writer.
 */
public abstract sealed class ReportWriter permits JsonReportWriter, TextReportWriter {

    private boolean bodyWritten;
    private boolean tailWritten;

    /** Creates a writer; only the two formats of this package extend this class. */
    ReportWriter() {
    }

    /**
     * Returns a writer of the given format onto {@code out}.
     *
     * @param format the format
     * @param out where the report goes
     * @return the writer
     * @throws NullPointerException if {@code format} or {@code out} is null
     */
    public static ReportWriter of(ReportFormat format, Writer out) {
        Args.nonNull(format, "format");
        Args.nonNull(out, "out");
        return format == ReportFormat.JSON ? new JsonReportWriter(out) : new TextReportWriter(out);
    }

    /**
     * Writes the body of {@code report}: everything before the status fields.
     *
     * @param report the report body
     * @throws NullPointerException if {@code report} is null
     * @throws IllegalStateException if the body was already written
     * @throws IOException if the underlying writer fails
     */
    public final void writeBody(Report report) throws IOException {
        Args.nonNull(report, "report");
        if (bodyWritten) {
            throw new IllegalStateException("the body was already written");
        }
        bodyWritten = true;
        body(report);
    }

    /**
     * Writes the status fields and the end-of-report marker.
     *
     * @param interrupted whether the run was interrupted, as the snapshot taken at commit says
     * @param exit the run's exit code; {@code null} exactly when {@code interrupted} is true
     * @throws IllegalStateException if the body was not written yet, or the tail already was
     * @throws IllegalArgumentException if {@code exit} is null exactly when {@code interrupted} is false
     * @throws IOException if the underlying writer fails
     */
    public final void writeTail(boolean interrupted, ExitCode exit) throws IOException {
        if (!bodyWritten || tailWritten) {
            throw new IllegalStateException("the tail follows the body, once");
        }
        if ((exit == null) != interrupted) {
            throw new IllegalArgumentException("an interrupted run has no exit code, and every other run has one");
        }
        tailWritten = true;
        tail(interrupted, exit);
    }

    /**
     * Writes the body in this format.
     *
     * @param report the report body
     * @throws IOException if the underlying writer fails
     */
    abstract void body(Report report) throws IOException;

    /**
     * Writes the tail in this format.
     *
     * @param interrupted whether the run was interrupted
     * @param exit the exit code, or null when interrupted
     * @throws IOException if the underlying writer fails
     */
    abstract void tail(boolean interrupted, ExitCode exit) throws IOException;
}
