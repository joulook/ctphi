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
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes a report as one JSON document, with its members in the order of the schema. Strings are
 * escaped as they are written (see {@link JsonWriter}); the only value converted to text whole is
 * a natural number that may exceed 64 bits, a lag bound or a budget, whose decimal digits need
 * memory in proportion to their number.
 */
final class JsonReportWriter extends ReportWriter {

    private final Writer out;
    private final JsonWriter json;

    /**
     * Creates the writer.
     *
     * @param out where the document goes
     */
    JsonReportWriter(Writer out) {
        this.out = out;
        this.json = new JsonWriter(out);
    }

    @Override
    void body(Report report) throws IOException {
        json.beginObject();
        json.name("schema").value(Report.SCHEMA);
        json.name("tool").beginObject().name("name").value("ctphi").name("version").value(report.toolVersion())
                .endObject();
        json.name("command").value(report.kind().id());
        json.name("inputs").beginArray();
        for (InputFile input : report.inputs()) {
            json.beginObject().name("path").value(input.path()).name("kind").value(input.kind().id())
                    .name("sha256").value(input.sha256()).endObject();
        }
        json.endArray();
        json.name("diagnostics").beginArray();
        for (Diagnostic diagnostic : report.diagnostics()) {
            json.beginObject();
            json.name("severity").value(diagnostic.severity().name().toLowerCase(Locale.ROOT));
            json.name("code").value(diagnostic.code());
            json.name("file").value(diagnostic.file());
            json.name("line");
            positive(diagnostic.line());
            json.name("column");
            positive(diagnostic.column());
            json.name("message").value(diagnostic.message());
            json.endObject();
        }
        json.endArray();
        json.name("inputsAccepted").value(report.inputsAccepted());
        json.name("model");
        model(report.model());
        json.name("stop");
        if (report.stop() == null) {
            json.nullValue();
        } else {
            json.beginObject().name("status").value(report.stop().status().name()).name("limit");
            limit(report.stop().limit());
            json.endObject();
        }
        if (report.kind() == Report.Kind.CHECK) {
            json.name("checks").beginArray();
            for (CheckRecord check : report.checks()) {
                check(check);
            }
        } else {
            json.name("certificates").beginArray();
            for (CertificateRecord certificate : report.certificates()) {
                certificate(certificate);
            }
        }
        json.endArray();
    }

    @Override
    void tail(boolean interrupted, ExitCode exit) throws IOException {
        json.name("interrupted").value(interrupted);
        json.name("exit");
        if (exit == null) {
            json.nullValue();
        } else {
            json.value(exit.code());
        }
        json.name("end").value(Report.SCHEMA);
        json.endObject();
        out.write('\n');
    }

    private void positive(int value) throws IOException {
        if (value == 0) {
            json.nullValue();
        } else {
            json.value(value);
        }
    }

    private void model(ModelFacts model) throws IOException {
        if (model == null) {
            json.nullValue();
            return;
        }
        json.beginObject();
        json.name("name").value(model.name());
        json.name("kind").value(model.kind().id());
        json.name("states").value(model.states());
        json.name("edges").value(model.edges());
        json.name("closed").value(model.closed());
        json.name("invalidInit").value(model.invalidInit());
        json.name("components");
        strings(model.components());
        json.endObject();
    }

    private void check(CheckRecord check) throws IOException {
        json.beginObject();
        json.name("id").value(check.id());
        if (check instanceof UnevaluatedCheck unevaluated) {
            json.name("evaluated").value(false);
            json.name("status").value(unevaluated.status().name());
            json.name("limit");
            limit(unevaluated.limit());
        } else if (check instanceof StartedCheck started) {
            json.name("evaluated").value(true);
            json.name("complete").value(false);
            json.name("status").value(started.status().name());
            json.name("limit");
            limit(started.limit());
            json.name("semantics").value(started.semantics().id());
            json.name("caveats");
            caveats(started.caveats());
            json.name("stats");
            stats(started.stats());
        } else {
            completed((CompletedCheck) check);
        }
        json.endObject();
    }

