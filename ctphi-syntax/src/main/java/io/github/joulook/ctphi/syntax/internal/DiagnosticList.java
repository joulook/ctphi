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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;

/**
 * Diagnostics that are found but not yet final: those of the static checks of a model file, which
 * count only if the file is parsed to its end. Each is accounted, at {@link #bytes}, from when it
 * is added until it is given to a sink or dropped. The slots of the list are accounted apart, by
 * capacity, and grow as a {@link GrowingList} grows.
 */
final class DiagnosticList implements AutoCloseable {

    private final Reservation storage;
    private final Budget.Meter meter;
    private final GrowingList<Diagnostic> diagnostics;

    /**
     * Creates an empty list.
     *
     * @param budget the budget that accounts the diagnostics
     * @throws NullPointerException if {@code budget} is null
     */
    DiagnosticList(Budget budget) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        Reservation reserved = budget.reserve(0);
        boolean made = false;
        try {
            this.meter = budget.meter();
            this.diagnostics = new GrowingList<>(reserved, meter);
            this.storage = reserved;
            made = true;
        } finally {
            if (!made) {
                reserved.close();
            }
        }
    }

    /**
     * Returns the accounted bytes of one diagnostic, the amount that the command's run context
     * reserves when it records it, so that giving back the one and reserving the other leaves the
     * total unchanged: 64 for the object; for each of its code, its message and, when it names one,
     * its file, 64 for the text and 2 per character; and 8 for its slot in the sort of the report's
     * diagnostics. Its slot in this list is not part of it: the list accounts its slots by capacity.
     *
     * @param diagnostic the diagnostic
     * @return the bytes
     */
    static long bytes(Diagnostic diagnostic) {
        return 64 + text(diagnostic.code()) + text(diagnostic.message())
                + (diagnostic.file() == null ? 0 : text(diagnostic.file())) + 8;
    }

    private static long text(String text) {
        return 64 + 2L * text.length();
    }

    /**
     * Adds a diagnostic.
     *
     * @param diagnostic the diagnostic
     * @throws NullPointerException if {@code diagnostic} is null
     * @throws LimitExceeded if it would exceed the memory limit
     */
    void add(Diagnostic diagnostic) {
        if (diagnostic == null) {
            throw new NullPointerException("diagnostic");
        }
        long bytes = bytes(diagnostic);
        storage.add(bytes);
        boolean added = false;
        try {
            diagnostics.add(diagnostic);
            added = true;
        } finally {
            if (!added) {
                storage.remove(bytes);
            }
        }
    }

    /**
     * Gives the diagnostics, in the order they were added, to a sink, giving back the accounting
     * of each just before it is given, and counting each on the meter; the list is then empty and
     * its slots are given back.
     *
     * @param sink the sink
     * @throws LimitExceeded if the sink cannot keep a diagnostic, or the deadline has passed; the
     *         diagnostics not yet given stay in the list
     * @throws io.github.joulook.ctphi.core.api.Interrupted if the budget is interrupted; the
     *         diagnostics not yet given stay in the list
     */
    void flush(DiagnosticSink sink) {
        int given = 0;
        try {
            for (Diagnostic diagnostic : diagnostics.view()) {
                meter.tick();
                storage.remove(bytes(diagnostic));
                given++;
                sink.report(diagnostic);
            }
        } finally {
            if (given == diagnostics.size()) {
                diagnostics.release();
            } else {
                diagnostics.removeFirst(given);
            }
        }
    }

    /** Drops the diagnostics and gives back their accounting. */
    @Override
    public void close() {
        storage.close();
        diagnostics.removeFirst(diagnostics.size());
    }
}
