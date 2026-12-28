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

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.AutomatonBuilder;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.List;
import java.util.stream.Stream;

/** Networks made without a reader, also such as no reader accepts. */
public final class HandMadeNetworks {

    private HandMadeNetworks() {
    }

    /**
     * Returns an automaton without clocks and channels whose first location is the initial one, with an
     * edge from each location to the next. The first edge emits all events, in reverse order and each
     * twice, and the first location has all propositions.
     *
     * @param budget the budget
     * @param name the name of the automaton
     * @param events the events, which the network lists in this order
     * @param propositions the propositions
     * @param locations the names of the locations
     * @return the automaton
     */
    public static Automaton chain(Budget budget, String name, List<String> events, List<String> propositions,
            String... locations) {
        return chain(budget, name, Automaton.LocationForm.NAMED, events, propositions, locations);
    }

    /**
     * Returns an automaton as {@link #chain(Budget, String, List, List, String...)} with names or numbers
     * of locations.
     *
     * @param budget the budget
     * @param name the name of the automaton
     * @param form what the locations are written as
     * @param events the events, which the network lists in this order
     * @param propositions the propositions
     * @param locations the names or numbers of the locations
     * @return the automaton
     */
    public static Automaton chain(Budget budget, String name, Automaton.LocationForm form, List<String> events,
            List<String> propositions, String... locations) {
        AutomatonBuilder.Tables tables = new AutomatonBuilder.Tables(List.of(), List.of(), events, propositions,
                List.of(locations));
        long bytes = Stream.of(events, propositions, tables.locations()).flatMap(List::stream)
                .mapToLong(text -> Dtg.nameBytes(text.length())).sum();
        try (AutomatonBuilder builder = new AutomatonBuilder(budget); Reservation texts = budget.reserve(bytes)) {
            for (int i = 0; i < locations.length; i++) {
                builder.addLocation();
                if (i == 0) {
                    builder.addLabels(numbers(propositions.size(), 1), propositions.size());
                }
            }
            for (int i = 1; i < locations.length; i++) {
                builder.addEdge(i - 1, i);
                if (i == 1) {
                    builder.addEmissions(numbers(events.size(), 2), 2 * events.size());
                }
            }
            return builder.build(name, tables, form, 0, texts);
        }
    }

    /** Returns the numbers below {@code count} in decreasing order, each {@code times} times. */
    private static int[] numbers(int count, int times) {
        int[] numbers = new int[count * times];
        for (int i = 0; i < numbers.length; i++) {
            numbers[i] = count - 1 - i / times;
        }
        return numbers;
    }

    /**
     * Returns the declaration of a network, which holds the automata.
     *
     * @param budget the budget
     * @param automata the automata
     * @return the declaration
     */
    public static NetworkDeclaration network(Budget budget, Automaton... automata) {
        return NetworkDeclaration.of(new Name("N", new Position(1, 1)), "m.ctm", List.of(automata),
                new NetworkDeclaration.ExtraNames(List.of(), List.of(), List.of()), budget);
    }
}