    private void completed(CompletedCheck check) throws IOException {
        json.name("evaluated").value(true);
        json.name("complete").value(true);
        json.name("status").value(check.verdict().name());
        json.name("semantics").value(check.semantics().id());
        json.name("property").value(check.property());
        json.name("compiled").beginObject();
        json.name("jobs").beginArray();
        for (Compiled.Job job : check.compiled().jobs()) {
            json.beginObject().name("job").value(job.job()).name("description").value(job.description()).endObject();
        }
        json.endArray();
        json.name("pairs").beginArray();
        for (Compiled.Pair pair : check.compiled().pairs()) {
            json.beginObject();
            json.name("events");
            strings(List.of(pair.first(), pair.second()));
            json.name("lagBound").value(lagBound(pair.lagBound()));
            json.name("budget").value(pair.budget() == null ? null : pair.budget().toString());
            json.name("budgetSufficient").value(pair.budgetSufficient());
            json.endObject();
        }
        json.endArray();
        json.endObject();
        json.name("dense").beginObject();
        json.name("status").value(check.dense().status().name());
        json.name("text").value(check.dense().text());
        json.name("basis");
        guarantees(check.dense().basis());
        json.endObject();
        json.name("unknownReason");
        if (check.unknownReasons().isEmpty()) {
            json.nullValue();
        } else {
            json.beginArray();
            for (UnknownReason reason : check.unknownReasons()) {
                json.beginObject().name("reason").value(reason.id());
                if (reason instanceof UnknownReason.Budget budget) {
                    json.name("pairs").beginArray();
                    for (UnknownReason.EventPair pair : budget.pairs()) {
                        strings(List.of(pair.first(), pair.second()));
                    }
                    json.endArray();
                    json.name("clauses");
                    strings(budget.clauses());
                } else {
                    json.name("events");
                    strings(((UnknownReason.DistinctTimestamps) reason).events());
                }
                json.endObject();
            }
            json.endArray();
        }
        json.name("limit").nullValue();
        json.name("basis");
        guarantees(check.basis());
        json.name("pending");
        guarantees(check.pending());
        json.name("caveats");
        caveats(check.caveats());
        json.name("prechecks").beginArray();
        for (Precheck precheck : check.prechecks()) {
            json.beginObject().name("job").value(precheck.job()).name("event").value(precheck.event())
                    .name("result").value(precheck.result().id()).endObject();
        }
        json.endArray();
        json.name("clauses").beginArray();
        for (ClauseResult clause : check.clauses()) {
            json.beginObject();
            json.name("job").value(clause.job());
            json.name("value").value(clause.value().id());
            json.name("decides").value(clause.decides());
            json.name("certificate").value(clause.certificate());
            json.name("checker").value(clause.certificate() == null ? null : "CONFIRMED");
            json.name("evidence");
            guarantees(clause.evidence());
            json.endObject();
        }
        json.endArray();
        json.name("certified").value(check.certified());
        json.name("stats");
        stats(check.stats());
    }

    private void certificate(CertificateRecord certificate) throws IOException {
        json.beginObject();
        json.name("file").value(certificate.file());
        json.name("sha256").value(certificate.sha256());
        json.name("check").value(certificate.check());
        json.name("job").value(certificate.job());
        json.name("outcome").value(certificate.outcome().name());
        if (certificate.reason() != null) {
            json.name("reason").value(certificate.reason());
        }
        if (certificate.operational()) {
            json.name("started").value(certificate.started());
            json.name("limit");
            limit(certificate.limit());
        }
        json.endObject();
    }

    private void limit(LimitExceeded.Kind kind) throws IOException {
        json.value(kind == null ? null : kind.name().toLowerCase(Locale.ROOT));
    }

    private void caveats(List<Caveat> caveats) throws IOException {
        json.beginArray();
        for (Caveat caveat : caveats) {
            json.beginObject().name("id").value(caveat.id().id()).name("events");
            strings(caveat.events());
            json.endObject();
        }
        json.endArray();
    }

    private void stats(Stats stats) throws IOException {
        json.beginObject();
        for (Map.Entry<String, Long> entry : stats.values().entrySet()) {
            json.name(entry.getKey()).value(entry.getValue().longValue());
        }
        json.endObject();
    }

    private void guarantees(List<Guarantee> guarantees) throws IOException {
        json.beginArray();
        for (Guarantee guarantee : guarantees) {
            json.value(guarantee.id());
        }
        json.endArray();
    }

    private void strings(List<String> strings) throws IOException {
        json.beginArray();
        for (String string : strings) {
            json.value(string);
        }
        json.endArray();
    }

    /**
     * Returns a lag bound as a report states it: its decimal digits, or {@code infinite}.
     *
     * @param bound a natural number or positive infinity
     * @return the text
     */
    static String lagBound(Ext bound) {
        return bound.isPosInf() ? "infinite" : bound.bigIntegerValue().toString();
    }
}
