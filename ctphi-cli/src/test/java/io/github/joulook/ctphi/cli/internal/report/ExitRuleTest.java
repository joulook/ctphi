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

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests each row of the exit rule, one report at a time, and that the largest code wins. */
class ExitRuleTest {

    private static final String DIGEST = "0".repeat(64);

    @Test
    void checkRecordsGiveTheirCodes() {
        assertEquals(0, exitOf(completed(CompletedCheck.Verdict.HOLDS, DenseResult.NOT_REQUESTED)).code());
        assertEquals(1, exitOf(completed(CompletedCheck.Verdict.FAILS, DenseResult.NOT_REQUESTED)).code());
        assertEquals(2, exitOf(unknown()).code());
        assertEquals(2, exitOf(completed(CompletedCheck.Verdict.HOLDS, noDense())).code());
        assertEquals(2, exitOf(completed(CompletedCheck.Verdict.FAILS, noDense())).code());
        assertEquals(3, exitOf(new StartedCheck("c", OperationalStatus.LIMIT, LimitExceeded.Kind.STATES,
                Semantics.INTEGER, List.of(), Stats.NONE)).code());
        assertEquals(0, exitOf(new StartedCheck("c", OperationalStatus.INTERRUPTED, null, Semantics.INTEGER,
                List.of(), Stats.NONE)).code());
    }

    @Test
    void certificateRecordsGiveTheirCodes() {
        assertEquals(0, replayExit(certificate(CertificateRecord.Outcome.CONFIRMED, null, null)));
        assertEquals(1, replayExit(new CertificateRecord("f.ctc", DIGEST, "c", "j", CertificateRecord.Outcome.REJECTED,
                "r", null, null)));
        assertEquals(3, replayExit(certificate(CertificateRecord.Outcome.LIMIT, true, LimitExceeded.Kind.MEMORY)));
        assertEquals(0, replayExit(certificate(CertificateRecord.Outcome.INTERRUPTED, true, null)));
    }

    @Test
    void diagnosticsAndTheStopGiveTheirCodes() {
        assertEquals(4, ExitRule.of(rejected("E-IO-READ", null)).code());
        assertEquals(6, ExitRule.of(rejected(DiagnosticCodes.FEATURE_UNAVAILABLE, null)).code());
        assertEquals(4, ExitRule.of(rejected("E-IO-READ", new RunStop(OperationalStatus.LIMIT,
                LimitExceeded.Kind.TIME))).code());
        assertEquals(3, ExitRule.of(new Report(Report.Kind.CHECK, "v", inputs(), List.of(), false, null, List.of(),
                List.of(), new RunStop(OperationalStatus.LIMIT, LimitExceeded.Kind.TIME))).code());
        assertEquals(0, ExitRule.of(new Report(Report.Kind.CHECK, "v", inputs(), List.of(), false, null, List.of(),
                List.of(), new RunStop(OperationalStatus.INTERRUPTED, null))).code());
    }

    @Test
    void largestCodeWins() {
        Report report = new Report(Report.Kind.CHECK, "v", inputs(), List.of(), true, model(),
                List.of(completed(CompletedCheck.Verdict.FAILS, DenseResult.NOT_REQUESTED), unknownWithId("d")),
                List.of(), null);
        assertEquals(2, ExitRule.of(report).code());
    }

    private static ExitCode exitOf(CheckRecord record) {
        return ExitRule.of(new Report(Report.Kind.CHECK, "v", inputs(), List.of(), true, model(), List.of(record),
                List.of(), null));
    }

    private static int replayExit(CertificateRecord record) {
        List<InputFile> inputs = new ArrayList<>(inputs());
        inputs.add(new InputFile("f.ctc", InputKind.CTC, DIGEST));
        return ExitRule.of(new Report(Report.Kind.REPLAY, "v", inputs, List.of(), true, model(), List.of(),
                List.of(record), null)).code();
    }

    private static Report rejected(String code, RunStop stop) {
        return new Report(Report.Kind.CHECK, "v", inputs(), List.of(new Diagnostic(Diagnostic.Severity.ERROR, code,
                null, 0, 0, "m")), false, null, List.of(), List.of(), stop);
    }

    private static CertificateRecord certificate(CertificateRecord.Outcome outcome, Boolean started,
            LimitExceeded.Kind limit) {
        return new CertificateRecord("f.ctc", DIGEST, "c", "j", outcome, null, started, limit);
    }

    private static DenseResult noDense() {
        return new DenseResult(DenseResult.Status.NONE, "HOLDS in tick semantics", List.of());
    }

    private static CompletedCheck completed(CompletedCheck.Verdict verdict, DenseResult dense) {
        return new CompletedCheck("c", verdict, Semantics.INTEGER, "p",
                new Compiled(List.of(new Compiled.Job("c.1", "d")), List.of()), dense, List.of(),
                List.of(Guarantee.SD_OBSERVER_EXACT), List.of(), List.of(), List.of(), Stats.NONE);
    }

    private static CompletedCheck unknown() {
        return unknownWithId("c");
    }

    private static CompletedCheck unknownWithId(String id) {
        return new CompletedCheck(id, CompletedCheck.Verdict.UNKNOWN, Semantics.INTEGER, "p",
                new Compiled(List.of(new Compiled.Job(id + ".1", "d")),
                        List.of(new Compiled.Pair("a", "b", Ext.of(9), BigInteger.TWO, false))),
                DenseResult.NOT_REQUESTED,
                List.of(new UnknownReason.Budget(List.of(new UnknownReason.EventPair("a", "b")), List.of(id + ".1"))),
                List.of(Guarantee.BUDGETED_LABELLING_THREE_VALUED), List.of(), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.UNKNOWN, true, null, List.of())), Stats.NONE);
    }

    private static ModelFacts model() {
        return new ModelFacts("d", ModelFacts.Kind.DTG, 1, 1, null, false, List.of());
    }

    private static List<InputFile> inputs() {
        return List.of(new InputFile("m.ctm", InputKind.CTM, DIGEST), new InputFile("p.ctp", InputKind.CTP, DIGEST));
    }
}
