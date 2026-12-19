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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Tests the order in which the running phase leaves the diagnostics of the inputs, the storage it
 * reserves for each, and how the work of the sort is counted before the sort.
 */
class DiagnosticOrderTest {

    private static final String DIGEST = "0".repeat(64);
    private static final List<InputFile> INPUTS = List.of(new InputFile("z/m2.ctm", InputKind.CTM, null),
            new InputFile("a/m1.ctm", InputKind.CTM, null), new InputFile("p.ctp", InputKind.CTP, null));

    private static Diagnostic error(String file, int line, int column, String code, String message) {
        return new Diagnostic(Diagnostic.Severity.ERROR, code, file, line, column, message);
    }

    /** The diagnostics in an order that is not the report's. */
    private static List<Diagnostic> shuffled() {
        return List.of(
                error(null, 0, 0, "E-CHECK-UNKNOWN", "second without a file"),
                error("p.ctp", 1, 21, "E-CTP-UNKNOWN-NAME", "c"),
                error("a/m1.ctm", 4, 3, "E-CTM-SYNTAX", "found 'init'"),
                error(null, 0, 0, "E-CHECK-UNKNOWN", "a first without a file"),
                error("z/m2.ctm", 5, 14, "E-CTM-UNDECLARED", "p9"),
                error("z/m2.ctm", 4, 17, "E-CTM-INTERVAL", "b"),
                error("z/m2.ctm", 4, 17, "E-CTM-INTERVAL", "a"),
                error("z/m2.ctm", 4, 17, "E-CTM-DUP", "z"),
                error("z/m2.ctm", 4, 9, "E-CTM-DUP", "y"),
                error("p.ctp", 0, 0, "E-IO-READ", "unreadable"));
    }

    /** The same diagnostics in the order of the report. */
    private static List<Diagnostic> expected() {
        List<Diagnostic> all = shuffled();
        return List.of(all.get(8), all.get(7), all.get(6), all.get(5), all.get(4), all.get(2), all.get(9),
                all.get(1), all.get(0), all.get(3));
    }

