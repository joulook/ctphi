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

package io.github.joulook.ctphi.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Tests the declarations of a model file: what they hold, their checks and their accounting. */
class ModelDeclarationTest {

    private static final Name M = new Name("M", new Position(1, 5));

    /** Builds a graph of two states with events {@code a} and proposition {@code p}. */
    private static Dtg graph(Budget budget) {
        DtgBuilder builder = new DtgBuilder(budget);
        int a = builder.proposition("a");
        builder.proposition("p");
        builder.addState(a);
        builder.addState();
        builder.addEdge(0, 1, 1, 1);
        builder.setInitialState(0);
        return builder.build();
    }

    private static void npe(String name, Executable construction) {
        assertEquals(name, assertThrows(NullPointerException.class, construction).getMessage());
    }

    @Test
    void aDtgDeclarationHoldsItsGraphStateNamesAndEventCount() {
        Budget budget = Budget.unlimited();
        Dtg dtg = graph(budget);
        long graphBytes = dtg.accountedBytes();
        assertEquals(56, DtgDeclaration.stateNameBytes(2), "8 for the reference, 24 + 24 for the string");
        Reservation names = budget.reserve(DtgDeclaration.stateNameBytes(2) + DtgDeclaration.stateNameBytes(2));
        DtgDeclaration declaration = new DtgDeclaration("m.ctm", M, dtg, new String[] {"q0", "q1"}, 1, names);
        assertEquals(ModelDeclaration.Kind.DTG, declaration.kind());
        assertEquals("dtg", declaration.kind().keyword());
        assertSame(M, declaration.name());
        assertEquals("m.ctm", declaration.file());
        assertSame(dtg, declaration.dtg());
        assertEquals("q1", declaration.stateName(1));
        assertEquals(1, declaration.eventCount());
        assertEquals(graphBytes + 112, declaration.accountedBytes());
        assertEquals(graphBytes + 112, budget.accountedMemory());
        assertFalse(declaration.isClosed());
        declaration.close();
        assertTrue(declaration.isClosed());
        assertTrue(dtg.isClosed());
        assertEquals(0, budget.accountedMemory());
        declaration.close();
    }

    @Test
    void aDtgDeclarationChecksItsArguments() {
        Budget budget = Budget.unlimited();
        Dtg dtg = graph(budget);
        Reservation names = budget.reserve(0);
        String[] two = {"q0", "q1"};
        npe("file", () -> new DtgDeclaration(null, null, null, null, 0, null));
        npe("name", () -> new DtgDeclaration("f", null, null, null, 0, null));
        npe("dtg", () -> new DtgDeclaration("f", M, null, null, 0, null));
        npe("stateNames", () -> new DtgDeclaration("f", M, dtg, null, 0, null));
        npe("names", () -> new DtgDeclaration("f", M, dtg, two, 0, null));
        npe("stateNames[1]", () -> new DtgDeclaration("f", M, dtg, new String[] {"q0", null}, 0, names));
        String[] one = {"q"};
        assertThrows(IllegalArgumentException.class, () -> new DtgDeclaration("f", M, dtg, one, 0, names));
        assertThrows(IllegalArgumentException.class, () -> new DtgDeclaration("f", M, dtg, two, -1, names));
        assertThrows(IllegalArgumentException.class, () -> new DtgDeclaration("f", M, dtg, two, 3, names));
        new DtgDeclaration("f", M, dtg, two, 2, budget.reserve(0)).close();
        assertThrows(IllegalArgumentException.class, () -> DtgDeclaration.stateNameBytes(-1));
        assertEquals(8 + 24 + 16, DtgDeclaration.stateNameBytes(0));
        assertEquals(8 + 24 + 24, DtgDeclaration.stateNameBytes(4));
        assertEquals(8 + 24 + 32, DtgDeclaration.stateNameBytes(5));
        Dtg other = graph(budget);
        Reservation closed = budget.reserve(0);
        closed.close();
        assertThrows(IllegalStateException.class, () -> new DtgDeclaration("f", M, other, two, 0, closed));
        Reservation open = budget.reserve(0);
        other.close();
        assertThrows(IllegalStateException.class, () -> new DtgDeclaration("f", M, other, two, 0, open));
    }

    @Test
    void anUnavailableDeclarationKeepsItsKindAndName() {
        Budget budget = Budget.unlimited();
        UnavailableDeclaration network = new UnavailableDeclaration(ModelDeclaration.Kind.NETWORK, "m.ctm", M,
                budget.reserve(81));
        assertEquals(ModelDeclaration.Kind.NETWORK, network.kind());
        assertEquals("network", network.kind().keyword());
        assertEquals("rdtg", ModelDeclaration.Kind.RDTG.keyword());
        assertSame(M, network.name());
        assertEquals("m.ctm", network.file());
        assertEquals(81, network.accountedBytes());
        assertFalse(network.isClosed());
        network.close();
        network.close();
        assertTrue(network.isClosed());
        assertEquals(0, network.accountedBytes());
        assertEquals(0, budget.accountedMemory());
        npe("kind", () -> new UnavailableDeclaration(null, null, null, null));
        npe("file", () -> new UnavailableDeclaration(ModelDeclaration.Kind.RDTG, null, null, null));
        npe("name", () -> new UnavailableDeclaration(ModelDeclaration.Kind.RDTG, "f", null, null));
        npe("storage", () -> new UnavailableDeclaration(ModelDeclaration.Kind.RDTG, "f", M, null));
    }

