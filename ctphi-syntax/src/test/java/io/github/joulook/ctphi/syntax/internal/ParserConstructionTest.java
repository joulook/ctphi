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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * An error thrown while the parsers construct an object that takes a reservation they already
 * hold leaves nothing accounted: the reservation is closed with the object that was not made.
 */
class ParserConstructionTest {

    @AfterEach
    void resetHook() {
        Parser.constructionHook = null;
    }

    /** Makes the construction of the named object fail, and records every name the hook sees. */
    private static List<String> failAt(String what) {
        List<String> seen = new ArrayList<>();
        Parser.constructionHook = name -> {
            seen.add(name);
            if (name.equals(what)) {
                throw new OutOfMemoryError("injected");
            }
        };
        return seen;
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void anErrorMakingTheModelParsersListsClosesWhatItReserved() {
        Budget budget = Budget.unlimited();
        List<String> seen = failAt("parser lists");
        OutOfMemoryError error = assertThrows(OutOfMemoryError.class,
                () -> new CtmParser(bytes("dtg M { }"), "m.ctm", budget, d -> { }));
        assertEquals("injected", error.getMessage());
        assertEquals(List.of("parser lists"), seen);
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anErrorMakingThePropertyParsersListClosesWhatItReserved() {
        Budget budget = Budget.unlimited();
        List<String> seen = failAt("parser lists");
        OutOfMemoryError error = assertThrows(OutOfMemoryError.class,
                () -> new CtpParser(bytes("check C { order(a,b); }"), "p.ctp", budget, d -> { }));
        assertEquals("injected", error.getMessage());
        assertEquals(List.of("parser lists"), seen);
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anErrorMakingAnUnavailableDeclarationClosesItsReservation() throws IOException {
        Budget budget = Budget.unlimited();
        try (CtmParser parser = new CtmParser(bytes("rdtg R { }\n"), "m.ctm", budget, d -> { })) {
            List<String> seen = failAt("unavailable declaration");
            OutOfMemoryError error = assertThrows(OutOfMemoryError.class, parser::parse);
            assertEquals("injected", error.getMessage());
            assertEquals(List.of("unavailable declaration"), seen);
        }
        // The parser closes what it owns; a reservation without an owner would stay accounted.
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anErrorMakingTheDeclarationOfAnInvalidNetworkClosesItsReservation() throws IOException {
        Budget budget = Budget.unlimited();
        String text = "network N { events a, a; clocks ; automaton A { location l; init l; } }\n";
        try (CtmParser parser = new CtmParser(bytes(text), "m.ctm", budget, d -> { })) {
            List<String> seen = failAt("invalid network");
            OutOfMemoryError error = assertThrows(OutOfMemoryError.class, parser::parse);
            assertEquals("injected", error.getMessage());
            assertEquals(List.of("invalid network"), seen);
        }
        assertEquals(0, budget.accountedMemory());
    }
}
