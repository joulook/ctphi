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
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes a report as lines of text. Each line starts with a fixed label; every free text that
 * comes from the inputs or the run, such as a path, an id or a message, is written as a quoted
 * literal as {@link JsonWriter#writeString} describes, so that a line can be split into its fields
 * without ambiguity. Numbers (model sizes, positions, lag bounds, budgets, measurement values),
 * the tool's identifiers and status words, diagnostic codes and measurement names are written
 * unquoted: their characters are restricted, so none of them contains a separator.
 *
 * <p>A line is written piece by piece, and a literal is escaped as it is written, through a buffer
 * of {@value JsonWriter#SCRATCH} characters; a text written unquoted, such as a diagnostic code or a
 * measurement name, goes through the same buffer. No line and no string is copied whole. The only
 * value converted to text whole is a natural number that may exceed 64 bits, a lag bound or a
 * budget, whose decimal digits need memory in proportion to their number.
 */
final class TextReportWriter extends ReportWriter {

    private final Writer out;
    private final char[] scratch = new char[JsonWriter.SCRATCH];
    private ModelFacts model;

    /**
     * Creates the writer.
     *
     * @param out where the lines go
     */
    TextReportWriter(Writer out) {
        this.out = out;
    }

    @Override
    void body(Report report) throws IOException {
        model = report.model();
        line("CTPHI-REPORT " + Report.SCHEMA + " " + report.kind().id());
        out.write("tool:       ctphi ");
        quoted(report.toolVersion());
        end();
        for (InputFile input : report.inputs()) {
            out.write("input:      ");
            quoted(input.path());
            out.write(" " + input.kind().id() + " " + (input.sha256() == null ? "none" : input.sha256()));
            end();
        }
        for (Diagnostic diagnostic : report.diagnostics()) {
            out.write("diagnostic: " + diagnostic.severity().name().toLowerCase(Locale.ROOT) + " ");
            plain(diagnostic.code());
            out.write(' ');
            if (diagnostic.file() == null) {
                out.write('-');
            } else {
                quoted(diagnostic.file());
                if (diagnostic.line() > 0) {
                    out.write(":" + diagnostic.line());
                    if (diagnostic.column() > 0) {
                        out.write(":" + diagnostic.column());
                    }
                }
            }
            out.write(' ');
            quoted(diagnostic.message());
            end();
        }
        line("inputs:     " + (report.inputsAccepted() ? "accepted" : "not accepted"));
        RunStop stop = report.stop();
        line("stop:       " + (stop == null ? "none" : status(stop.status(), stop.limit())));
        out.write("model:      ");
        model(model);
        end();
        for (CheckRecord check : report.checks()) {
            check(check);
        }
        for (CertificateRecord certificate : report.certificates()) {
            certificate(certificate);
        }
    }

    @Override
    void tail(boolean interrupted, ExitCode exit) throws IOException {
        line("status: interrupted=" + (interrupted ? "yes" : "no") + " exit=" + (exit == null ? "none" : exit.code()));
        line("END " + Report.SCHEMA);
    }

    private void model(ModelFacts model) throws IOException {
        if (model == null) {
            out.write("none (not built)");
            return;
        }
        out.write(model.kind().id() + " ");
        quoted(model.name());
        if (model.kind() == ModelFacts.Kind.NETWORK) {
            out.write(", components");
            for (String component : model.components()) {
                out.write(' ');
                quoted(component);
            }
            out.write(", composed graph:");
        } else {
            out.write(',');
        }
        out.write(" states " + model.states() + ", edges " + model.edges());
        if (model.invalidInit()) {
            out.write(", INVALID_INIT");
        }
        if (model.closed() != null) {
            out.write(", closed: " + (model.closed() ? "yes" : "no"));
        }
    }

    private void check(CheckRecord check) throws IOException {
        out.write("CTPHI-CHECK ");
        quoted(check.id());
        if (check instanceof UnevaluatedCheck unevaluated) {
            out.write(" not evaluated");
            end();
            line("  status:     " + status(unevaluated.status(), unevaluated.limit()));
            return;
        }
        out.write(" on ");
        quoted(model.name());
        end();
        if (check instanceof StartedCheck started) {
            line("  semantics:  " + started.semantics().text());
            line("  status:     " + status(started.status(), started.limit()) + ", started, no verdict");
            caveats(started.caveats(), List.of());
            stats(started.stats());
            return;
        }
        CompletedCheck completed = (CompletedCheck) check;
        line("  semantics:  " + completed.semantics().text());
        out.write("  property:   ");
        quoted(completed.property());
        out.write("; reading: system-level Boolean combination");
        end();
        for (Compiled.Job job : completed.compiled().jobs()) {
            out.write("  compiled:   job ");
            quoted(job.job());
            out.write(' ');
            quoted(job.description());
            end();
        }
        for (Compiled.Pair pair : completed.compiled().pairs()) {
            out.write("  compiled:   pair ");
            quoted(pair.first());
            out.write(' ');
            quoted(pair.second());
            out.write(", lag bound " + JsonReportWriter.lagBound(pair.lagBound()) + ", budget ");
            if (pair.budget() == null) {
                out.write("none");
            } else {
                out.write(pair.budget() + ", budget sufficient: " + (pair.budgetSufficient() ? "yes" : "no"));
            }
            end();
        }
        line("  verdict:    " + completed.verdict().name());
        DenseResult dense = completed.dense();
        switch (dense.status()) {
            case HOLDS, FAILS -> {
                out.write("  dense:      " + dense.status().name() + " (");
                guarantees(dense.basis());
                out.write(')');
                end();
            }
            case NONE -> {
                out.write("  dense:      no dense verdict: ");
                quoted(dense.text());
                end();
            }
            case NOT_REQUESTED -> {
                // The line appears only when dense time was asked for.
            }
        }
        out.write("  basis:      ");
        guarantees(completed.basis());
        end();
        caveats(completed.caveats(), completed.prechecks());
        for (Precheck precheck : completed.prechecks()) {
            out.write("  precheck:   ");
            quoted(precheck.job());
            out.write(' ');
            quoted(precheck.event());
            out.write(" " + precheck.result().id());
            end();
        }
        if (!completed.unknownReasons().isEmpty()) {
            out.write("  unknown-reason: ");
            String separator = "";
            for (UnknownReason reason : completed.unknownReasons()) {
                out.write(separator + reason.id());
                separator = "; ";
                if (reason instanceof UnknownReason.Budget budget) {
                    out.write(" pairs");
                    for (UnknownReason.EventPair pair : budget.pairs()) {
                        out.write(" (");
                        quoted(List.of(pair.first(), pair.second()));
                        out.write(')');
                    }
                    out.write(" clauses ");
                    quoted(budget.clauses());
                } else {
                    out.write(' ');
                    quoted(((UnknownReason.DistinctTimestamps) reason).events());
                }
            }
            end();
        }
        Boolean certified = completed.certified();
        line("  evidence:   " + (certified == null ? "not applicable" : certified ? "certified" : "not certified"));
        for (ClauseResult clause : completed.clauses()) {
            out.write("  explanation: clause ");
            quoted(clause.job());
            out.write(" " + clause.value().id());
            if (clause.decides()) {
                out.write(", decides");
            }
            if (clause.certificate() == null) {
                out.write(", uncertified");
            } else {
                out.write(", certificate ");
                quoted(clause.certificate());
                out.write(", confirmed by the independent checker, evidence ");
                guarantees(clause.evidence());
            }
            end();
        }
        stats(completed.stats());
    }

    private void certificate(CertificateRecord certificate) throws IOException {
        out.write("CTPHI-REPLAY ");
        quoted(certificate.file());
        out.write(" " + certificate.sha256() + " check ");
        quoted(certificate.check());
        out.write(" job ");
        quoted(certificate.job());
        end();
        switch (certificate.outcome()) {
            case CONFIRMED -> line("  outcome:    CONFIRMED");
            case REJECTED -> {
                out.write("  outcome:    REJECTED (");
                quoted(certificate.reason());
                out.write(')');
                end();
            }
            case LIMIT -> line("  status:     " + status(OperationalStatus.LIMIT, certificate.limit()) + ", "
                    + (certificate.started() ? "started" : "not started"));
            case INTERRUPTED ->
                    line("  status:     INTERRUPTED, " + (certificate.started() ? "started" : "not started"));
        }
    }

    private static String status(OperationalStatus status, LimitExceeded.Kind limit) {
        return status == OperationalStatus.LIMIT
                ? "LIMIT (" + limit.name().toLowerCase(Locale.ROOT) + ")" : "INTERRUPTED";
    }

    /**
     * Writes {@code caveats:    none}, or one line per caveat with its identifier, its events if it
     * has any, each followed by the result of its precheck if the prechecks are given, and its plain
     * description. Given prechecks are about the events of the one caveat that has events, in order.
     */
    private void caveats(List<Caveat> caveats, List<Precheck> prechecks) throws IOException {
        if (caveats.isEmpty()) {
            line("  caveats:    none");
            return;
        }
        for (Caveat caveat : caveats) {
            out.write("  caveat:     " + caveat.id().id());
            List<String> events = caveat.events();
            for (int i = 0; i < events.size(); i++) {
                out.write(' ');
                quoted(events.get(i));
                if (!prechecks.isEmpty()) {
                    out.write(" " + prechecks.get(i).result().id());
                }
            }
            out.write(": ");
            quoted(caveat.id().description());
            end();
        }
    }

    /** Writes {@code none}, or the identifiers, each marked {@code (pending)} when it is pending. */
    private void guarantees(List<Guarantee> guarantees) throws IOException {
        if (guarantees.isEmpty()) {
            out.write("none");
            return;
        }
        String separator = "";
        for (Guarantee guarantee : guarantees) {
            out.write(separator + guarantee.id() + (guarantee.pending() ? " (pending)" : ""));
            separator = ", ";
        }
    }

    private void stats(Stats stats) throws IOException {
        out.write("  stats:      ");
        if (stats.values().isEmpty()) {
            out.write("none");
        }
        String separator = "";
        for (Map.Entry<String, Long> entry : stats.values().entrySet()) {
            out.write(separator);
            plain(entry.getKey());
            out.write("=" + entry.getValue().longValue());
            separator = ", ";
        }
        end();
    }

    /** Writes {@code text} as it is, through the buffer, without a copy of the whole text. */
    private void plain(String text) throws IOException {
        for (int at = 0; at < text.length(); at += scratch.length) {
            int end = Math.min(text.length(), at + scratch.length);
            text.getChars(at, end, scratch, 0);
            out.write(scratch, 0, end - at);
        }
    }

    /** Writes the texts as literals separated by single spaces. */
    private void quoted(List<String> texts) throws IOException {
        String separator = "";
        for (String text : texts) {
            out.write(separator);
            quoted(text);
            separator = " ";
        }
    }

    private void quoted(String text) throws IOException {
        JsonWriter.writeString(out, text, scratch);
    }

    /** Writes a line whose text is fixed or bounded in size. */
    private void line(String text) throws IOException {
        out.write(text);
        end();
    }

    private void end() throws IOException {
        out.write('\n');
    }
}