    @Test
    void anInvalidDeclarationKeepsItsVocabularyAndNoGraph() {
        Budget budget = Budget.unlimited();
        assertEquals(56, InvalidDeclaration.vocabularyBytes(2), "the 56 of a state name; no index entry is kept");
        Reservation storage = budget.reserve(2 * InvalidDeclaration.vocabularyBytes(1));
        InvalidDeclaration declaration = new InvalidDeclaration(ModelDeclaration.Kind.DTG, "m.ctm", M,
                new String[] {"a", "p"}, 1, storage);
        assertEquals(ModelDeclaration.Kind.DTG, declaration.kind());
        assertSame(M, declaration.name());
        assertEquals("m.ctm", declaration.file());
        assertEquals(2, declaration.vocabularySize());
        assertEquals("a", declaration.vocabularyName(0));
        assertEquals("p", declaration.vocabularyName(1));
        assertEquals(1, declaration.eventCount());
        assertEquals(2 * (8 + 48), declaration.accountedBytes());
        assertEquals(2 * (8 + 48), budget.accountedMemory());
        assertFalse(declaration.isClosed());
        declaration.close();
        assertTrue(declaration.isClosed());
        assertEquals(0, budget.accountedMemory());
        declaration.close();
    }

    @Test
    void anInvalidDeclarationChecksItsArguments() {
        Budget budget = Budget.unlimited();
        Reservation open = budget.reserve(0);
        String[] one = {"a"};
        ModelDeclaration.Kind dtg = ModelDeclaration.Kind.DTG;
        npe("kind", () -> new InvalidDeclaration(null, null, null, null, 0, null));
        npe("file", () -> new InvalidDeclaration(dtg, null, null, null, 0, null));
        npe("name", () -> new InvalidDeclaration(dtg, "f", null, null, 0, null));
        npe("vocabulary", () -> new InvalidDeclaration(dtg, "f", M, null, 0, null));
        npe("storage", () -> new InvalidDeclaration(dtg, "f", M, one, 0, null));
        npe("vocabulary[1]", () -> new InvalidDeclaration(dtg, "f", M, new String[] {"a", null}, 0, open));
        assertThrows(IllegalArgumentException.class, () -> new InvalidDeclaration(dtg, "f", M, one, -1, open));
        assertThrows(IllegalArgumentException.class, () -> new InvalidDeclaration(dtg, "f", M, one, 2, open));
        new InvalidDeclaration(dtg, "f", M, one, 1, open).close();
        Reservation closed = budget.reserve(0);
        closed.close();
        assertThrows(IllegalStateException.class, () -> new InvalidDeclaration(dtg, "f", M, one, 0, closed));
        assertThrows(IllegalArgumentException.class, () -> InvalidDeclaration.vocabularyBytes(-1));
        assertThrows(IllegalArgumentException.class, () -> Dtg.nameBytes(-1));
        assertEquals(48, Dtg.nameBytes(2), "24 for the object, 16 + 2 * 2 rounded up to 8");
    }

    @Test
    void aCheckDeclarationHoldsItsTreeAndItsAccounting() {
        Budget budget = Budget.unlimited();
        Position at = new Position(1, 1);
        Check check = new Check(at, new Name("C", at), java.util.Optional.empty(), java.util.List.of(),
                BooleanFormula.of(new Member.Order(at, new Name("a", at), new Name("b", at)),
                        Budget.unlimited().reserve(0), budget.meter()));
        Reservation storage = budget.reserve(100);
        CheckDeclaration declaration = new CheckDeclaration("p.ctp", check, true, storage);
        assertTrue(declaration.hasError());
        assertEquals("p.ctp", declaration.file());
        assertSame(check, declaration.check());
        assertFalse(new CheckDeclaration("p.ctp", check, false, budget.reserve(0)).hasError());
        assertEquals(100, declaration.accountedBytes());
        assertFalse(declaration.isClosed());
        declaration.close();
        assertTrue(declaration.isClosed());
        assertEquals(0, budget.accountedMemory());
        npe("file", () -> new CheckDeclaration(null, null, true, null));
        npe("check", () -> new CheckDeclaration("f", null, true, null));
        npe("storage", () -> new CheckDeclaration("f", check, true, null));
        assertThrows(IllegalStateException.class, () -> new CheckDeclaration("f", check, true, storage));
    }
}
