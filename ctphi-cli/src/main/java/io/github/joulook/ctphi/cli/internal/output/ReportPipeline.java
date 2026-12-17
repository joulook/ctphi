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
import io.github.joulook.ctphi.cli.internal.Diagnostics;
import io.github.joulook.ctphi.cli.internal.report.ExitRule;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The run of a report command from its start to its end, shared by every report command; each
 * command supplies its running phase as a {@link RunBody}.
 *
 * <p>The steps are: the start's validation of the output paths, then, for a report file, the
 * start's preparation, which creates the temporary file and then removes an existing report file;
 * then
 * the running phase, which begins with a poll of the budget; then the finalisation of the report
 * body; then the commit, which takes the snapshot of the interrupt flag, writes the status fields
 * and the end-of-report marker, and publishes the file or flushes standard output. A failure to
 * write the output, and any failure other than a resource limit or an interrupt, abort the run:
 * the temporary file is deleted and nothing new is published. The exit code is computed from the
 * report body alone ({@link ExitRule}). What the running phase reserved of the budget is released
 * when the run ends, whichever way.
 *
 * <p>Only an available command reaches this pipeline. A command that this build does not implement
 * is refused by the dispatcher after the same validation ({@link StartValidation}) and before any
 * preparation, so validation always precedes the availability decision, which precedes preparation.
 */
public final class ReportPipeline {

    private ReportPipeline() {
    }

    /**
     * Runs a report command.
     *
     * @param spec what the command produces and where it goes
     * @param body the running phase
     * @return the exit code of the run, or empty if the published report says that the run was
     *     interrupted, which has no exit code of its own
     * @throws NullPointerException if {@code spec} or {@code body} is null
     */
    public static OptionalInt run(OutputSpec spec, RunBody body) {
        if (spec == null) {
            throw new NullPointerException("spec");
        }
        if (body == null) {
            throw new NullPointerException("body");
        }
        PrintStream err = spec.standardError();
        Optional<StartValidation.Refusal> refusal = validate(spec);
        if (refusal.isPresent()) {
            message(err, refusal.get().message());
            return OptionalInt.of(refusal.get().code().code());
        }
        Delivery delivery;
        if (spec.output() == null) {
            delivery = new StandardOutput(spec.standardOutput());
        } else {
            Publisher publisher;
            try {
                publisher = Publisher.prepare(spec.output(), spec.files());
            } catch (Publisher.UnconfirmedCreation e) {
                message(err, cause(e.getCause(), true) + "; no report published");
                for (String step : e.cleanup()) {
                    message(err, step);
                }
                return OptionalInt.of(ExitCode.TOOL_ERROR.code());
            } catch (Throwable e) {
                message(err, cause(e, true) + "; no report published");
                return OptionalInt.of(ExitCode.TOOL_ERROR.code());
            }
            try {
                publisher.removeExisting();
            } catch (Throwable e) {
                abort(err, publisher, e, false);
                return OptionalInt.of(ExitCode.TOOL_ERROR.code());
            }
            delivery = publisher;
        }
        ReportFinaliser finaliser = null;
        RunContext context = null;
        try {
            Budget budget = spec.control().budget();
            context = new RunContext(spec.kind(), spec.toolVersion(), spec.inputs(), budget);
            RuntimeException ended = null;
            try {
                budget.poll();
                body.run(context);
            } catch (LimitExceeded | Interrupted e) {
                ended = e;
            }
            if (ended instanceof Interrupted && !budget.isInterrupted()) {
                throw new IllegalStateException("an interrupt was raised while the interrupt flag is clear");
            }
            Report report = context.report(ended);
            ExitCode exit = ExitRule.of(report);
            finaliser = new ReportFinaliser(spec.format(), delivery, spec.control());
            finaliser.finalise(report);
            boolean interrupted = finaliser.commit(exit);
            return interrupted ? OptionalInt.empty() : OptionalInt.of(exit.code());
        } catch (Throwable failure) {
            abort(err, delivery, failure, finaliser != null && finaliser.finalBytesHanded());
            return OptionalInt.of(ExitCode.TOOL_ERROR.code());
        } finally {
            if (context != null) {
                context.release();
            }
        }
    }

    private static Optional<StartValidation.Refusal> validate(OutputSpec spec) {
        List<Path> inputs = new ArrayList<>();
        List<Path> certificates = new ArrayList<>();
        try {
            for (InputFile input : spec.inputs()) {
                inputs.add(Path.of(input.path()));
                if (input.kind() == InputKind.CTC) {
                    certificates.add(inputs.get(inputs.size() - 1));
                }
            }
        } catch (InvalidPathException e) {
            return Optional.of(new StartValidation.Refusal(ExitCode.USAGE_ERROR,
                    "not a valid path: " + Diagnostics.quotePath(e.getInput())));
        }
        return StartValidation.validate(inputs, certificates, spec.output(), spec.evidence());
    }

    /**
     * Withdraws what can be withdrawn and says on standard error why no report was published or
     * delivered, then each cleanup step that failed, naming any temporary file that was left. On
     * standard output the receiver may hold a complete report only if the write of the report's last
     * bytes had begun ({@code mayBeComplete}); the message then says that delivery could not be
     * confirmed.
     */
    private static void abort(PrintStream err, Delivery delivery, Throwable failure, boolean mayBeComplete) {
        try {
            List<String> cleanup = delivery.abort();
            String cause = cause(failure, delivery.isFile());
            String outcome;
            if (delivery.isFile()) {
                outcome = "no report published";
            } else if (mayBeComplete) {
                outcome = "delivery of the report could not be confirmed";
            } else {
                outcome = "no complete report was delivered";
            }
            message(err, cause + "; " + outcome);
            for (String step : cleanup) {
                message(err, step);
            }
        } catch (Throwable ignored) {
            // The exit code reports the failure; nothing more can be done.
        }
    }

    /**
     * Describes a failure: an output failure by its own message, an I/O error, whose message may name
     * a file and so is never shortened, or another failure.
     */
    private static String cause(Throwable failure, boolean toFile) {
        if (failure instanceof OutputFailure) {
            return Diagnostics.messageOf(failure);
        }
        if (failure instanceof IOException) {
            return "I/O error" + (toFile ? "" : " on standard output") + ": "
                    + Diagnostics.describe(failure);
        }
        return "internal error: " + failure.getClass().getName() + ": "
                + Diagnostics.quote(Diagnostics.messageOf(failure));
    }

    private static void message(PrintStream err, String text) {
        err.print("ctphi: " + text + "\n");
        err.flush();
    }
}
