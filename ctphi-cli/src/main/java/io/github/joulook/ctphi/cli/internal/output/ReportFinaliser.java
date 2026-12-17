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

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import io.github.joulook.ctphi.cli.internal.report.ReportWriter;
import java.io.IOException;

/**
 * Finalises and commits one report: writes its body, then enters the commit step, which fixes
 * whether the run was interrupted, and writes the status fields and the end-of-report marker from
 * that snapshot, then hands the last bytes to the delivery and completes it. Neither step polls
 * the budget or allocates through it.
 *
 * <p>Used once, by the run's main thread: {@link #finalise}, then {@link #commit}.
 */
public final class ReportFinaliser {

    private final Delivery delivery;
    private final RunControl control;
    private final AsciiWriter writer;
    private final ReportWriter reportWriter;
    private boolean finalBytesHanded;

    /**
     * Creates the finaliser of a report in {@code format} onto {@code delivery}.
     *
     * @param format the report format
     * @param delivery where the report goes
     * @param control the run's flags
     */
    ReportFinaliser(ReportFormat format, Delivery delivery, RunControl control) {
        this.delivery = delivery;
        this.control = control;
        this.writer = new AsciiWriter(delivery.stream());
        this.reportWriter = ReportWriter.of(format, writer);
    }

    /**
     * Writes the body of the report.
     *
     * @param body the report body
     * @throws IOException if writing fails
     */
    void finalise(Report body) throws IOException {
        reportWriter.writeBody(body);
    }

    /**
     * Enters the commit step and writes the tail from its snapshot: whether the run was interrupted,
     * then the exit code, which is none for an interrupted run, then the end-of-report marker. Then
     * completes the delivery.
     *
     * @param exit the run's exit code, which the report states unless the run was interrupted
     * @return the snapshot: whether the run was interrupted
     * @throws IOException if writing or completing the delivery fails
     */
    boolean commit(ExitCode exit) throws IOException {
        boolean interrupted = control.enterCommit();
        reportWriter.writeTail(interrupted, interrupted ? null : exit);
        finalBytesHanded = true;
        writer.flushBuffer();
        delivery.complete();
        return interrupted;
    }

    /**
     * Returns whether the write that hands the last bytes of the report to the delivery has begun.
     * Until then the receiver cannot hold a complete report; afterwards it may, even if that write
     * or the completion of the delivery fails.
     *
     * @return true once the last bytes were handed to the delivery's stream
     */
    boolean finalBytesHanded() {
        return finalBytesHanded;
    }
}
