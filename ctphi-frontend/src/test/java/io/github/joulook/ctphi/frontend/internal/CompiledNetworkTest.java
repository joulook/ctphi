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

package io.github.joulook.ctphi.frontend.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.frontend.api.HandMadeNetworks;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Tests what the tables of a compiled network and of its sets of events account. */
class CompiledNetworkTest {

    private final Budget budget = Budget.unlimited();
    private final Budget.Meter meter = budget.meter();

    private NetworkDeclaration network(Automaton.LocationForm form, int events, String... locations) {
        List<String> names = IntStream.range(0, events).mapToObj(i -> "e" + i).toList();
        return HandMadeNetworks.network(budget,
                HandMadeNetworks.chain(budget, "A", form, names, List.of(), locations));
    }

    @Test
    void theTablesOfAnAutomatonWithThreeLocations() {
        for (Automaton.LocationForm form : Automaton.LocationForm.values()) {
            try (NetworkDeclaration declaration = network(form, 0, "0", "1", "2");
                    Reservation storage = budget.reserve(0);
                    Reservation kept = budget.reserve(0);
                    Reservation sets = budget.reserve(0);
                    DtgBuilder builder = new DtgBuilder(budget)) {
                CompiledNetwork compiled = new CompiledNetwork(declaration.network(), new EventSets(sets, meter, 1),
                        builder, storage, kept, meter);
                assertEquals(3, compiled.location(0, 3));
                // The first locations of the automaton and after it; then the blocks and directories of the edges,
                // the locations, the edges by source and the ends of the lists of receivers. No name is left.
                assertEquals(16 + 8 + 4 * (80 + 80), storage.accountedBytes(), form.name());
                assertEquals(8, kept.accountedBytes(), form.name());
            }
        }
        assertEquals(0, budget.accountedMemory());
    }

    /** Returns what the event sets account after the sets of the two networks were made. */
    private long eventSets(NetworkDeclaration first, NetworkDeclaration second) {
        try (Reservation storage = budget.reserve(0)) {
            EventSets sets = new EventSets(storage, meter, 1);
            assertEquals(1, sets.emitted(first.network(), 0, 0));
            assertEquals(2, sets.emitted(second.network(), 0, 0));
            return storage.accountedBytes();
        }
    }

    @Test
    void largerRoomForEventsReplacesTheOneBefore() {
        try (NetworkDeclaration small = network(Automaton.LocationForm.NAMED, 1, "l", "m");
                NetworkDeclaration large = network(Automaton.LocationForm.NAMED, 20, "l", "m")) {
            // The room grows only when the small set comes first.
            assertEquals(eventSets(large, small), eventSets(small, large));
        }
    }
}
