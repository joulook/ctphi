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

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tests what an automaton holds, what its builder refuses, and the accounting of both. */
class AutomatonBuilderTest {

    private static final AutomatonBuilder.Tables ONE_LOCATION =
            new AutomatonBuilder.Tables(List.of(), List.of(), List.of(), List.of(), List.of("0"));

    @AfterEach
    void removeTheHook() {
        AutomatonBuilder.constructionHook = null;
    }

    private static Automaton buildOneLocation(AutomatonBuilder builder, Budget budget) {
        return Automata.build(builder, budget, "A", ONE_LOCATION, Automaton.LocationForm.NUMBERED);
    }

    @Test
    void anAutomatonHoldsWhatWasAdded() {
        Budget budget = Budget.unlimited();
        try (Automaton automaton = Automata.loop(budget, Ext.of(2))) {
            assertEquals("A", automaton.name());
            assertEquals(1, automaton.clockCount());
            assertEquals("c", automaton.clock(0));
            assertEquals(1, automaton.channelCount());
            assertEquals("go", automaton.channel(0));
            assertEquals(1, automaton.eventCount());
            assertEquals("go", automaton.event(0));
            assertEquals(0, automaton.propositionCount());
            assertEquals(1, automaton.locationCount());
            assertEquals("0", automaton.location(0));
            assertSame(Automaton.LocationForm.NUMBERED, automaton.locationForm());
            assertEquals(0, automaton.initialLocation());
            assertEquals(0, automaton.labelSize(0));
            assertEquals(1, automaton.boundCount(0));
            assertEquals(0, automaton.boundClock(0, 0));
            assertFalse(automaton.boundStrict(0, 0));
            assertEquals(Ext.of(3), automaton.boundConstant(0, 0));
            assertEquals(1, automaton.edgeCount());
            assertEquals(0, automaton.source(0));
            assertEquals(0, automaton.target(0));
            BooleanFormula<GuardAtom> guard = automaton.guard(0).orElseThrow();
            assertEquals(1, guard.size());
            assertEquals(Automata.compare(0, Comparison.GREATER_OR_EQUAL, Ext.of(2)), guard.atom(0));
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
        Budget budget = Budget.unlimited();
        try (Automaton automaton = Automata.loop(budget, Ext.of(2))) {
            assertEquals(1184, automaton.accountedBytes());
            assertEquals(1184, budget.accountedMemory(), "the builder and the texts are given back");
        }
        try (Automaton automaton = Automata.partner(budget, "B", Automaton.Direction.EITHER)) {
            assertEquals(792, automaton.accountedBytes());
        }
        // A number of 1000 digits has 3322 bits: 104 words of 32 bits and their objects.
        try (Automaton automaton = Automata.loop(budget, Ext.of(new BigInteger("9".repeat(1000))))) {
            assertEquals(1184 + 472, automaton.accountedBytes());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void rowsOfSeveralLocationsAndEdgesAreKeptApartWhileTheArraysGrow() {
        int size = 100;
        Budget budget = Budget.unlimited();
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            texts.add(Integer.toString(i));
        }
        AutomatonBuilder.Tables tables = new AutomatonBuilder.Tables(texts, texts, texts, texts, texts);
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            int[] numbers = new int[size];
            for (int i = 0; i < size; i++) {
                numbers[i] = i;
                assertEquals(i, builder.addLocation());
                builder.addLabels(numbers, i % 4);
                for (int k = 0; k < i % 3; k++) {
                    builder.addBound(i, k == 1, Ext.of(i + k));
                }
                assertEquals(i, builder.addEdge(i, AutomatonBuilder.NO_TARGET));
                if (i % 2 == 1) {
                    builder.setChannel(i, Automaton.Direction.SEND);
                    Automata.guard(builder, budget, Automata.compare(i, Comparison.LESS, Ext.of(i)));
                }
                builder.addResets(numbers, i % 5);
                builder.addEmissions(numbers, i % 7);
            }
            for (int i = 0; i < size; i++) {
                builder.setTarget(i, size - 1 - i);
            }
            try (Automaton automaton = Automata.build(builder, budget, "M", tables, Automaton.LocationForm.NUMBERED)) {
                for (int i = 0; i < size; i++) {
                    assertEquals(i % 4, automaton.labelSize(i));
                    for (int k = 0; k < i % 4; k++) {
                        assertEquals(k, automaton.label(i, k));
                    }
                    assertEquals(i % 3, automaton.boundCount(i));
                    for (int k = 0; k < i % 3; k++) {
                        assertEquals(i, automaton.boundClock(i, k));
                        assertEquals(k == 1, automaton.boundStrict(i, k));
                        assertEquals(Ext.of(i + k), automaton.boundConstant(i, k));
                    }
                    assertEquals(i, automaton.source(i));
                    assertEquals(size - 1 - i, automaton.target(i));
                    assertEquals(i % 2 == 1 ? i : Automaton.NO_CHANNEL, automaton.channelOf(i));
                    assertEquals(i % 2 == 1, automaton.guard(i).isPresent());
                    assertEquals(i % 5, automaton.resetCount(i));
                    for (int k = 0; k < i % 5; k++) {
                        assertEquals(k, automaton.reset(i, k));
                    }
                    assertEquals(i % 7, automaton.emissionCount(i));
                    for (int k = 0; k < i % 7; k++) {
                        assertEquals(k, automaton.emission(i, k));
                    }
                }
                assertThrows(IndexOutOfBoundsException.class, () -> automaton.label(2, 2));
                assertThrows(IndexOutOfBoundsException.class, () -> automaton.labelSize(size));
                assertThrows(IllegalArgumentException.class, () -> automaton.direction(0));
            }
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theFirstStorageIsReservedBeforeItIsMade() {
        Budget exact = new Budget(Budget.NO_LIMIT, 736, Budget.NO_LIMIT, () -> 0);
        AutomatonBuilder builder = new AutomatonBuilder(exact);
        assertEquals(736, builder.accountedBytes());
        builder.close();
        assertEquals(0, exact.accountedMemory());
        Budget less = new Budget(Budget.NO_LIMIT, 735, Budget.NO_LIMIT, () -> 0);
        assertThrows(LimitExceeded.class, () -> new AutomatonBuilder(less));
        assertEquals(0, less.accountedMemory());
    }

    @Test
    void wrongArgumentsAreRefusedAndChangeNothing() {
        Budget budget = Budget.unlimited();
        assertThrows(NullPointerException.class, () -> new AutomatonBuilder(null));
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            assertThrows(IllegalStateException.class, () -> builder.addLabels(new int[1], 1));
            assertThrows(IllegalStateException.class, () -> builder.addBound(0, true, Ext.ZERO));
            assertThrows(IllegalArgumentException.class, () -> builder.addEdge(0, 0));
            builder.addLocation();
            assertThrows(IllegalStateException.class, () -> builder.addResets(new int[1], 1));
            assertThrows(IllegalStateException.class, () -> builder.setChannel(0, Automaton.Direction.SEND));
            assertThrows(IllegalArgumentException.class, () -> builder.addLabels(new int[] {-1}, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> builder.addLabels(new int[1], 2));
            assertThrows(IllegalArgumentException.class, () -> builder.addBound(-1, true, Ext.ZERO));
            assertThrows(IllegalArgumentException.class, () -> builder.addBound(0, true, Ext.of(-1)));
            assertThrows(IllegalArgumentException.class, () -> builder.addBound(0, true, Ext.POS_INF));
            assertThrows(IllegalArgumentException.class, () -> builder.addEdge(0, 1));
            builder.addEdge(0, 0);
            assertThrows(IllegalArgumentException.class, () -> builder.setTarget(0, 0), "it has a target");
            builder.setChannel(0, Automaton.Direction.SEND);
            assertThrows(IllegalStateException.class, () -> builder.setChannel(0, Automaton.Direction.SEND));
            assertEquals(736, builder.accountedBytes());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aNumberWithoutANameOrAnEdgeWithoutATargetIsRefusedAtTheEnd() {
        Budget budget = Budget.unlimited();
        List<Consumer<AutomatonBuilder>> additions = List.of(
                builder -> builder.addLabels(new int[] {0}, 1),
                builder -> builder.addBound(0, false, Ext.ONE),
                builder -> builder.addResets(new int[] {0}, 1),
                builder -> builder.addEmissions(new int[] {0}, 1),
                builder -> builder.setChannel(0, Automaton.Direction.EITHER),
                builder -> Automata.guard(builder, budget, Automata.compare(0, Comparison.EQUAL, Ext.ONE)),
                AutomatonBuilder::addLocation);
        for (Consumer<AutomatonBuilder> addition : additions) {
            try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
                builder.addLocation();
                builder.addEdge(0, 0);
                addition.accept(builder);
                assertThrows(IllegalArgumentException.class, () -> buildOneLocation(builder, budget));
                assertTrue(builder.isClosed());
            }
        }
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            builder.addLocation();
            builder.addEdge(0, AutomatonBuilder.NO_TARGET);
            assertThrows(IllegalStateException.class, () -> buildOneLocation(builder, budget));
            assertThrows(IllegalStateException.class, builder::addLocation, "the builder is closed");
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void everyRefusedRequestGivesEverythingBack() {
        MemoryFaults recording = MemoryFaults.recording();
        Automata.loop(recording.budget(), Ext.of(2)).close();
        int requests = recording.requests().size();
        assertTrue(requests > 20, "requests: " + requests);
        for (int k = 1; k <= requests; k++) {
            MemoryFaults faults = MemoryFaults.failingAt(k);
            assertThrows(LimitExceeded.class, () -> Automata.loop(faults.budget(), Ext.of(2)));
            assertEquals(0, faults.budget().accountedMemory(), "after request " + k);
        }
    }

    @Test
    void anErrorBeforeTheConstructionLeavesTheTextsWithTheirOwner() {
        Budget budget = Budget.unlimited();
        AutomatonBuilder builder = new AutomatonBuilder(budget);
        builder.addLocation();
        long textBytes = Automata.textBytes(ONE_LOCATION);
        try (Reservation texts = budget.reserve(textBytes)) {
            boolean[] moved = {false};
            AutomatonBuilder.constructionHook = () -> {
                moved[0] = texts.accountedBytes() == 0;
                throw new AssertionError("injected");
            };
            assertThrows(AssertionError.class,
                    () -> builder.build("A", ONE_LOCATION, Automaton.LocationForm.NUMBERED, 0, texts));
            assertTrue(moved[0], "the texts had moved to the automaton");
            assertTrue(builder.isClosed());
            assertEquals(textBytes, texts.accountedBytes());
            assertEquals(textBytes, budget.accountedMemory());
        }
    }

    @Test
    void textsThatAreNotAccountedAreRefused() {
        Budget budget = Budget.unlimited();
        try (AutomatonBuilder builder = new AutomatonBuilder(budget); Reservation texts = budget.reserve(1)) {
            builder.addLocation();
            assertThrows(IllegalArgumentException.class,
                    () -> builder.build("A", ONE_LOCATION, Automaton.LocationForm.NUMBERED, 0, texts));
            assertEquals(1, budget.accountedMemory());
        }
        Reservation closed = budget.reserve(0);
        closed.close();
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            builder.addLocation();
            assertThrows(IllegalStateException.class,
                    () -> builder.build("A", ONE_LOCATION, Automaton.LocationForm.NUMBERED, 0, closed));
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theConstructorAndTheBuildStopAtOnceOnAnInterruptedBudget() {
        Budget budget = Budget.unlimited();
        AutomatonBuilder builder = new AutomatonBuilder(budget);
        builder.addLocation();
        try (Reservation texts = budget.reserve(Automata.textBytes(ONE_LOCATION))) {
            budget.interrupt();
            assertThrows(Interrupted.class, () -> new AutomatonBuilder(budget));
            assertThrows(Interrupted.class,
                    () -> builder.build("A", ONE_LOCATION, Automaton.LocationForm.NUMBERED, 0, texts));
        }
        assertTrue(builder.isClosed());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theConstructorAndTheBuildStopAtOnceWhenTheTimeIsOver() {
        long[] now = {0};
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 1, () -> now[0]);
        AutomatonBuilder builder = new AutomatonBuilder(budget);
        builder.addLocation();
        try (Reservation texts = budget.reserve(Automata.textBytes(ONE_LOCATION))) {
            now[0] = 2;
            assertThrows(LimitExceeded.class, () -> new AutomatonBuilder(budget));
            assertThrows(LimitExceeded.class,
                    () -> builder.build("A", ONE_LOCATION, Automaton.LocationForm.NUMBERED, 0, texts));
        }
        assertTrue(builder.isClosed());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void longListsArePolledWhileTheyAreAdded() {
        long[] polls = {0};
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            builder.addLocation();
            builder.addEdge(0, 0);
            int[] zeros = new int[1_000_000];
            List<Runnable> additions = List.of(() -> builder.addLabels(zeros, zeros.length),
                    () -> builder.addResets(zeros, zeros.length), () -> builder.addEmissions(zeros, zeros.length));
            for (Runnable addition : additions) {
                long before = polls[0];
                addition.run();
                assertTrue(polls[0] - before >= 976, "polls: " + (polls[0] - before));
            }
        }
        assertEquals(0, budget.accountedMemory());
    }
}
