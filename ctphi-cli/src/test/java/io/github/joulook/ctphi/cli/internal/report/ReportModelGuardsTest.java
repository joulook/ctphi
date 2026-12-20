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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Each guard of the report model's constructors refuses an object that differs from a valid one in
 * the one respect the guard checks; the valid objects themselves are accepted.
 */
class ReportModelGuardsTest {

    private static final String DIGEST = "0".repeat(64);
    private static final LimitExceeded.Kind TIME = LimitExceeded.Kind.TIME;
    private static final LimitExceeded.Kind STATES = LimitExceeded.Kind.STATES;
    private static final OperationalStatus LIMIT = OperationalStatus.LIMIT;
    private static final OperationalStatus INTERRUPTED = OperationalStatus.INTERRUPTED;

    private static void npe(String message, Executable construction) {
        assertEquals(message, assertThrows(NullPointerException.class, construction).getMessage());
    }

    private static void iae(Executable construction) {
        assertThrows(IllegalArgumentException.class, construction);
    }

    /** Returns a list of the elements, which may be null. */
    @SafeVarargs
    private static <T> List<T> withNull(T... elements) {
        List<T> list = new ArrayList<>();
        for (T element : elements) {
            list.add(element);
        }
        return list;
    }

    // ------------------------------------------------------------------ parts

    @Test
    void inputFileGuards() {
        new InputFile("m.ctm", InputKind.CTM, DIGEST);
        npe("path", () -> new InputFile(null, InputKind.CTM, null));
        npe("kind", () -> new InputFile("m.ctm", null, null));
        iae(() -> new InputFile("", InputKind.CTM, null));
        iae(() -> new InputFile("m.ctm", InputKind.CTM, DIGEST.toUpperCase().replace('0', 'A')));
        iae(() -> new InputFile("m.ctm", InputKind.CTM, "0".repeat(63)));
        npe("digest", () -> new InputFile("m.ctm", InputKind.CTM, null).withSha256(null));
    }

    @Test
    void modelFactsGuards() {
        new ModelFacts("n", ModelFacts.Kind.NETWORK, 1, 1, true, false, List.of("a"));
        new ModelFacts("d", ModelFacts.Kind.DTG, 0, 0, null, true, List.of());
        npe("name", () -> new ModelFacts(null, ModelFacts.Kind.DTG, 0, 0, null, false, List.of()));
        npe("kind", () -> new ModelFacts("d", null, 0, 0, null, false, List.of()));
        npe("components", () -> new ModelFacts("d", ModelFacts.Kind.DTG, 0, 0, null, false, null));
        npe("components[1]", () -> new ModelFacts("n", ModelFacts.Kind.NETWORK, 0, 0, true, false,
                withNull("a", null)));
        iae(() -> new ModelFacts("d", ModelFacts.Kind.DTG, -1, 0, null, false, List.of()));
        iae(() -> new ModelFacts("d", ModelFacts.Kind.DTG, 0, -1, null, false, List.of()));
        iae(() -> new ModelFacts("d", ModelFacts.Kind.DTG, 0, 0, true, false, List.of()));
        iae(() -> new ModelFacts("n", ModelFacts.Kind.NETWORK, 0, 0, null, false, List.of("a")));
        iae(() -> new ModelFacts("n", ModelFacts.Kind.NETWORK, 0, 0, true, false, List.of()));
        iae(() -> new ModelFacts("d", ModelFacts.Kind.RDTG, 0, 0, null, false, List.of("a")));
    }

