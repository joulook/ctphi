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

package io.github.joulook.ctphi.frontend.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.AutomatonBuilder;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the arguments of the composer and of its result, on networks made by hand. */
class NetworkComposerTest {

    private final Budget budget = Budget.unlimited();

    private NetworkDeclaration small() {
        return HandMadeNetworks.network(budget, HandMadeNetworks.chain(budget, "A", List.of(), List.of(), "l", "m"),
                HandMadeNetworks.chain(budget, "B", List.of(), List.of(), "l"));
    }

    @Test
    void nullAndAClosedNetworkAreRefused() {
        NetworkDeclaration declaration = small();
        assertThrows(NullPointerException.class, () -> NetworkComposer.compose(null, budget));
        assertThrows(NullPointerException.class, () -> NetworkComposer.compose(declaration.network(), null));
        declaration.close();
        assertThrows(IllegalStateException.class, () -> NetworkComposer.compose(declaration.network(), budget));
        assertEquals(0, budget.accountedMemory());
        assertEquals(0, budget.claimedStates());
    }

    private void refused(String meanings, List<String> events, List<String> propositions, String... locations) {
        try (NetworkDeclaration declaration = HandMadeNetworks.network(budget,
                HandMadeNetworks.chain(budget, "A", events, propositions, locations))) {
            long before = budget.accountedMemory();
            Exception refusal = assertThrows(IllegalArgumentException.class,
                    () -> NetworkComposer.compose(declaration.network(), budget));
            assertTrue(refusal.getMessage().endsWith("is the name of " + meanings), refusal.getMessage());
            assertEquals(before, budget.accountedMemory());
            assertEquals(0, budget.claimedStates());
            assertFalse(declaration.network().isClosed());
        }
    }

    @Test
    void anEventWithTheNameOfALocationOrPropositionIsRefused() {
        refused("an event and a location", List.of("a", "l"), List.of(), "k", "l");
        refused("an event and a proposition", List.of("a", "p"), List.of("q", "p"), "k", "l");
    }

    @Test
    void aLocationWithTheNameOfAPropositionIsRefused() {
        refused("a location and a proposition", List.of(), List.of("l"), "l");
    }

    @Test
    void oneLocationNameInTwoAutomataIsOneProposition() {
        try (NetworkDeclaration declaration = small();
                ComposedGraph composed = NetworkComposer.compose(declaration.network(), budget)) {
            Dtg graph = composed.graph();
            assertEquals(List.of("l", "m"), List.of(graph.propositionName(0), graph.propositionName(1)));
            assertEquals(2, graph.propositionCount());
            assertEquals(0, composed.eventCount());
            assertEquals(2, graph.stateCount());
            assertEquals(3, graph.edgeCount());
            assertEquals(List.of(0), label(graph, 0));
            assertEquals(List.of(0, 1), label(graph, 1));
            assertEquals(List.of(0, 1, 1), List.of(graph.target(0), graph.target(1), graph.target(2)));
            assertEquals(List.of(true, false, true),
                    List.of(composed.isTick(0), composed.isTick(1), composed.isTick(2)));
            int origin = composed.firstOrigin(1);
            assertEquals(List.of(0, 0, -1, -1, -1), List.of(composed.automatonOf(origin), composed.edgeOf(origin),
                    composed.partnerAutomatonOf(origin), composed.partnerEdgeOf(origin),
                    composed.nextOrigin(1, origin)));
            assertEquals(-1, composed.firstOrigin(0));
            assertEquals(1, composed.location(1, 0));
            assertEquals(0, composed.location(1, 1));
            assertEquals(2, composed.automatonCount());
            assertEquals(0, composed.clockCount());
        }
    }

    private static List<Integer> label(Dtg graph, int state) {
        List<Integer> elements = new ArrayList<>();
        for (int i = 0; i < graph.labelSize(graph.label(state)); i++) {
            elements.add(graph.labelElement(graph.label(state), i));
        }
        return elements;
    }

    @Test
    void eventsInAnyOrderAndRepeatedAreASet() {
        List<String> events = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            events.add("e" + i);
        }
        try (NetworkDeclaration declaration = HandMadeNetworks.network(budget,
                HandMadeNetworks.chain(budget, "A", events, List.of(), "l", "m"));
                ComposedGraph composed = NetworkComposer.compose(declaration.network(), budget)) {
            assertEquals(100, composed.eventCount());
            List<Integer> label = label(composed.graph(), 1);
            assertEquals(101, label.size());
            for (int i = 0; i < 100; i++) {
                assertEquals(i, label.get(i));
            }
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void wrongNumbersAreRefused() {
        try (NetworkDeclaration declaration = small();
                ComposedGraph composed = NetworkComposer.compose(declaration.network(), budget)) {
            assertThrows(IndexOutOfBoundsException.class, () -> composed.location(2, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.location(-1, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.location(0, 2));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.clockValue(0, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.clockCap(0));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.isTick(3));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.firstOrigin(-1));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.nextOrigin(1, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.automatonOf(1));
            assertThrows(IndexOutOfBoundsException.class, () -> composed.edgeOf(-1));
        }
    }

    @Test
    void theStateOfAnInvalidStartHasNoLocationsAndValues() {
        Automaton automaton;
        AutomatonBuilder.Tables tables = new AutomatonBuilder.Tables(List.of("x"), List.of(), List.of(), List.of(),
                List.of("l"));
        try (AutomatonBuilder builder = new AutomatonBuilder(budget);
                Reservation texts = budget.reserve(2 * Dtg.nameBytes(1))) {
            builder.addLocation();
            builder.addBound(0, true, Ext.ZERO);
            automaton = builder.build("A", tables, Automaton.LocationForm.NAMED, 0, texts);
        }
        try (NetworkDeclaration declaration = HandMadeNetworks.network(budget, automaton);
                ComposedGraph composed = NetworkComposer.compose(declaration.network(), budget)) {
            assertTrue(composed.invalidStart());
            assertFalse(composed.closedConstraints());
            assertThrows(IllegalStateException.class, () -> composed.location(0, 0));
            assertThrows(IllegalStateException.class, () -> composed.clockValue(0, 0));
            assertEquals(1, composed.clockCap(0));
        }
    }
}
