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

import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The body of a report: everything a report states except its status fields, which are fixed only
 * when the report is committed.
 *
 * <p>The record enforces the rules that need no outside knowledge:
 *
 * <ul>
 *   <li>a {@code check} report has check records and a {@code replay} report certificate records;
 *   <li>the inputs are those the command takes, in order: one or more model files, all
 *       {@code .tg} or all {@code .ctm}, then one property file, then for {@code replay} one or
 *       more certificates, whose paths are distinct, and for {@code check} none;
 *   <li>while the inputs are not accepted there is no model and no record, and there is an error
 *       diagnostic or a stop, which is why they were not accepted;
 *   <li>once they are accepted there is no error diagnostic, and every input has its digest;
 *   <li>without a model, every record is a check that was not evaluated or a certificate whose
 *       replay had not started, and a stop ended the run;
 *   <li>an unfinished record is one of three kinds: one that a states or memory limit ended
 *       inside its own evaluation, after which the run went on; one that a time limit or an
 *       interrupt ended inside its evaluation, which ended the run, so there is no stop and every
 *       later record is one that was not evaluated or not started and states that record's status
 *       and limit; and one that was not evaluated or not started, without such a record before
 *       it, which states the stop's status and limit, as every later record does;
 *   <li>so the stop is stated exactly when a limit or an interrupt ended the running phase outside
 *       a started evaluation;
 *   <li>a check appears at most once;
 *   <li>the certificate records name certificate inputs, each with that input's digest, each
 *       input at most once, in command-line order;
 *   <li>every evaluated check of a run with a {@code .tg} input states the caveat
 *       {@link Guarantee#TG_NOT_KRONOS_PRODUCT}; and every completed check on a model with no valid
 *       initial state rests on {@link Guarantee#INVALID_INITIALISATION_CONVENTION}.
 * </ul>
 *
 * <p>That the records are exactly the selected checks or certificates, in order, is the caller's
 * duty.
 *
 * @param kind the kind of report
 * @param toolVersion the version of ctphi that wrote it
 * @param inputs every input file of the run, in command-line order
 * @param diagnostics the diagnostics about the inputs
 * @param inputsAccepted whether every input was completely read and statically checked without
 *     rejection
 * @param model the facts of the completely built model, or {@code null} when it was not built
 * @param checks the check records of a {@code check} report; empty for {@code replay}
 * @param certificates the certificate records of a {@code replay} report; empty for {@code check}
 * @param stop the limit or interrupt that ended the running phase outside a started evaluation,
 *     or {@code null} if none did
 */
public record Report(Kind kind, String toolVersion, List<InputFile> inputs, List<Diagnostic> diagnostics,
        boolean inputsAccepted, ModelFacts model, List<CheckRecord> checks, List<CertificateRecord> certificates,
        RunStop stop) {

    /** The schema identifier, which is also the end-of-report marker. */
    public static final String SCHEMA = "ctphi-report-1";

    /** The kinds of report. */
    public enum Kind {
        /** The report of {@code ctphi check}. */
        CHECK("check"),
        /** The report of {@code ctphi replay}. */
        REPLAY("replay");

        private final String id;

        Kind(String id) {
            this.id = id;
        }

        /**
         * Returns the name of the command that writes this kind of report.
         *
         * @return {@code check} or {@code replay}
         */
        public String id() {
            return id;
        }
    }

    /**
     * Checks the components and copies the lists.
     *
     * @param kind the kind of report
     * @param toolVersion the version of ctphi that wrote it
     * @param inputs every input file of the run, in command-line order
     * @param diagnostics the diagnostics about the inputs
     * @param inputsAccepted whether every input was completely read and statically checked without
     *     rejection
     * @param model the facts of the completely built model, or {@code null} when it was not built
     * @param checks the check records of a {@code check} report; empty for {@code replay}
     * @param certificates the certificate records of a {@code replay} report; empty for {@code
     *     check}
     * @param stop the limit or interrupt that ended the running phase outside a started
     *     evaluation, or {@code null} if none did
     * @throws NullPointerException if a component other than {@code model} and {@code stop} is
     *     null, or a list holds a null element
     * @throws IllegalArgumentException if a rule above is broken
     */
    public Report {
        Args.nonNull(kind, "kind");
        Args.nonNull(toolVersion, "toolVersion");
        inputs = Args.copy(inputs, "inputs");
        diagnostics = Args.copy(diagnostics, "diagnostics");
        checks = Args.copy(checks, "checks");
        certificates = Args.copy(certificates, "certificates");
        if (kind == Kind.CHECK ? !certificates.isEmpty() : !checks.isEmpty()) {
            throw new IllegalArgumentException("a " + kind.id() + " report has only its own kind of record");
        }
        requireInputKinds(kind, inputs);
        boolean error = diagnostics.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
        if (!inputsAccepted) {
            if (model != null || !checks.isEmpty() || !certificates.isEmpty()) {
                throw new IllegalArgumentException("no model and no record before the inputs are accepted");
            }
            if (!error && stop == null) {
                throw new IllegalArgumentException("inputs that are not accepted have an error, or a stop");
            }
        } else {
            if (error) {
                throw new IllegalArgumentException("accepted inputs have no error diagnostic");
            }
            if (inputs.stream().anyMatch(input -> input.sha256() == null)) {
                throw new IllegalArgumentException("accepted inputs were read completely and have digests");
            }
            if (model == null && stop == null) {
                throw new IllegalArgumentException("a run with accepted inputs and no model was stopped");
            }
        }
        boolean tgInput = inputs.stream().anyMatch(input -> input.kind() == InputKind.TG);
        Set<String> ids = new HashSet<>();
        Ending ending = new Ending(stop);
        for (CheckRecord check : checks) {
            if (!ids.add(check.id())) {
                throw new IllegalArgumentException("a check appears twice");
            }
            if (model == null && !(check instanceof UnevaluatedCheck)) {
                throw new IllegalArgumentException("without a model no check is evaluated");
            }
            if (check instanceof UnevaluatedCheck unevaluated) {
                ending.notStarted(unevaluated.status(), unevaluated.limit());
            } else {
                ending.started();
                if (check instanceof StartedCheck started && !insideLimit(started.status(), started.limit())) {
                    ending.endedInside(started.status(), started.limit());
                }
            }
            List<Caveat> caveats = check instanceof CompletedCheck completed ? completed.caveats()
                    : check instanceof StartedCheck started ? started.caveats() : null;
            if (caveats != null && tgInput
                    && caveats.stream().noneMatch(caveat -> caveat.id() == Guarantee.TG_NOT_KRONOS_PRODUCT)) {
                throw new IllegalArgumentException("a check on .tg input states the caveat tg-not-kronos-product");
            }
            if (check instanceof CompletedCheck completed && model.invalidInit()
                    && !completed.basis().contains(Guarantee.INVALID_INITIALISATION_CONVENTION)) {
                throw new IllegalArgumentException("a verdict on a model without a valid initial state rests on "
                        + "invalid-initialisation-convention");
            }
        }
        List<InputFile> certificateInputs = inputs.stream().filter(input -> input.kind() == InputKind.CTC).toList();
        int at = 0;
        for (CertificateRecord certificate : certificates) {
            while (at < certificateInputs.size() && !(certificateInputs.get(at).path().equals(certificate.file())
                    && certificate.sha256().equals(certificateInputs.get(at).sha256()))) {
                at++;
            }
            if (at == certificateInputs.size()) {
                throw new IllegalArgumentException("the certificate records name certificate inputs with their "
                        + "digests, each input at most once, in command-line order");
            }
            at++;
            boolean unstarted = Boolean.FALSE.equals(certificate.started());
            if (model == null && !unstarted) {
                throw new IllegalArgumentException("without a model no replay starts");
            }
            if (unstarted) {
                ending.notStarted(status(certificate), certificate.limit());
            } else {
                ending.started();
                if (certificate.operational() && !insideLimit(status(certificate), certificate.limit())) {
                    ending.endedInside(status(certificate), certificate.limit());
                }
            }
        }
    }

    /**
     * Follows how the running phase ended along the records: a stop outside any evaluation, or an
     * evaluation that a time limit or an interrupt ended; after either, no evaluation starts, and
     * the records not started state that ending.
     */
    private static final class Ending {
        private final RunStop stop;
        private OperationalStatus status;
        private LimitExceeded.Kind limit;
        private boolean known;
        private boolean over;

        Ending(RunStop stop) {
            this.stop = stop;
            if (stop != null) {
                status = stop.status();
                limit = stop.limit();
                known = true;
            }
        }

        void started() {
            if (over) {
                throw new IllegalArgumentException("after the run ended no evaluation starts");
            }
        }

        void endedInside(OperationalStatus status, LimitExceeded.Kind limit) {
            if (stop != null) {
                throw new IllegalArgumentException("a run that ended inside an evaluation states no stop");
            }
            this.status = status;
            this.limit = limit;
            known = true;
            over = true;
        }

        void notStarted(OperationalStatus status, LimitExceeded.Kind limit) {
            if (!known || this.status != status || this.limit != limit) {
                throw new IllegalArgumentException("a record not started states how the run ended");
            }
            over = true;
        }
    }

    private static void requireInputKinds(Kind kind, List<InputFile> inputs) {
        int models = 0;
        while (models < inputs.size() && (inputs.get(models).kind() == InputKind.TG
                || inputs.get(models).kind() == InputKind.CTM)) {
            if (inputs.get(models).kind() != inputs.get(0).kind()) {
                throw new IllegalArgumentException("the model files are all .tg or all .ctm files");
            }
            models++;
        }
        if (models == 0 || models == inputs.size() || inputs.get(models).kind() != InputKind.CTP) {
            throw new IllegalArgumentException("a report's inputs are model files, then one property file");
        }
        for (int i = models + 1; i < inputs.size(); i++) {
            if (inputs.get(i).kind() != InputKind.CTC) {
                throw new IllegalArgumentException("only certificates follow the property file");
            }
        }
        if ((kind == Kind.CHECK) != (models + 1 == inputs.size())) {
            throw new IllegalArgumentException("a replay report has certificates as inputs, and a check report none");
        }
        Args.distinct(inputs.subList(models + 1, inputs.size()).stream().map(InputFile::path).toList(),
                "the paths of the certificate inputs");
    }

    /**
     * Whether an evaluation that ended with {@code status} and {@code limit} ended by a limit of its
     * own, a states or memory limit inside it, after which the run goes on.
     */
    private static boolean insideLimit(OperationalStatus status, LimitExceeded.Kind limit) {
        return status == OperationalStatus.LIMIT && limit != LimitExceeded.Kind.TIME;
    }

    private static OperationalStatus status(CertificateRecord certificate) {
        return certificate.outcome() == CertificateRecord.Outcome.LIMIT ? OperationalStatus.LIMIT
                : OperationalStatus.INTERRUPTED;
    }
}