    @Test
    void caveatStatsReasonAndStopGuards() {
        new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED, List.of("e"));
        npe("id", () -> new Caveat(null, List.of()));
        npe("events", () -> new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, null));
        iae(() -> new Caveat(Guarantee.SD_OBSERVER_EXACT, List.of()));
        iae(() -> new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED, List.of()));
        iae(() -> new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED, List.of("e", "e")));
        iae(() -> new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of("e")));
        new Stats(Map.of("states", 0L));
        npe("values", () -> new Stats(null));
        iae(() -> new Stats(Map.of("States", 1L)));
        iae(() -> new Stats(Map.of("states", -1L)));
        new UnknownReason.Budget(List.of(ab()), List.of("j"));
        npe("pairs", () -> new UnknownReason.Budget(null, List.of("j")));
        npe("clauses", () -> new UnknownReason.Budget(List.of(ab()), null));
        npe("clauses[0]", () -> new UnknownReason.Budget(List.of(ab()), withNull((String) null)));
        npe("first", () -> new UnknownReason.EventPair(null, "b"));
        iae(() -> new UnknownReason.Budget(List.of(), List.of("j")));
        iae(() -> new UnknownReason.Budget(List.of(ab()), List.of()));
        iae(() -> new UnknownReason.Budget(List.of(ab(), ab()), List.of("j")));
        iae(() -> new UnknownReason.Budget(List.of(ab()), List.of("j", "j")));
        new UnknownReason.DistinctTimestamps(List.of("e"));
        npe("events", () -> new UnknownReason.DistinctTimestamps(null));
        iae(() -> new UnknownReason.DistinctTimestamps(List.of()));
        iae(() -> new UnknownReason.DistinctTimestamps(List.of("e", "e")));
        new Precheck("p", "e", Precheck.Result.PASSED);
        npe("job", () -> new Precheck(null, "e", Precheck.Result.PASSED));
        npe("event", () -> new Precheck("p", null, Precheck.Result.PASSED));
        npe("result", () -> new Precheck("p", "e", null));
        new RunStop(LIMIT, TIME);
        new RunStop(INTERRUPTED, null);
        npe("status", () -> new RunStop(null, null));
        iae(() -> new RunStop(LIMIT, null));
        iae(() -> new RunStop(INTERRUPTED, TIME));
    }

    @Test
    void compiledGuards() {
        new Compiled(List.of(job("j1"), job("j2")), List.of(pair(Ext.of(3), BigInteger.ONE, true)));
        npe("jobs", () -> new Compiled(null, List.of()));
        npe("pairs[0]", () -> new Compiled(List.of(), withNull((Compiled.Pair) null)));
        iae(() -> new Compiled(List.of(job("j1"), job("j1")), List.of()));
        npe("job", () -> new Compiled.Job(null, "d"));
        npe("description", () -> new Compiled.Job("j", null));
        npe("first", () -> new Compiled.Pair(null, "b", Ext.of(1), null, null));
        npe("second", () -> new Compiled.Pair("a", null, Ext.of(1), null, null));
        npe("lagBound", () -> new Compiled.Pair("a", "b", null, null, null));
        iae(() -> pair(Ext.NEG_INF, null, null));
        iae(() -> pair(Ext.of(-1), null, null));
        iae(() -> pair(Ext.of(1), BigInteger.valueOf(-1), false));
        iae(() -> pair(Ext.of(1), BigInteger.ONE, null));
        iae(() -> pair(Ext.of(1), null, true));
    }

    @Test
    void denseResultGuards() {
        new DenseResult(DenseResult.Status.HOLDS, null, List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT));
        new DenseResult(DenseResult.Status.NONE, "t", List.of());
        npe("status", () -> new DenseResult(null, null, List.of()));
        npe("basis", () -> new DenseResult(DenseResult.Status.NOT_REQUESTED, null, null));
        iae(() -> new DenseResult(DenseResult.Status.NONE, null, List.of()));
        iae(() -> new DenseResult(DenseResult.Status.HOLDS, "t", List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT)));
        iae(() -> new DenseResult(DenseResult.Status.HOLDS, null, List.of()));
        iae(() -> new DenseResult(DenseResult.Status.NOT_REQUESTED, null,
                List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT)));
        iae(() -> new DenseResult(DenseResult.Status.FAILS, null, List.of(Guarantee.SD_OBSERVER_EXACT)));
        iae(() -> new DenseResult(DenseResult.Status.FAILS, null, List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT,
                Guarantee.DENSE_CLOSED_NETWORK_EXACT)));
    }

    @Test
    void clauseResultGuards() {
        List<Guarantee> evidence = List.of(Guarantee.OBSERVER_COUNTEREXAMPLE_CERTIFICATE);
        new ClauseResult("j", ClauseResult.Value.FALSE, true, "c.ctc", evidence);
        new ClauseResult("j", ClauseResult.Value.FALSE, false, null, List.of());
        npe("job", () -> new ClauseResult(null, ClauseResult.Value.TRUE, true, null, List.of()));
        npe("value", () -> new ClauseResult("j", null, true, null, List.of()));
        npe("evidence", () -> new ClauseResult("j", ClauseResult.Value.TRUE, true, null, null));
        iae(() -> new ClauseResult("j", ClauseResult.Value.TRUE, true, "c.ctc", evidence));
        iae(() -> new ClauseResult("j", ClauseResult.Value.FALSE, true, null, List.of()));
        iae(() -> new ClauseResult("j", ClauseResult.Value.FALSE, true, "c.ctc", List.of()));
        iae(() -> new ClauseResult("j", ClauseResult.Value.FALSE, false, null, evidence));
        iae(() -> new ClauseResult("j", ClauseResult.Value.FALSE, true, "c.ctc", List.of(Guarantee.SD_OBSERVER_EXACT)));
        iae(() -> new ClauseResult("j", ClauseResult.Value.FALSE, true, "c.ctc",
                List.of(Guarantee.OBSERVER_COUNTEREXAMPLE_CERTIFICATE, Guarantee.OBSERVER_COUNTEREXAMPLE_CERTIFICATE)));
    }

    // ------------------------------------------------------------------ records

    @Test
    void completedCheckGuards() {
        completed(HOLDS, null, basis(), List.of(), clauses("j1"));
        npe("id", () -> new CompletedCheck(null, HOLDS, Semantics.INTEGER, "p", compiled(),
                DenseResult.NOT_REQUESTED, List.of(), basis(), List.of(), List.of(), List.of(), Stats.NONE));
        npe("unknownReasons", () -> new CompletedCheck("a", HOLDS, Semantics.INTEGER, "p", compiled(),
                DenseResult.NOT_REQUESTED, null, basis(), List.of(), List.of(), List.of(), Stats.NONE));
        npe("prechecks", () -> new CompletedCheck("a", HOLDS, Semantics.INTEGER, "p", compiled(),
                DenseResult.NOT_REQUESTED, List.of(), basis(), List.of(), null, List.of(), Stats.NONE));
        npe("caveats[0]", () -> completed(HOLDS, null, basis(), withNull((Caveat) null), List.of()));
        iae(() -> completed(UNKNOWN, null, basis(), List.of(), List.of()));
        iae(() -> completed(HOLDS, budget(), overUnknown(), List.of(), unknownClause()));
        iae(() -> completed(HOLDS, null, List.of(), List.of(), List.of()));
        iae(() -> completed(UNKNOWN, budget(), List.of(), List.of(), unknownClause()));
        iae(() -> completed(HOLDS, null, List.of(Guarantee.OBSERVER_COUNTEREXAMPLE_CERTIFICATE), List.of(),
                List.of()));
        iae(() -> completed(HOLDS, null, List.of(Guarantee.SD_OBSERVER_EXACT, Guarantee.SD_OBSERVER_EXACT), List.of(),
                List.of()));
        iae(() -> completed(HOLDS, null, basis(), List.of(tg(), tg()), List.of()));
        iae(() -> completed(HOLDS, null, List.of(Guarantee.PATTERN_FORMAL_READING), List.of(), List.of()));
        completed(HOLDS, null, List.of(Guarantee.PATTERN_FORMAL_READING),
                List.of(new Caveat(Guarantee.PATTERN_FORMAL_READING, List.of())), List.of());
        iae(() -> completed(HOLDS, null, basis(), List.of(), clauses("j9")));
        iae(() -> completed(HOLDS, null, basis(), List.of(), clauses("j1", "j1")));
    }

    /** The budget reason states exactly the clauses of value ? and compiled pairs that were too small. */
    @Test
    void budgetReasonGuards() {
        completed(UNKNOWN, budget(), basis(), List.of(), unknownClause());
        completed(HOLDS, null, overUnknown(), List.of(), unknownClause());
        iae(() -> completed(UNKNOWN, budget(), basis(), List.of(), List.of()));
        iae(() -> completed(UNKNOWN, budget(), basis(), List.of(), clauses("j1")));
        iae(() -> full(UNKNOWN, List.of(new UnknownReason.Budget(List.of(new UnknownReason.EventPair("a", "c")),
                List.of("j1"))), List.of(), List.of(), unknownClause()));
        iae(() -> full(UNKNOWN, List.of(new UnknownReason.Budget(List.of(ab()), List.of("j2"))), List.of(), List.of(),
                unknownClause()));
        iae(() -> full(UNKNOWN, List.of(budget(), budget()), List.of(), List.of(), unknownClause()));
    }

    /**
     * A check with prechecks has no dense HOLDS and does not rest on dense-closed-network-exact; a
     * decided FAILS may have a dense FAILS on another basis. An UNKNOWN check whose only member was
     * replaced by an unknown value has no clause and an empty basis.
     */
    @Test
    void prechecksRuleOutDenseHoldsAndTheClosedNetworkBasis() {
        List<Caveat> ef = List.of(timestamps("e", "f"));
        List<Precheck> eFailed = prechecks("e", false, "f", true);
        List<Precheck> passed = prechecks("e", true, "f", true);
        DenseResult fails = new DenseResult(DenseResult.Status.FAILS, null,
                List.of(Guarantee.INTEGER_FAILS_IS_DENSE_FAILS));
        withDense(FAILS, fails, overUnknown(), ef, eFailed, falseClause());
        iae(() -> withDense(HOLDS, new DenseResult(DenseResult.Status.HOLDS, null,
                List.of(Guarantee.DENSE_BOOLEAN_COMBINATION)), basis(), ef, passed, clauses("j1")));
        iae(() -> withDense(FAILS, new DenseResult(DenseResult.Status.FAILS, null,
                List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT)), overUnknown(), ef, eFailed, falseClause()));
        iae(() -> withDense(HOLDS, DenseResult.NOT_REQUESTED,
                List.of(Guarantee.SD_OBSERVER_EXACT, Guarantee.DENSE_CLOSED_NETWORK_EXACT), ef, passed,
                clauses("j1")));
        withDense(HOLDS, new DenseResult(DenseResult.Status.HOLDS, null,
                List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT)), List.of(Guarantee.DENSE_CLOSED_NETWORK_EXACT),
                List.of(), List.of(), clauses("j1"));
        full(UNKNOWN, List.of(new UnknownReason.DistinctTimestamps(List.of("e"))), ef, eFailed, List.of());
        new CompletedCheck("a", UNKNOWN, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED,
                List.of(new UnknownReason.DistinctTimestamps(List.of("e"))), List.of(), ef, eFailed, List.of(),
                Stats.NONE);
    }

    /**
     * A HOLDS or FAILS with a clause of value ? or a failed precheck rests on
     * decided-for-all-unknown-values, also with no clause at all; no other verdict does.
     */
    @Test
    void verdictsDecidedOverUnknownValuesSaySo() {
        List<Caveat> ef = List.of(timestamps("e", "f"));
        List<Precheck> eFailed = prechecks("e", false, "f", true);
        List<Guarantee> only = List.of(Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES);
        new CompletedCheck("a", HOLDS, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED, List.of(),
                only, ef, eFailed, List.of(), Stats.NONE);
        iae(() -> new CompletedCheck("a", HOLDS, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED,
                List.of(), List.of(), ef, eFailed, List.of(), Stats.NONE));
        iae(() -> completed(HOLDS, null, basis(), List.of(), unknownClause()));
        iae(() -> new CompletedCheck("a", HOLDS, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED,
                List.of(), basis(), ef, eFailed, clauses("j1"), Stats.NONE));
        iae(() -> completed(HOLDS, null, overUnknown(), List.of(), clauses("j1")));
        iae(() -> completed(UNKNOWN, budget(), overUnknown(), List.of(), unknownClause()));
        iae(() -> new CompletedCheck("a", UNKNOWN, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED,
                List.of(new UnknownReason.DistinctTimestamps(List.of("e"))), only, ef, eFailed, List.of(),
                Stats.NONE));
    }

    /**
     * Prechecks come with the caveat that lists their events; a failed one is a reason of an
     * UNKNOWN verdict, with exactly the failed events, after the budget; a decided verdict may have
     * a failed precheck and then has no reason.
     */
    @Test
    void precheckGuards() {
        List<Caveat> ef = List.of(timestamps("e", "f"));
        UnknownReason eFailed = new UnknownReason.DistinctTimestamps(List.of("e"));
        full(UNKNOWN, List.of(eFailed), ef, prechecks("e", false, "f", true), List.of());
        full(HOLDS, List.of(), ef, prechecks("e", false, "f", true), clauses("j1"));
        full(HOLDS, List.of(), ef, prechecks("e", true, "f", true), clauses("j1"));
        full(UNKNOWN, List.of(budget(), eFailed), ef, prechecks("e", false, "f", true), unknownClause());
        iae(() -> full(UNKNOWN, List.of(eFailed, budget()), ef, prechecks("e", false, "f", true), unknownClause()));
        iae(() -> full(UNKNOWN, List.of(budget()), ef, prechecks("e", false, "f", true), unknownClause()));
        iae(() -> full(UNKNOWN, List.of(eFailed), ef, prechecks("e", false, "f", true), unknownClause()));
        iae(() -> full(UNKNOWN, List.of(new UnknownReason.DistinctTimestamps(List.of("e", "f"))), ef,
                prechecks("e", false, "f", true), List.of()));
        iae(() -> full(UNKNOWN, List.of(eFailed), ef, prechecks("e", true, "f", true), List.of()));
        iae(() -> full(HOLDS, List.of(eFailed), ef, prechecks("e", false, "f", true), clauses("j1")));
        iae(() -> full(HOLDS, List.of(), List.of(), prechecks("e", true, "f", true), clauses("j1")));
        iae(() -> full(HOLDS, List.of(), ef, List.of(), clauses("j1")));
        iae(() -> full(HOLDS, List.of(), List.of(timestamps("f", "e")), prechecks("e", true, "f", true),
                clauses("j1")));
        iae(() -> full(HOLDS, List.of(), List.of(timestamps("e")), prechecks("e", true, "f", true), clauses("j1")));
        iae(() -> full(HOLDS, List.of(), List.of(timestamps("e", "e")), List.of(new Precheck("p1", "e",
                Precheck.Result.PASSED), new Precheck("p2", "e", Precheck.Result.PASSED)), clauses("j1")));
        iae(() -> full(HOLDS, List.of(), List.of(timestamps("e")), List.of(new Precheck("j1", "e",
                Precheck.Result.PASSED)), clauses("j1")));
        iae(() -> full(HOLDS, List.of(), List.of(timestamps("e")), List.of(new Precheck("p9", "e",
                Precheck.Result.PASSED)), clauses("j1")));
    }

    @Test
    void startedUnevaluatedAndCertificateGuards() {
        new StartedCheck("c", LIMIT, STATES, Semantics.INTEGER, List.of(tg()), Stats.NONE);
        new StartedCheck("c", LIMIT, STATES, Semantics.INTEGER, List.of(timestamps("e")), Stats.NONE);
        npe("id", () -> new StartedCheck(null, LIMIT, STATES, Semantics.INTEGER, List.of(), Stats.NONE));
        npe("stats", () -> new StartedCheck("c", LIMIT, STATES, Semantics.INTEGER, List.of(), null));
        iae(() -> new StartedCheck("c", LIMIT, null, Semantics.INTEGER, List.of(), Stats.NONE));
        iae(() -> new StartedCheck("c", INTERRUPTED, TIME, Semantics.INTEGER, List.of(), Stats.NONE));
        iae(() -> new StartedCheck("c", LIMIT, STATES, Semantics.INTEGER, List.of(tg(), tg()), Stats.NONE));
        new UnevaluatedCheck("c", INTERRUPTED, null);
        npe("status", () -> new UnevaluatedCheck("c", null, null));
        iae(() -> new UnevaluatedCheck("c", LIMIT, null));
        new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.REJECTED, "r", null, null);
        npe("sha256", () -> new CertificateRecord("f", null, "c", "j", CertificateRecord.Outcome.CONFIRMED, null, null,
                null));
        iae(() -> new CertificateRecord("f", "x", "c", "j", CertificateRecord.Outcome.CONFIRMED, null, null, null));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.REJECTED, null, null, null));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.CONFIRMED, "r", null, null));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.CONFIRMED, null, true, null));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.LIMIT, null, null, TIME));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.LIMIT, null, true, null));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "j", CertificateRecord.Outcome.INTERRUPTED, null, true,
                TIME));
    }

    // ------------------------------------------------------------------ the report

    /**
     * The inputs are those of the command: model files of one kind, one property file, and for
     * replay certificates; no two inputs have one path.
     */
    @Test
    void reportInputKindGuards() {
        input(Report.Kind.CHECK, "m.ctm", "p.ctp");
        input(Report.Kind.CHECK, "a.tg", "b.tg", "p.ctp");
        input(Report.Kind.REPLAY, "m.ctm", "p.ctp", "c.ctc", "d.ctc");
        iae(() -> input(Report.Kind.CHECK));
        iae(() -> input(Report.Kind.CHECK, "m.ctm"));
        iae(() -> input(Report.Kind.CHECK, "p.ctp"));
        iae(() -> input(Report.Kind.CHECK, "a.tg", "m.ctm", "p.ctp"));
        iae(() -> input(Report.Kind.CHECK, "m.ctm", "p.ctp", "q.ctp"));
        iae(() -> input(Report.Kind.CHECK, "m.ctm", "p.ctp", "c.ctc"));
        iae(() -> input(Report.Kind.CHECK, "p.ctp", "m.ctm"));
        iae(() -> input(Report.Kind.REPLAY, "m.ctm", "p.ctp"));
        iae(() -> input(Report.Kind.REPLAY, "m.ctm", "c.ctc", "p.ctp"));
        iae(() -> input(Report.Kind.REPLAY, "m.ctm", "p.ctp", "c.ctc", "m.ctm"));
        iae(() -> input(Report.Kind.REPLAY, "m.ctm", "p.ctp", "c.ctc", "d.ctc", "c.ctc"));
        iae(() -> input(Report.Kind.CHECK, "m.ctm", "m.ctm", "p.ctp"));
        iae(() -> input(Report.Kind.CHECK, "a.tg", "b.tg", "a.tg", "p.ctp"));
        iae(() -> input(Report.Kind.REPLAY, "a.tg", "a.tg", "p.ctp", "c.ctc"));
        input(Report.Kind.REPLAY, "c.ctm", "c.ctp", "c.ctc");
    }

    @Test
    void reportAcceptanceGuards() {
        RunStop time = new RunStop(LIMIT, TIME);
        checkReport(false, null, List.of(), null, List.of(error()));
        checkReport(false, null, List.of(), time, List.of());
        npe("inputs[0]", () -> new Report(Report.Kind.CHECK, "v", withNull((InputFile) null), List.of(), false, null,
                List.of(), List.of(), time));
        npe("toolVersion", () -> new Report(Report.Kind.CHECK, null, read(), List.of(), true, model(), List.of(),
                List.of(), null));
        iae(() -> checkReport(false, null, List.of(), null, List.of()));
        iae(() -> checkReport(false, model(), List.of(), time, List.of()));
        iae(() -> checkReport(false, null, List.of(new UnevaluatedCheck("c", LIMIT, TIME)), time, List.of()));
        iae(() -> checkReport(true, model(), List.of(), null, List.of(error())));
        iae(() -> new Report(Report.Kind.CHECK, "v", List.of(new InputFile("m.ctm", InputKind.CTM, DIGEST),
                new InputFile("p.ctp", InputKind.CTP, null)), List.of(), true, model(), List.of(), List.of(), null));
        iae(() -> checkReport(true, null, List.of(), null, List.of()));
        checkReport(true, null, List.of(), time, List.of());
        iae(() -> new Report(Report.Kind.REPLAY, "v", replayInputs(), List.of(), true, model(), List.of(holds("c")),
                List.of(), null));
    }

    /**
     * A limit or interrupt outside an evaluation is the stop, and the records not started state it;
     * a time limit or interrupt inside an evaluation is stated by that record, with no stop, and the
     * records after it state that record's status; a states or memory limit inside one lets the run
     * go on.
     */
    @Test
    void reportRecordSequenceGuards() {
        RunStop time = new RunStop(LIMIT, TIME);
        RunStop states = new RunStop(LIMIT, STATES);
        StartedCheck timed = new StartedCheck("b", LIMIT, TIME, Semantics.INTEGER, List.of(), Stats.NONE);
        StartedCheck inside = new StartedCheck("b", LIMIT, STATES, Semantics.INTEGER, List.of(), Stats.NONE);
        StartedCheck interrupted = new StartedCheck("b", INTERRUPTED, null, Semantics.INTEGER, List.of(), Stats.NONE);
        UnevaluatedCheck later = new UnevaluatedCheck("c", LIMIT, TIME);
        checkReport(true, model(), List.of(holds("a"), timed, later), null, List.of());
        checkReport(true, model(), List.of(holds("a"), timed), null, List.of());
        checkReport(true, model(), List.of(holds("a"), interrupted, new UnevaluatedCheck("c", INTERRUPTED, null)),
                null, List.of());
        checkReport(true, model(), List.of(holds("a"), inside, holds("c")), null, List.of());
        checkReport(true, model(), List.of(holds("a"), later), time, List.of());
        checkReport(true, model(), List.of(holds("a")), time, List.of());
        checkReport(true, model(), List.of(holds("a"), new UnevaluatedCheck("c", LIMIT, STATES)), states, List.of());
        iae(() -> checkReport(true, model(), List.of(holds("a"), timed, later), time, List.of()));
        iae(() -> checkReport(true, model(), List.of(holds("a"), timed), time, List.of()));
        iae(() -> checkReport(true, model(), List.of(holds("a"), timed, new UnevaluatedCheck("c", INTERRUPTED,
                null)), null, List.of()));
        iae(() -> checkReport(true, model(), List.of(holds("a"), holds("a")), null, List.of()));
        iae(() -> checkReport(true, null, List.of(holds("a")), time, List.of()));
        iae(() -> checkReport(true, model(), List.of(timed, holds("a")), null, List.of()));
        iae(() -> checkReport(true, model(), List.of(later, holds("b")), time, List.of()));
        iae(() -> checkReport(true, model(), List.of(later, inside), time, List.of()));
        iae(() -> checkReport(true, model(), List.of(later), null, List.of()));
        iae(() -> checkReport(true, model(), List.of(later), states, List.of()));
        iae(() -> checkReport(true, model(), List.of(holds("a"), later), new RunStop(INTERRUPTED, null), List.of()));
    }

    @Test
    void reportCaveatAndBasisGuards() {
        List<InputFile> tgInputs = List.of(new InputFile("a.tg", InputKind.TG, DIGEST),
                new InputFile("p.ctp", InputKind.CTP, DIGEST));
        new Report(Report.Kind.CHECK, "v", tgInputs, List.of(), true, model(), List.of(completed(HOLDS, null, basis(),
                List.of(tg()), List.of())), List.of(), null);
        iae(() -> new Report(Report.Kind.CHECK, "v", tgInputs, List.of(), true, model(), List.of(holds("a")),
                List.of(), null));
        iae(() -> new Report(Report.Kind.CHECK, "v", tgInputs, List.of(), true, model(), List.of(new StartedCheck("a",
                LIMIT, STATES, Semantics.INTEGER, List.of(), Stats.NONE)), List.of(), null));
        ModelFacts invalid = new ModelFacts("d", ModelFacts.Kind.DTG, 0, 0, null, true, List.of());
        iae(() -> new Report(Report.Kind.CHECK, "v", read(), List.of(), true, invalid, List.of(holds("a")), List.of(),
                null));
        new Report(Report.Kind.CHECK, "v", read(), List.of(), true, invalid, List.of(completed(HOLDS, null,
                List.of(Guarantee.INVALID_INITIALISATION_CONVENTION), List.of(), List.of())), List.of(), null);
    }

    @Test
    void reportCertificateGuards() {
        RunStop interrupt = new RunStop(INTERRUPTED, null);
        CertificateRecord confirmed = certificate("confirmed.ctc", CertificateRecord.Outcome.CONFIRMED, null, null);
        CertificateRecord unstarted = certificate("unstarted.ctc", CertificateRecord.Outcome.INTERRUPTED, false, null);
        CertificateRecord startedInterrupted = certificate("s.ctc", CertificateRecord.Outcome.INTERRUPTED, true, null);
        CertificateRecord insideLimit = certificate("limit.ctc", CertificateRecord.Outcome.LIMIT, true, STATES);
        replayReport(model(), List.of(confirmed, startedInterrupted, unstarted), null);
        replayReport(model(), List.of(confirmed, unstarted), interrupt);
        replayReport(model(), List.of(insideLimit, confirmed), null);
        replayReport(null, List.of(unstarted), interrupt);
        iae(() -> replayReport(model(), List.of(confirmed, startedInterrupted, unstarted), interrupt));
        iae(() -> replayReport(null, List.of(startedInterrupted), null));
        iae(() -> replayReport(model(), List.of(unstarted, confirmed), interrupt));
        iae(() -> replayReport(model(), List.of(unstarted, startedInterrupted), interrupt));
        iae(() -> replayReport(model(), List.of(unstarted), null));
        iae(() -> replayReport(model(), List.of(unstarted), new RunStop(LIMIT, TIME)));
    }

    /**
     * Certificate records name certificate inputs with their digests, each input at most once, in
     * command-line order; a certificate whose check is not selected may be left out.
     */
    @Test
    void certificateRecordsNameTheirInputs() {
        String other = "1".repeat(64);
        List<InputFile> inputs = new ArrayList<>(read());
        inputs.add(new InputFile("a.ctc", InputKind.CTC, DIGEST));
        inputs.add(new InputFile("c.ctc", InputKind.CTC, DIGEST));
        inputs.add(new InputFile("b.ctc", InputKind.CTC, DIGEST));
        replayReport(inputs, model(), List.of(confirmed("a.ctc", DIGEST), confirmed("c.ctc", DIGEST),
                confirmed("b.ctc", DIGEST)), null);
        replayReport(inputs, model(), List.of(confirmed("c.ctc", DIGEST), confirmed("b.ctc", DIGEST)), null);
        iae(() -> replayReport(inputs, model(), List.of(confirmed("c.ctc", DIGEST), confirmed("a.ctc", DIGEST)),
                null));
        iae(() -> replayReport(inputs, model(), List.of(confirmed("a.ctc", other)), null));
        iae(() -> replayReport(inputs, model(), List.of(confirmed("not-an-input", DIGEST)), null));
        iae(() -> replayReport(inputs, model(), List.of(confirmed("b.ctc", other)), null));
        iae(() -> replayReport(inputs, model(), List.of(confirmed("b.ctc", DIGEST), confirmed("b.ctc", DIGEST)),
                null));
        iae(() -> replayReport(inputs, model(), List.of(confirmed("b.ctc", DIGEST), confirmed("a.ctc", DIGEST)),
                null));
        iae(() -> new CertificateRecord("", DIGEST, "c", "j", CertificateRecord.Outcome.CONFIRMED, null, null, null));
        iae(() -> new CertificateRecord("f", DIGEST, "", "j", CertificateRecord.Outcome.CONFIRMED, null, null, null));
        iae(() -> new CertificateRecord("f", DIGEST, "c", "", CertificateRecord.Outcome.CONFIRMED, null, null, null));
    }

    // ------------------------------------------------------------------ helpers

    private static final CompletedCheck.Verdict HOLDS = CompletedCheck.Verdict.HOLDS;
    private static final CompletedCheck.Verdict UNKNOWN = CompletedCheck.Verdict.UNKNOWN;
    private static final CompletedCheck.Verdict FAILS = CompletedCheck.Verdict.FAILS;

    private static Compiled.Job job(String id) {
        return new Compiled.Job(id, "d");
    }

    private static Compiled.Pair pair(Ext bound, BigInteger budget, Boolean sufficient) {
        return new Compiled.Pair("a", "b", bound, budget, sufficient);
    }

    private static UnknownReason.EventPair ab() {
        return new UnknownReason.EventPair("a", "b");
    }

    /** Jobs j1 and j2 and prechecks p1 and p2; the pair a-b has too small a budget. */
    private static Compiled compiled() {
        return new Compiled(List.of(job("j1"), job("j2"), job("p1"), job("p2")),
                List.of(pair(Ext.of(9), BigInteger.TWO, false)));
    }

    private static List<Guarantee> basis() {
        return List.of(Guarantee.SD_OBSERVER_EXACT);
    }

    private static UnknownReason budget() {
        return new UnknownReason.Budget(List.of(ab()), List.of("j1"));
    }

    private static Caveat tg() {
        return new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of());
    }

    private static Caveat timestamps(String... events) {
        return new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED, List.of(events));
    }

    /** Prechecks p1 and p2 of two events, each passed or failed. */
    private static List<Precheck> prechecks(String first, boolean firstPassed, String second, boolean secondPassed) {
        return List.of(new Precheck("p1", first, firstPassed ? Precheck.Result.PASSED : Precheck.Result.FAILED),
                new Precheck("p2", second, secondPassed ? Precheck.Result.PASSED : Precheck.Result.FAILED));
    }

    private static List<ClauseResult> clauses(String... jobs) {
        return Arrays.stream(jobs).map(job -> new ClauseResult(job, ClauseResult.Value.TRUE, true, null, List.of()))
                .toList();
    }

    private static List<ClauseResult> unknownClause() {
        return List.of(new ClauseResult("j1", ClauseResult.Value.UNKNOWN, false, null, List.of()));
    }

    private static CompletedCheck completed(CompletedCheck.Verdict verdict, UnknownReason reason,
            List<Guarantee> basis, List<Caveat> caveats, List<ClauseResult> clauses) {
        return new CompletedCheck("a", verdict, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED,
                reason == null ? List.of() : List.of(reason), basis, caveats, List.of(), clauses,
                new Stats(new HashMap<>()));
    }

    /** A record whose basis names decided-for-all-unknown-values exactly when the rule asks for it. */
    private static CompletedCheck full(CompletedCheck.Verdict verdict, List<UnknownReason> reasons,
            List<Caveat> caveats, List<Precheck> prechecks, List<ClauseResult> clauses) {
        boolean unknownEntered = clauses.stream().anyMatch(clause -> clause.value() == ClauseResult.Value.UNKNOWN)
                || prechecks.stream().anyMatch(precheck -> precheck.result() == Precheck.Result.FAILED);
        return new CompletedCheck("a", verdict, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED, reasons,
                verdict != UNKNOWN && unknownEntered ? overUnknown() : basis(), caveats, prechecks, clauses,
                Stats.NONE);
    }

    private static List<Guarantee> overUnknown() {
        return List.of(Guarantee.SD_OBSERVER_EXACT, Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES);
    }

    private static CompletedCheck withDense(CompletedCheck.Verdict verdict, DenseResult dense, List<Guarantee> basis,
            List<Caveat> caveats, List<Precheck> prechecks, List<ClauseResult> clauses) {
        return new CompletedCheck("a", verdict, Semantics.INTEGER, "p", compiled(), dense, List.of(), basis, caveats,
                prechecks, clauses, Stats.NONE);
    }

    private static List<ClauseResult> falseClause() {
        return List.of(new ClauseResult("j1", ClauseResult.Value.FALSE, true, "c.ctc",
                List.of(Guarantee.OBSERVER_COUNTEREXAMPLE_CERTIFICATE)));
    }

    private static CompletedCheck holds(String id) {
        return new CompletedCheck(id, HOLDS, Semantics.INTEGER, "p", compiled(), DenseResult.NOT_REQUESTED, List.of(),
                basis(), List.of(), List.of(), List.of(), Stats.NONE);
    }

    private static ModelFacts model() {
        return new ModelFacts("d", ModelFacts.Kind.DTG, 1, 1, null, false, List.of());
    }

    private static List<InputFile> read() {
        return List.of(new InputFile("m.ctm", InputKind.CTM, DIGEST), new InputFile("p.ctp", InputKind.CTP, DIGEST));
    }

    private static List<InputFile> replayInputs() {
        List<InputFile> inputs = new ArrayList<>(read());
        inputs.add(new InputFile("c.ctc", InputKind.CTC, DIGEST));
        return inputs;
    }

    private static Report input(Report.Kind kind, String... paths) {
        List<InputFile> inputs = new ArrayList<>();
        for (String path : paths) {
            inputs.add(new InputFile(path, InputKind.ofFileName(path).orElseThrow(), DIGEST));
        }
        return new Report(kind, "v", inputs, List.of(error()), false, null, List.of(), List.of(), null);
    }

    private static Diagnostic error() {
        return new Diagnostic(Diagnostic.Severity.ERROR, "E-X", null, 0, 0, "m");
    }

    private static Report checkReport(boolean accepted, ModelFacts model, List<CheckRecord> checks, RunStop stop,
            List<Diagnostic> diagnostics) {
        return new Report(Report.Kind.CHECK, "v", read(), diagnostics, accepted, model, checks, List.of(), stop);
    }

    private static CertificateRecord certificate(String file, CertificateRecord.Outcome outcome, Boolean started,
            LimitExceeded.Kind limit) {
        return new CertificateRecord(file, DIGEST, "c", "j", outcome, null, started, limit);
    }

    /** A replay report whose certificate inputs are those its records name, in order. */
    private static Report replayReport(ModelFacts model, List<CertificateRecord> certificates, RunStop stop) {
        List<InputFile> inputs = new ArrayList<>(read());
        certificates.forEach(record -> inputs.add(new InputFile(record.file(), InputKind.CTC, record.sha256())));
        return replayReport(inputs, model, certificates, stop);
    }

    private static Report replayReport(List<InputFile> inputs, ModelFacts model, List<CertificateRecord> certificates,
            RunStop stop) {
        return new Report(Report.Kind.REPLAY, "v", inputs, List.of(), true, model, List.of(), certificates, stop);
    }

    private static CertificateRecord confirmed(String file, String sha256) {
        return new CertificateRecord(file, sha256, "c", "j", CertificateRecord.Outcome.CONFIRMED, null, null, null);
    }
}
