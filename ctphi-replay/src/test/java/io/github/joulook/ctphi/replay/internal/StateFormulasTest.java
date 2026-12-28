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

package io.github.joulook.ctphi.replay.internal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Comparison;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.StateAtom;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of formulas that no property file can contain, since its reader refuses them, but that a
 * program can build.
 */
class StateFormulasTest {

    private static final Position PLACE = new Position(1, 1);

    @TempDir
    Path directory;

    /** The message with which a comparison of an event with the frozen count is refused. */
    private String refusal(String event, boolean frozen) throws IOException {
        return assertThrows(IllegalArgumentException.class, () -> require(event, frozen)).getMessage();
    }

    private void require(String event, boolean frozen) throws IOException {
        Path file = directory.resolve("model.ctm");
        Files.writeString(file, "dtg model { events e, f, g; state q; edge q -> q [1,1]; init q; }");
        DtgDeclaration model = (DtgDeclaration) ModelReader.readCtm(file, Budget.unlimited(), diagnostic -> { })
                .declarations().get(0);
        Budget budget = Budget.unlimited();
        try (Reservation storage = budget.reserve(0)) {
            StateAtom atom = new StateAtom.FreezeComparison(PLACE, new Name(event, PLACE), Comparison.LESS);
            new StateFormulas(model, new Name("e", PLACE), new Name("f", PLACE), storage, budget.meter())
                    .require(BooleanFormula.of(atom, storage, budget.meter()), frozen);
        }
    }

    @Test
    void onlyTheSecondEventIsComparedWithTheFrozenCount() throws IOException {
        assertDoesNotThrow(() -> require("f", true));
        assertEquals("the clause compares its frozen count with the event 'e', which is not its second event",
                refusal("e", true));
        assertEquals("the clause counts the event 'g', which is not one of its two events", refusal("g", true));
    }

    @Test
    void aFrozenCountIsRefusedWhereNoneIsDefined() throws IOException {
        assertEquals("the clause uses a frozen count where none is defined", refusal("f", false));
        assertEquals("the clause uses a frozen count where none is defined", refusal("e", false));
    }
}
