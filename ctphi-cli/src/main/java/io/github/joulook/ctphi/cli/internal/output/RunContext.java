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

import io.github.joulook.ctphi.cli.internal.report.Args;
import io.github.joulook.ctphi.cli.internal.report.Caveat;
import io.github.joulook.ctphi.cli.internal.report.CertificateRecord;
import io.github.joulook.ctphi.cli.internal.report.CheckRecord;
import io.github.joulook.ctphi.cli.internal.report.ClauseResult;
import io.github.joulook.ctphi.cli.internal.report.Compiled;
import io.github.joulook.ctphi.cli.internal.report.CompletedCheck;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.ModelFacts;
import io.github.joulook.ctphi.cli.internal.report.OperationalStatus;
import io.github.joulook.ctphi.cli.internal.report.Precheck;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.RunStop;
import io.github.joulook.ctphi.cli.internal.report.Semantics;
import io.github.joulook.ctphi.cli.internal.report.StartedCheck;
import io.github.joulook.ctphi.cli.internal.report.UnevaluatedCheck;
import io.github.joulook.ctphi.cli.internal.report.UnknownReason;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What the running phase of a report command has done so far, recorded by its {@link RunBody} in
 * this order: the digests and diagnostics of the inputs; then either the rejection of the inputs,
 * or their acceptance with the selected checks or certificates; then the built model; then one
 * evaluation per selected check or certificate, in selection order.
 *
 * <p>Each evaluation starts with a poll of the budget. If that poll raises, the evaluation has not
 * started. If the evaluation itself exceeds the state or memory limit, its record says so and the
 * run goes on with the next one. A time limit or an interrupt, and a limit of any kind outside an
 * evaluation, end the running phase; the report then states this stop. Calls out of this order
 * throw {@link IllegalStateException}, which ends the run as an internal error.
 *
 * <p>Memory: the context holds one {@link Reservation} of the run's budget for everything it
 * retains, each amount an estimate of {@value #OBJECT_BYTES} bytes per object,
 * {@value #CHAR_BYTES} bytes per character of its texts, and one byte per 8 bits of a number of
 * arbitrary precision, such as a lag bound or a budget. The digest of an input, a diagnostic, the
 * facts of the model, the caveats and measurements of a check in progress, and a completed record,
 * with every text, measurement name and number it holds, are reserved when they are recorded; a
 * measurement name of the record is counted again even when the evaluation recorded it through its
 * measurements. At acceptance, {@value #ITEM_BYTES} bytes are reserved for
 * each selected check or certificate, besides its texts: enough for the one record that ends it
 * when the run stops, and for the copies and the set by which the report is checked, so that
 * finishing the report never needs the budget again. Loops over the selection and over the
 * contents of a record count their work on a meter of the budget, which polls. Each method that
 * reserves throws {@link LimitExceeded} of kind {@link LimitExceeded.Kind#MEMORY} before it records
 * anything when the memory limit would be exceeded; one that loops may also throw the time limit or
 * {@link Interrupted}. The texts of the inputs, which come from the command line, are not counted.
 * The pipeline releases the reservation when the run ends.
 *
 * <p>Order of the diagnostics: the report lists them by the position of their input on the
 * command line, then by line, column, code and message, texts compared by code point; diagnostics
 * without a file follow, in the order recorded. The context sorts them itself, in the running
 * phase: {@link #reject}, {@link #acceptChecks} and {@link #acceptCertificates} first count the
 * work of the sort on a new meter, which polls once, in one {@link Budget.Meter#add} of
 * {@code D * ceil(log2 D) + D} units for {@code D} diagnostics, none for at most one, which may throw the time limit or {@link Interrupted} and then leaves the
 * list as it was, and then sort it with a stable sort that neither polls nor reserves. If the
 * running phase ends before that, {@link #report} sorts the diagnostics recorded so far in the same
 * way, without counting. The storage of the sort, {@value #SORT_SLOT_BYTES} bytes per diagnostic, is
 * reserved when each diagnostic is recorded.
 *
 * <p>Used by the run's main thread only.
 */
public final class RunContext {

    /** The bytes counted for each object the context retains. */
    static final long OBJECT_BYTES = 64;

    /** The bytes counted for each character of a retained text. */
    static final long CHAR_BYTES = 2;

    /** The bytes reserved at acceptance for each selected check or certificate, besides its texts. */
    static final long ITEM_BYTES = 256;

    /** The bytes reserved with each diagnostic for its slot in the storage of the sort. */
    static final long SORT_SLOT_BYTES = 8;

    /** The evaluation of one check. */
    @FunctionalInterface
    public interface CheckEvaluation {

        /**
         * Evaluates the check.
         *
         * @param measurements where the evaluation records its measurements as it goes
         * @return the completed record, with the id, semantics and caveats the evaluation was
         *     started with
         */
        CompletedCheck evaluate(Measurements measurements);
    }

    /** The replay of one certificate. */
    @FunctionalInterface
    public interface CertificateEvaluation {

        /**
         * Replays the certificate.
         *
         * @return empty if the certificate is confirmed, otherwise the reason for its rejection
         */
        Optional<String> replay();
    }

    /**
     * A certificate selected for replay, as read from its file.
     *
     * @param file the path of the certificate as given on the command line
     * @param sha256 the digest of the certificate's bytes
     * @param check the check id the certificate records
     * @param job the job id the certificate records
     */
    public record CertificateRef(String file, String sha256, String check, String job) {

        /**
         * Checks the components.
         *
         * @param file the path of the certificate as given on the command line
         * @param sha256 the digest of the certificate's bytes
         * @param check the check id the certificate records
         * @param job the job id the certificate records
         * @throws NullPointerException if a component is null
         */
        public CertificateRef {
            Args.nonNull(file, "file");
            Args.nonNull(sha256, "sha256");
            Args.nonNull(check, "check");
            Args.nonNull(job, "job");
        }
    }

    private enum Phase { READING, REJECTED, ACCEPTED, BUILT }

    private final Report.Kind kind;
    private final String toolVersion;
    private final Budget budget;
    private final Reservation reservation;
    private final List<InputFile> inputs;
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    /** The position of each input path on the command line, from 0. */
    private final Map<String, Integer> inputOrder = new HashMap<>();
    /** Whether the diagnostics recorded so far are in the order of the report. */
    private boolean sorted = true;
    private Phase phase = Phase.READING;
    private List<String> selectedChecks = List.of();
    private List<CertificateRef> selectedCertificates = List.of();
    private ModelFacts model;
    private final List<CheckRecord> checks = new ArrayList<>();
    private final List<CertificateRecord> certificates = new ArrayList<>();
    /** The check or certificate whose evaluation has started and not ended, or null. */
    private Object inProgress;
    private Semantics inProgressSemantics;
    private List<Caveat> inProgressCaveats;
    private Measurements inProgressMeasurements;

    /**
     * Creates the context of one run, with an empty reservation of {@code budget}.
     *
     * @param kind the kind of report
     * @param toolVersion the version of ctphi
     * @param inputs the inputs, without digests
     * @param budget the run's budget
     */
    RunContext(Report.Kind kind, String toolVersion, List<InputFile> inputs, Budget budget) {
        this.kind = kind;
        this.toolVersion = toolVersion;
        this.inputs = new ArrayList<>(inputs);
        for (int index = inputs.size() - 1; index >= 0; index--) {
            inputOrder.put(inputs.get(index).path(), index);
        }
        this.budget = budget;
        this.reservation = budget.reserve(0);
    }

    /**
     * Returns the run's budget, which every loop of the body polls.
     *
     * @return the budget
     */
    public Budget budget() {
        return budget;
    }

    /**
     * Records the digest of an input whose complete bytes were read.
     *
     * @param index the input's position on the command line, from 0
     * @param sha256 the digest, 64 lower-case hexadecimal digits
     * @throws NullPointerException if {@code sha256} is null
     * @throws IllegalStateException if the inputs were already accepted or rejected
     * @throws IndexOutOfBoundsException if there is no such input
     * @throws IllegalArgumentException if {@code sha256} is not a digest
     * @throws LimitExceeded if the memory limit would be exceeded
     */
    public void inputRead(int index, String sha256) {
        Args.nonNull(sha256, "sha256");
        requirePhase(Phase.READING);
        InputFile read = inputs.get(index).withSha256(sha256);
        reservation.add(OBJECT_BYTES + text(sha256));
        inputs.set(index, read);
    }

    /**
     * Records a diagnostic about the inputs, reserving {@link #diagnosticBytes} for it.
     *
     * @param diagnostic the diagnostic
     * @throws NullPointerException if {@code diagnostic} is null
     * @throws IllegalStateException if the inputs were already accepted or rejected
     * @throws LimitExceeded if the memory limit would be exceeded; nothing is then recorded
     */
    public void diagnostic(Diagnostic diagnostic) {
        Args.nonNull(diagnostic, "diagnostic");
        requirePhase(Phase.READING);
        reservation.add(diagnosticBytes(diagnostic));
        diagnostics.add(diagnostic);
        sorted = false;
    }

    /**
     * Returns the bytes that {@link #diagnostic} reserves for one diagnostic: {@value #OBJECT_BYTES}
     * for the object, the bytes of the text of its code, of its message and, when it names one, of
     * its file, each {@value #OBJECT_BYTES} plus {@value #CHAR_BYTES} per character, and
     * {@value #SORT_SLOT_BYTES} for its slot in the sort.
     *
     * @param diagnostic the diagnostic
     * @return the bytes
     * @throws NullPointerException if {@code diagnostic} is null
     */
    public static long diagnosticBytes(Diagnostic diagnostic) {
        Args.nonNull(diagnostic, "diagnostic");
        return OBJECT_BYTES + text(diagnostic.code()) + text(diagnostic.message())
                + (diagnostic.file() == null ? 0 : text(diagnostic.file())) + SORT_SLOT_BYTES;
    }

    /**
     * Rejects the inputs; the body then returns. The report states the diagnostics and no record,
     * and the exit code follows from the error diagnostics.
     *
     * @throws IllegalStateException if the inputs were already accepted or rejected, or no error
     *     diagnostic was recorded
     * @throws LimitExceeded if the time limit is reached while the sort's work is counted
     * @throws Interrupted if the run is interrupted
     */
    public void reject() {
        requirePhase(Phase.READING);
        if (!hasError()) {
            throw new IllegalStateException("a rejection states its error");
        }
        chargeAndSort();
        phase = Phase.REJECTED;
    }

    /**
     * Accepts the inputs of a {@code check} run, with the selected checks.
     *
     * @param selected the ids of the selected checks, in property-file order
     * @throws NullPointerException if {@code selected} or an id is null
     * @throws IllegalStateException if this is not a {@code check} run, the inputs were already
     *     accepted or rejected, an error diagnostic was recorded, or an input was not read
     *     completely
     * @throws IllegalArgumentException if an id repeats
     * @throws LimitExceeded if the memory limit would be exceeded, or the time limit is reached
     * @throws Interrupted if the run is interrupted
     */
    public void acceptChecks(List<String> selected) {
        List<String> copy = Args.copy(selected, "selected");
        requireKind(Report.Kind.CHECK);
        requireAcceptable();
        chargeAndSort();
        Budget.Meter meter = budget.meter();
        Set<String> ids = new HashSet<>();
        long bytes = 0;
        for (String id : copy) {
            meter.tick();
            if (!ids.add(id)) {
                throw new IllegalArgumentException("a check is selected once");
            }
            bytes += ITEM_BYTES + text(id);
        }
        reservation.add(bytes);
        selectedChecks = copy;
        phase = Phase.ACCEPTED;
    }

    /**
     * Accepts the inputs of a {@code replay} run, with the selected certificates.
     *
     * @param selected the certificates to replay, in command-line order
     * @throws NullPointerException if {@code selected} or an element is null
     * @throws IllegalStateException if this is not a {@code replay} run, the inputs were already
     *     accepted or rejected, an error diagnostic was recorded, or an input was not read
     *     completely
     * @throws LimitExceeded if the memory limit would be exceeded, or the time limit is reached
     * @throws Interrupted if the run is interrupted
     */
    public void acceptCertificates(List<CertificateRef> selected) {
        List<CertificateRef> copy = Args.copy(selected, "selected");
        requireKind(Report.Kind.REPLAY);
        requireAcceptable();
        chargeAndSort();
        Budget.Meter meter = budget.meter();
        long bytes = 0;
        for (CertificateRef certificate : copy) {
            meter.tick();
            bytes += ITEM_BYTES + text(certificate.file()) + text(certificate.sha256()) + text(certificate.check())
                    + text(certificate.job());
        }
        reservation.add(bytes);
        selectedCertificates = copy;
        phase = Phase.ACCEPTED;
    }

    /**
     * Records the completely built model.
     *
     * @param facts the facts of the model
     * @throws NullPointerException if {@code facts} is null
     * @throws IllegalStateException if the inputs were not accepted, or a model was already recorded
     * @throws LimitExceeded if the memory limit would be exceeded, or the time limit is reached
     * @throws Interrupted if the run is interrupted
     */
    public void modelBuilt(ModelFacts facts) {
        Args.nonNull(facts, "facts");
        requirePhase(Phase.ACCEPTED);
        Budget.Meter meter = budget.meter();
        long bytes = OBJECT_BYTES + text(facts.name());
        for (String component : facts.components()) {
            meter.tick();
            bytes += text(component);
        }
        reservation.add(bytes);
        model = facts;
        phase = Phase.BUILT;
    }

    /**
     * Evaluates the next selected check: polls the budget, then runs the evaluation and records
     * its result. A state or memory limit inside the evaluation, or while its result is recorded,
     * gives a started-but-incomplete record and returns normally.
     *
     * @param id the check id, which must be the next selected one
     * @param semantics the semantics of the check
     * @param caveats the caveats of the check
     * @param evaluation the evaluation
     * @throws NullPointerException if an argument or a caveat is null
     * @throws IllegalStateException if the model was not built, {@code id} is not the next selected
     *     check, or the record returned does not match the check
     * @throws LimitExceeded of kind time if the time limit is reached, at the starting poll or
     *     later, or of kind memory if the memory limit is reached while the caveats are recorded
     * @throws Interrupted if the run is interrupted
     */
    public void runCheck(String id, Semantics semantics, List<Caveat> caveats, CheckEvaluation evaluation) {
        Args.nonNull(id, "id");
        Args.nonNull(semantics, "semantics");
        List<Caveat> caveatList = Args.copy(caveats, "caveats");
        Args.nonNull(evaluation, "evaluation");
        requirePhase(Phase.BUILT);
        if (checks.size() == selectedChecks.size() || !selectedChecks.get(checks.size()).equals(id)) {
            throw new IllegalStateException("checks are evaluated once each, in selection order");
        }
        Budget.Meter meter = budget.meter();
        reservation.add(caveatBytes(caveatList, meter));
        start(id, semantics, caveatList);
        CompletedCheck result;
        try {
            result = evaluation.evaluate(inProgressMeasurements);
            if (!result.id().equals(id) || result.semantics() != semantics
                    || !result.caveats().equals(caveatList)) {
                throw new IllegalStateException("the record does not match the check that was started");
            }
            reservation.add(recordBytes(result, meter));
        } catch (LimitExceeded e) {
            if (e.kind() == LimitExceeded.Kind.TIME) {
                throw e;
            }
            checks.add(new StartedCheck(id, OperationalStatus.LIMIT, e.kind(), semantics, caveatList,
                    inProgressMeasurements.snapshot()));
            inProgress = null;
            return;
        }
        checks.add(result);
        inProgress = null;
    }

    /**
     * Replays the next selected certificate: polls the budget, then runs the replay and records its
     * outcome. A state or memory limit inside the replay, or while its outcome is recorded, gives an
     * operational record and returns normally.
     *
     * @param certificate the certificate, which must be the next selected one
     * @param evaluation the replay
     * @throws NullPointerException if an argument is null
     * @throws IllegalStateException if the model was not built, or {@code certificate} is not the
     *     next selected one
     * @throws LimitExceeded of kind time if the time limit is reached, at the starting poll or
     *     later
     * @throws Interrupted if the run is interrupted
     */
    public void replay(CertificateRef certificate, CertificateEvaluation evaluation) {
        Args.nonNull(certificate, "certificate");
        Args.nonNull(evaluation, "evaluation");
        requirePhase(Phase.BUILT);
        if (certificates.size() == selectedCertificates.size()
                || !selectedCertificates.get(certificates.size()).equals(certificate)) {
            throw new IllegalStateException("certificates are replayed once each, in selection order");
        }
        budget.poll();
        start(certificate, null, null);
        Optional<String> rejected;
        try {
            rejected = evaluation.replay();
            if (rejected.isPresent()) {
                reservation.add(text(rejected.get()));
            }
        } catch (LimitExceeded e) {
            if (e.kind() == LimitExceeded.Kind.TIME) {
                throw e;
            }
            certificates.add(operational(certificate, OperationalStatus.LIMIT, e.kind(), true));
            inProgress = null;
            return;
        }
        certificates.add(new CertificateRecord(certificate.file(), certificate.sha256(), certificate.check(),
                certificate.job(), rejected.isPresent() ? CertificateRecord.Outcome.REJECTED
                        : CertificateRecord.Outcome.CONFIRMED, rejected.orElse(null), null, null));
        inProgress = null;
    }

    /**
     * Returns the report body after the running phase ended, and checks that it ended in one of the
     * three allowed ways. It neither polls nor reserves: the records it adds were reserved at
     * acceptance, and the storage for sorting diagnostics not sorted yet as each was recorded. A limit or interrupt that came inside an evaluation is stated by that evaluation's
     * record; one that came outside every evaluation is stated as the report's stop.
     *
     * @param ended the limit or interrupt that ended the running phase, or null if the body returned
     * @return the report body
     * @throws IllegalStateException if the body returned before rejecting the inputs or evaluating
     *     every selected check or certificate
     */
    Report report(RuntimeException ended) {
        sortDiagnostics();
        OperationalStatus status = null;
        LimitExceeded.Kind limit = null;
        if (ended instanceof LimitExceeded exceeded) {
            status = OperationalStatus.LIMIT;
            limit = exceeded.kind();
        } else if (ended instanceof Interrupted) {
            status = OperationalStatus.INTERRUPTED;
        }
        boolean inside = inProgress != null && status != null;
        if (status == null) {
            boolean done = phase == Phase.REJECTED || phase == Phase.BUILT
                    && checks.size() == selectedChecks.size() && certificates.size() == selectedCertificates.size();
            if (!done) {
                throw new IllegalStateException("the running phase returned before it was done");
            }
        } else if (phase == Phase.ACCEPTED || phase == Phase.BUILT) {
            if (inProgress instanceof String id) {
                checks.add(new StartedCheck(id, status, limit, inProgressSemantics, inProgressCaveats,
                        inProgressMeasurements.snapshot()));
            } else if (inProgress instanceof CertificateRef certificate) {
                certificates.add(operational(certificate, status, limit, true));
            }
            inProgress = null;
            for (int i = checks.size(); i < selectedChecks.size(); i++) {
                checks.add(new UnevaluatedCheck(selectedChecks.get(i), status, limit));
            }
            for (int i = certificates.size(); i < selectedCertificates.size(); i++) {
                certificates.add(operational(selectedCertificates.get(i), status, limit, false));
            }
        }
        RunStop stop = status == null || inside ? null : new RunStop(status, limit);
        boolean accepted = phase == Phase.ACCEPTED || phase == Phase.BUILT;
        return new Report(kind, toolVersion, inputs, diagnostics, accepted, model, checks, certificates, stop);
    }

    /** Gives back everything the context reserved; called once, when the run ends. */
    void release() {
        reservation.close();
    }

    private void start(Object what, Semantics semantics, List<Caveat> caveats) {
        inProgress = what;
        inProgressSemantics = semantics;
        inProgressCaveats = caveats;
        inProgressMeasurements = new Measurements(reservation);
    }

    private static CertificateRecord operational(CertificateRef certificate, OperationalStatus status,
            LimitExceeded.Kind limit, boolean started) {
        return new CertificateRecord(certificate.file(), certificate.sha256(), certificate.check(), certificate.job(),
                status == OperationalStatus.LIMIT ? CertificateRecord.Outcome.LIMIT
                        : CertificateRecord.Outcome.INTERRUPTED, null, started, limit);
    }

    /**
     * Returns the bytes counted for a retained text.
     *
     * @param text the text
     * @return {@value #OBJECT_BYTES} and {@value #CHAR_BYTES} per character
     */
    static long text(String text) {
        return OBJECT_BYTES + CHAR_BYTES * text.length();
    }

    private static long caveatBytes(List<Caveat> caveats, Budget.Meter meter) {
        long bytes = OBJECT_BYTES;
        for (Caveat caveat : caveats) {
            meter.tick();
            bytes += OBJECT_BYTES + strings(caveat.events(), meter);
        }
        return bytes;
    }

    /** The bytes counted for a completed record, besides its caveats, which were counted at its start. */
    private static long recordBytes(CompletedCheck record, Budget.Meter meter) {
        long bytes = OBJECT_BYTES + text(record.property());
        for (Compiled.Job job : record.compiled().jobs()) {
            meter.tick();
            bytes += OBJECT_BYTES + text(job.job()) + text(job.description());
        }
        for (Compiled.Pair pair : record.compiled().pairs()) {
            meter.tick();
            bytes += OBJECT_BYTES + text(pair.first()) + text(pair.second());
            if (pair.lagBound().isFinite() && !pair.lagBound().fitsLong()) {
                bytes += number(pair.lagBound().bigIntegerValue());
            }
            if (pair.budget() != null) {
                bytes += number(pair.budget());
            }
        }
        if (record.dense().text() != null) {
            bytes += text(record.dense().text());
        }
        for (UnknownReason reason : record.unknownReasons()) {
            bytes += OBJECT_BYTES;
            if (reason instanceof UnknownReason.Budget budget) {
                bytes += strings(budget.clauses(), meter);
                for (UnknownReason.EventPair pair : budget.pairs()) {
                    meter.tick();
                    bytes += OBJECT_BYTES + text(pair.first()) + text(pair.second());
                }
            } else {
                bytes += strings(((UnknownReason.DistinctTimestamps) reason).events(), meter);
            }
        }
        for (Precheck precheck : record.prechecks()) {
            meter.tick();
            bytes += OBJECT_BYTES + text(precheck.job()) + text(precheck.event());
        }
        for (ClauseResult clause : record.clauses()) {
            meter.tick();
            bytes += OBJECT_BYTES + (clause.certificate() == null ? 0 : text(clause.certificate()));
        }
        bytes += OBJECT_BYTES * (record.basis().size() + record.dense().basis().size());
        for (String name : record.stats().values().keySet()) {
            meter.tick();
            bytes += OBJECT_BYTES + text(name);
        }
        return bytes;
    }

    /** The bytes counted for a retained number of arbitrary precision: an object and its magnitude. */
    private static long number(BigInteger value) {
        return OBJECT_BYTES + value.bitLength() / 8 + 1;
    }

    private static long strings(List<String> texts, Budget.Meter meter) {
        long bytes = 0;
        for (String text : texts) {
            meter.tick();
            bytes += text(text);
        }
        return bytes;
    }

    /**
     * Counts the work of sorting the diagnostics on a new meter of the budget, in one batch, and
     * then sorts them. If the count throws, the list is unchanged.
     */
    private void chargeAndSort() {
        budget.meter().add(sortUnits(diagnostics.size()));
        sortDiagnostics();
    }

    /**
     * Returns the units counted for sorting {@code count} diagnostics: 0 for at most one, otherwise
     * {@code count * ceil(log2 count) + count}. The count is one poll, not a bound on the time of
     * the sort.
     *
     * @param count the number of diagnostics
     * @return the units
     */
    static long sortUnits(long count) {
        if (count <= 1) {
            return 0;
        }
        return count * (64 - Long.numberOfLeadingZeros(count - 1)) + count;
    }

    /**
     * Returns a copy of the diagnostics recorded so far, in their present order: as recorded
     * until the inputs are accepted or rejected, in report order after that. It shows when the
     * sort takes place; the report itself does not depend on it. A test hook: no run calls it, and
     * its copy is not accounted.
     *
     * @return the diagnostics
     */
    List<Diagnostic> recordedDiagnostics() {
        return List.copyOf(diagnostics);
    }

    /** Sorts the diagnostics into the order of the report: stable, with no poll and no reservation. */
    private void sortDiagnostics() {
        if (!sorted) {
            diagnostics.sort(this::compare);
            sorted = true;
        }
    }

    /** Compares two diagnostics in the order of the report; diagnostics without a file are equal. */
    private int compare(Diagnostic left, Diagnostic right) {
        if (left.file() == null || right.file() == null) {
            return Boolean.compare(left.file() == null, right.file() == null);
        }
        int order = Integer.compare(inputOrder.getOrDefault(left.file(), inputs.size()),
                inputOrder.getOrDefault(right.file(), inputs.size()));
        if (order == 0) {
            order = compareCodePoints(left.file(), right.file());
        }
        if (order == 0) {
            order = Integer.compare(left.line(), right.line());
        }
        if (order == 0) {
            order = Integer.compare(left.column(), right.column());
        }
        if (order == 0) {
            order = compareCodePoints(left.code(), right.code());
        }
        return order != 0 ? order : compareCodePoints(left.message(), right.message());
    }

    /**
     * Compares two texts by their code points, which for texts outside the basic multilingual
     * plane differs from {@link String#compareTo}.
     *
     * @param left a text
     * @param right a text
     * @return the comparison
     */
    static int compareCodePoints(String left, String right) {
        int i = 0;
        int j = 0;
        while (i < left.length() && j < right.length()) {
            int a = left.codePointAt(i);
            int b = right.codePointAt(j);
            if (a != b) {
                return Integer.compare(a, b);
            }
            i += Character.charCount(a);
            j += Character.charCount(b);
        }
        return Boolean.compare(i < left.length(), j < right.length());
    }

    private boolean hasError() {
        return diagnostics.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
    }

    /** Checks that the inputs may be accepted: still being read, without error, each read completely. */
    private void requireAcceptable() {
        requirePhase(Phase.READING);
        if (hasError()) {
            throw new IllegalStateException("inputs with an error diagnostic are not accepted");
        }
        if (inputs.stream().anyMatch(input -> input.sha256() == null)) {
            throw new IllegalStateException("inputs are accepted only once each was read completely");
        }
    }

    private void requirePhase(Phase expected) {
        if (phase != expected) {
            throw new IllegalStateException("not allowed after " + phase.name().toLowerCase(Locale.ROOT));
        }
    }

    private void requireKind(Report.Kind expected) {
        if (kind != expected) {
            throw new IllegalStateException("not allowed in a " + kind.id() + " run");
        }
    }
}
