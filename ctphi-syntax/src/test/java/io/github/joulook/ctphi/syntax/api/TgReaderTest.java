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

package io.github.joulook.ctphi.syntax.api;

import static io.github.joulook.ctphi.syntax.api.ComponentTexts.raw;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.GuardAtom;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests what the reading of a component file returns: its names, its automaton and its digest. */
class TgReaderTest {

    /** One clock, one channel, one location with a bound, and one loop with all parts. */
    static final String LOOP = "#clocks 1 c #sync go loc: 0 invar: c <= 3 trans: c >= 2 => go ; RESET{ c } ; goto 0";

    @TempDir
    Path directory;

    private final Budget budget = Budget.unlimited();
    private final List<Diagnostic> found = new ArrayList<>();

    private ComponentFile read(String text) {
        return ComponentTexts.read("A.tg", raw(text), budget, found);
    }

    private static String digest(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw(text)));
    }

    /** Writes a guard with all its parentheses. */
    private static String text(Automaton automaton, BooleanFormula<GuardAtom> guard, int node) {
        return switch (guard.operator(node)) {
            case ATOM -> guard.atom(node) instanceof GuardAtom.ClockComparison atom
                    ? automaton.clock(atom.clock()) + atom.comparison().symbol() + atom.constant()
                    : String.valueOf(((GuardAtom.Constant) guard.atom(node)).value());
            case NOT -> "!" + text(automaton, guard, guard.operand(node));
            case AND, OR -> "(" + text(automaton, guard, guard.operand(node)) + " " + guard.operator(node) + " "
                    + text(automaton, guard, guard.secondOperand(node)) + ")";
        };
    }

    private static String guard(Automaton automaton, int edge) {
        return automaton.guard(edge).map(guard -> text(automaton, guard, guard.root())).orElse("none");
    }

    @Test
    void aFileWithoutAnErrorGivesItsAutomaton() throws Exception {
        try (ComponentFile file = read(LOOP)) {
            assertEquals(List.of(), found);
            assertEquals("A.tg", file.file());
            assertEquals("A", file.component());
            assertTrue(file.parsed());
            assertFalse(file.hasError());
            assertEquals(digest(LOOP), file.sha256());
            assertEquals(List.of(new Name("c", new Position(1, 11))), file.clocks());
            assertEquals(List.of(new Name("go", new Position(1, 19))), file.syncLabels());
            assertEquals(List.of(new Name("go", new Position(1, 60))), file.edgeLabels());
            assertEquals(List.of(), file.propositions());
            Automaton automaton = file.automaton().orElseThrow();
            assertEquals("A", automaton.name());
            assertEquals("c", automaton.clock(0));
            assertEquals("go", automaton.channel(0));
            assertEquals("go", automaton.event(0));
            assertEquals(List.of(1, 1, 1, 0, 1, 1), List.of(automaton.clockCount(), automaton.channelCount(),
                    automaton.eventCount(), automaton.propositionCount(), automaton.locationCount(),
                    automaton.edgeCount()));
            assertEquals("0", automaton.location(0));
            assertSame(Automaton.LocationForm.NUMBERED, automaton.locationForm());
            assertEquals(0, automaton.initialLocation());
            assertEquals(1, automaton.boundCount(0));
            assertEquals(0, automaton.boundClock(0, 0));
            assertFalse(automaton.boundStrict(0, 0));
            assertEquals(Ext.of(3), automaton.boundConstant(0, 0));
            assertEquals(0, automaton.source(0));
            assertEquals(0, automaton.target(0));
            assertEquals("c>=2", guard(automaton, 0));
            assertEquals(1, automaton.resetCount(0));
            assertEquals(0, automaton.reset(0, 0));
            assertEquals(1, automaton.emissionCount(0));
            assertEquals(0, automaton.emission(0, 0));
            assertEquals(0, automaton.channelOf(0));
            assertSame(Automaton.Direction.EITHER, automaton.direction(0));
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theAccountedBytesAreTheDocumentedOnes() {
        try (ComponentFile file = read(LOOP)) {
            assertEquals(1184, file.automaton().orElseThrow().accountedBytes());
            assertEquals(2016, file.accountedBytes());
            assertEquals(2016, budget.accountedMemory(), "nothing of the reading stays");
        }
        try (ComponentFile file = read("#sync go loc: 0 trans: TRUE => go ; ; goto 0")) {
            assertEquals(792, file.automaton().orElseThrow().accountedBytes());
            assertEquals(792 + 680, file.accountedBytes());
        }
        try (ComponentFile file = read(LOOP.replace("c >= 2", "c >= " + "9".repeat(1000)))) {
            assertEquals(2016 + 472, file.accountedBytes());
        }
        try (ComponentFile file = read("#clocks x loc 0")) {
            assertEquals(376, file.accountedBytes());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aFileThatWasNotReadToItsEndHasItsDigestAndNoNames() throws Exception {
        for (String rest : List.of("", " " + "z".repeat(200_000))) {
            String text = "#clocks x loc 0" + rest;
            try (ComponentFile file = read(text)) {
                assertFalse(file.parsed());
                assertTrue(file.hasError());
                assertTrue(file.automaton().isEmpty());
                assertEquals(List.of(), file.clocks());
                assertEquals(digest(text), file.sha256());
            }
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aFileWithAStaticErrorKeepsItsNames() {
        try (ComponentFile file = read("#clocks x x loc: 0 prop: P")) {
            assertTrue(file.parsed());
            assertTrue(file.hasError());
            assertTrue(file.automaton().isEmpty());
            assertEquals(List.of(new Name("x", new Position(1, 9))), file.clocks());
            assertEquals(List.of(new Name("P", new Position(1, 26))), file.propositions());
        }
        found.clear();
        try (ComponentFile file = read("#sync a loc: 0")) {
            assertEquals(1, found.size());
            assertFalse(file.hasError(), "a warning is no error");
            assertTrue(file.automaton().isPresent());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void locationsGuardsAndTargetsAreRead() {
        try (ComponentFile file = read("#clocks x y loc: 007 prop: init P trans: (x < 1 or y >= 2) and TRUE => ; ;"
                + " goto 1 loc: 1 invar: TRUE and x = 0")) {
            Automaton automaton = file.automaton().orElseThrow();
            assertEquals("7", automaton.location(0));
            assertEquals("1", automaton.location(1));
            assertEquals(0, automaton.initialLocation());
            assertEquals(1, automaton.labelSize(0));
            assertEquals("P", automaton.proposition(automaton.label(0, 0)));
            assertEquals("((x<1 OR y>=2) AND true)", guard(automaton, 0));
            assertEquals(1, automaton.target(0));
            assertEquals(0, automaton.emissionCount(0));
            assertEquals(Automaton.NO_CHANNEL, automaton.channelOf(0));
            assertEquals(0, automaton.boundCount(0));
            assertEquals(1, automaton.boundCount(1));
            assertFalse(automaton.boundStrict(1, 0));
            assertEquals(Ext.ZERO, automaton.boundConstant(1, 0));
        }
    }

    @Test
    void oneConstantTrueIsNoGuard() {
        try (ComponentFile file = read("#clocks x y z loc: 0 trans: TRUE => ; ; goto 0 (TRUE) => ; ; goto 0"
                + " ((true)) => ; ; goto 0 TRUE and TRUE => ; ; goto 0 false => ; ; goto 0"
                + " x < 1 or y < 2 and z < 3 => ; ; goto 0 x > 1 and x = 2 or y <= 0 => ; ; goto 0")) {
            Automaton automaton = file.automaton().orElseThrow();
            assertEquals("none", guard(automaton, 0));
            assertEquals("none", guard(automaton, 1));
            assertEquals("none", guard(automaton, 2));
            assertEquals("(true AND true)", guard(automaton, 3));
            assertEquals("false", guard(automaton, 4));
            assertEquals("(x<1 OR (y<2 AND z<3))", guard(automaton, 5));
            assertEquals("((x>1 AND x==2) OR y<=0)", guard(automaton, 6));
        }
    }

    @Test
    void resetsOfAllFormsAndRepeatedMembersAreSets() {
        try (ComponentFile file = read("#clocks x y loc: 0 prop: P Q P trans: TRUE => a ; RESET{} ; goto 0"
                + " TRUE => a b a ; RESET{ x y }; goto 0 TRUE => ; y := 0, x := 0, y := 0 ; goto 0")) {
            Automaton automaton = file.automaton().orElseThrow();
            assertEquals(2, automaton.labelSize(0));
            assertEquals(0, automaton.resetCount(0));
            assertEquals(2, automaton.resetCount(1));
            assertEquals(2, automaton.emissionCount(1));
            assertEquals(2, automaton.resetCount(2));
            assertEquals("y", automaton.clock(automaton.reset(2, 0)));
        }
    }

    @Test
    void wrongArgumentsAreRefusedInTheirOrder() {
        Path missing = directory.resolve("missing.tg");
        assertEquals("path", assertThrows(NullPointerException.class,
                () -> TgReader.readTg((Path) null, null, null, null)).getMessage());
        assertEquals("file", assertThrows(NullPointerException.class,
                () -> TgReader.readTg(missing, null, null, null)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class,
                () -> TgReader.readTg(missing, "a", null, null)).getMessage());
        assertEquals("sink", assertThrows(NullPointerException.class,
                () -> TgReader.readTg(missing, "a", budget, null)).getMessage());
        assertEquals("the file label has 4097 characters; at most 4096 are allowed",
                assertThrows(IllegalArgumentException.class,
                        () -> TgReader.readTg(missing, "a".repeat(4097), budget, found::add)).getMessage());
        assertThrows(IOException.class, () -> TgReader.readTg(missing, budget, found::add));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theLabelNamesTheFileAndItsComponent() throws IOException {
        Path path = directory.resolve("Gate.tg");
        Files.write(path, raw("loc: 0"));
        try (ComponentFile file = TgReader.readTg(path, budget, found::add)) {
            assertEquals(path.toString(), file.file());
            assertEquals("Gate", file.component());
        }
        String longest = "a".repeat(4096);
        try (ComponentFile file = TgReader.readTg(path, longest, budget, found::add)) {
            assertEquals(longest, file.component());
        }
        assertEquals(List.of(), found);
    }
}
