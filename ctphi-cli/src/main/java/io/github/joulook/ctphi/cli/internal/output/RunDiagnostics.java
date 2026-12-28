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

import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The diagnostics recorded in a run, and the order in which they are told: by the position of their
 * input on the command line, then by line, column, code and message, texts compared by code point;
 * diagnostics without a file follow, in the order recorded.
 *
 * <p>The caller reserves {@link RunContext#diagnosticBytes} for each diagnostic before it adds it,
 * which includes the storage of the sort; so sorting never needs the budget, except to count its work.
 */
final class RunDiagnostics {

    private final List<Diagnostic> recorded = new ArrayList<>();
    /** The position of each input path on the command line, from 0. */
    private final Map<String, Integer> inputOrder = new HashMap<>();
    private final int inputCount;
    /** Whether the diagnostics recorded so far are in the order in which they are told. */
    private boolean sorted = true;

    /**
     * Creates an empty list.
     *
     * @param inputs the inputs, in command-line order
     */
    RunDiagnostics(List<InputFile> inputs) {
        for (int index = inputs.size() - 1; index >= 0; index--) {
            inputOrder.put(inputs.get(index).path(), index);
        }
        inputCount = inputs.size();
    }

    /**
     * Adds a diagnostic, whose storage the caller has reserved.
     *
     * @param diagnostic the diagnostic
     */
    void add(Diagnostic diagnostic) {
        recorded.add(diagnostic);
        sorted = false;
    }

    /**
     * Returns the diagnostics in their present order.
     *
     * @return the list, which changes when a diagnostic is added or the list is sorted
     */
    List<Diagnostic> list() {
        return recorded;
    }

    /**
     * Returns whether an error was recorded.
     *
     * @return whether an error was recorded
     */
    boolean hasError() {
        return recorded.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
    }

    /**
     * Counts the work of sorting the diagnostics on a new meter of the budget, in one batch, and
     * then sorts them. If the count throws, the list is unchanged.
     *
     * @param budget the run's budget
     * @throws LimitExceeded if the time limit is reached
     * @throws Interrupted if the run is interrupted
     */
    void countAndSort(Budget budget) {
        budget.meter().add(RunContext.sortUnits(recorded.size()));
        sort();
    }

    /** Sorts the diagnostics: stable, with no poll and no reservation. */
    void sort() {
        if (!sorted) {
            recorded.sort(this::compare);
            sorted = true;
        }
    }

    /** Compares two diagnostics in the order in which they are told; those without a file are equal. */
    private int compare(Diagnostic left, Diagnostic right) {
        if (left.file() == null || right.file() == null) {
            return Boolean.compare(left.file() == null, right.file() == null);
        }
        int order = Integer.compare(inputOrder.getOrDefault(left.file(), inputCount),
                inputOrder.getOrDefault(right.file(), inputCount));
        if (order == 0) {
            order = RunContext.compareCodePoints(left.file(), right.file());
        }
        if (order == 0) {
            order = Integer.compare(left.line(), right.line());
        }
        if (order == 0) {
            order = Integer.compare(left.column(), right.column());
        }
        if (order == 0) {
            order = RunContext.compareCodePoints(left.code(), right.code());
        }
        return order != 0 ? order : RunContext.compareCodePoints(left.message(), right.message());
    }
}