    @Test
    void aRejectionSortsByInputOrderThenLineColumnCodeAndMessageWithFileLessDiagnosticsLastAsFound() {
        Budget budget = Budget.unlimited();
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, budget);
        shuffled().forEach(context::diagnostic);
        context.reject();
        assertEquals(expected(), context.recordedDiagnostics(), "sorted when the inputs are rejected");
        assertEquals(expected(), context.report(null).diagnostics(),
                "command-line order (z/m2.ctm before a/m1.ctm), not the order of the paths");
        context.release();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anAcceptanceSortsTheWarnings() {
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, Budget.unlimited());
        for (int index = 0; index < INPUTS.size(); index++) {
            context.inputRead(index, DIGEST);
        }
        Diagnostic late = new Diagnostic(Diagnostic.Severity.WARNING, "W-CTP-EMPTY-INTERVAL", "p.ctp", 2, 16, "w");
        Diagnostic early = new Diagnostic(Diagnostic.Severity.WARNING, "W-CTP-EMPTY-INTERVAL", "p.ctp", 1, 33, "w");
        context.diagnostic(late);
        context.diagnostic(early);
        assertEquals(List.of(late, early), context.recordedDiagnostics(), "kept as recorded until the acceptance");
        context.acceptChecks(List.of());
        assertEquals(List.of(early, late), context.recordedDiagnostics(), "sorted when the inputs are accepted");
        assertEquals(List.of(early, late), context.report(new Interrupted("stop")).diagnostics());
    }

    @Test
    void textsAreComparedByCodePoint() {
        String high = "￿";
        String supplementary = new String(Character.toChars(0x10000));
        assertTrue(high.compareTo(supplementary) > 0, "UTF-16 order puts the supplementary character first");
        assertTrue(RunContext.compareCodePoints(high, supplementary) < 0);
        assertTrue(RunContext.compareCodePoints("ab", "abc") < 0);
        assertTrue(RunContext.compareCodePoints("abc", "ab") > 0);
        assertEquals(0, RunContext.compareCodePoints(supplementary, supplementary));
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, Budget.unlimited());
        Diagnostic second = error("p.ctp", 1, 1, "E-CTP-SYNTAX", supplementary);
        Diagnostic first = error("p.ctp", 1, 1, "E-CTP-SYNTAX", high);
        context.diagnostic(second);
        context.diagnostic(first);
        context.reject();
        assertEquals(List.of(first, second), context.report(null).diagnostics());
    }

    @Test
    void eachDiagnosticReservesItsTextsAndOneSlotForTheSort() {
        Budget budget = Budget.unlimited();
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, budget);
        Diagnostic withFile = error("p.ctp", 1, 28, "E-CTP-SYNTAX", "expected ';', found '}'");
        context.diagnostic(withFile);
        long withFileBytes = 264 + 2 * ("E-CTP-SYNTAX".length() + withFile.message().length() + "p.ctp".length());
        assertEquals(withFileBytes, budget.accountedMemory());
        assertEquals(withFileBytes, RunContext.diagnosticBytes(withFile));
        Diagnostic withoutFile = error(null, 0, 0, "E-CHECK-UNKNOWN", "no check named 'X'");
        context.diagnostic(withoutFile);
        long withoutFileBytes = 200 + 2 * ("E-CHECK-UNKNOWN".length() + withoutFile.message().length());
        assertEquals(withFileBytes + withoutFileBytes, budget.accountedMemory());
        assertEquals(withoutFileBytes, RunContext.diagnosticBytes(withoutFile));
        long before = budget.accountedMemory();
        context.reject();
        context.report(null);
        assertEquals(before, budget.accountedMemory(), "neither the sort nor the report reserves");
        assertEquals("diagnostic", assertThrows(NullPointerException.class,
                () -> RunContext.diagnosticBytes(null)).getMessage());
    }

    @Test
    void aRefusedReservationRecordsNothing() {
        Diagnostic diagnostic = error("p.ctp", 1, 1, "E-CTP-SYNTAX", "m");
        Budget budget = new Budget(Budget.NO_LIMIT, RunContext.diagnosticBytes(diagnostic) - 1, Budget.NO_LIMIT,
                System::nanoTime);
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, budget);
        LimitExceeded refused = assertThrows(LimitExceeded.class, () -> context.diagnostic(diagnostic));
        assertEquals(LimitExceeded.Kind.MEMORY, refused.kind());
        assertEquals(List.of(), context.report(refused).diagnostics());
    }

    /** Polls of the sort's count, through a clock that the budget reads at each poll. */
    private static long pollsOfRejection(int count) {
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> {
            readings.incrementAndGet();
            return 0;
        });
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, budget);
        for (int index = 0; index < count; index++) {
            context.diagnostic(error("p.ctp", count - index, 1, "E-CTP-SYNTAX", "m"));
        }
        long before = readings.get();
        context.reject();
        return readings.get() - before;
    }

    @Test
    void theSortsWorkIsCountedInOneBatchBeforeTheSort() {
        // 127 diagnostics: 127 * 7 + 127 = 1016 units, below one poll interval: only the meter's own poll.
        assertEquals(1, pollsOfRejection(127));
        // 128 diagnostics: 128 * 7 + 128 = 1024 units, one poll interval: a second poll.
        assertEquals(2, pollsOfRejection(128));
        // 129 diagnostics: 129 * 8 + 129 = 1161 units.
        assertEquals(2, pollsOfRejection(129));
        assertEquals(1, pollsOfRejection(1), "no units for one diagnostic; the meter's creation polls");
        assertEquals(0, RunContext.sortUnits(0));
        assertEquals(0, RunContext.sortUnits(1));
        assertEquals(4, RunContext.sortUnits(2));
        assertEquals(3 * 2 + 3, RunContext.sortUnits(3));
        assertEquals(4 * 2 + 4, RunContext.sortUnits(4));
        assertEquals(5 * 3 + 5, RunContext.sortUnits(5));
    }

    @Test
    void aStopWhileTheSortsWorkIsCountedLeavesTheListUnsortedUntilTheReportSortsIt() {
        Budget budget = Budget.unlimited();
        RunContext context = new RunContext(Report.Kind.CHECK, "1", INPUTS, budget);
        List<Diagnostic> recorded = new ArrayList<>(shuffled());
        recorded.forEach(context::diagnostic);
        long before = budget.accountedMemory();
        budget.interrupt();
        Interrupted stop = assertThrows(Interrupted.class, context::reject);
        Report report = context.report(stop);
        assertEquals(expected(), report.diagnostics(), "sorted once, by the report, each diagnostic once");
        assertEquals(before, budget.accountedMemory());
        assertEquals(false, report.inputsAccepted());
    }
}
