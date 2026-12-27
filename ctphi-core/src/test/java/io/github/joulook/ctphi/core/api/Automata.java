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

import java.util.List;

/** Automata made by hand for the tests of the automata and networks. */
final class Automata {

    private static final Position AT = new Position(1, 1);

    private Automata() {
    }

    /** Returns the comparison of a clock with a constant, at a fixed position. */
    static GuardAtom compare(int clock, Comparison comparison, Ext constant) {
        return new GuardAtom.ClockComparison(clock, comparison, constant, AT);
    }

    /** Returns the bytes of the texts of the tables, as a reader accounts them. */
    static long textBytes(AutomatonBuilder.Tables tables) {
        long sum = 0;
        for (List<String> table : List.of(tables.clocks(), tables.channels(), tables.events(),
                tables.propositions(), tables.locations())) {
            for (String text : table) {
                sum += Dtg.nameBytes(text);
            }
        }
        return sum;
    }

    /** Builds the automaton, with the texts of its tables in a reservation of their own. */
    static Automaton build(AutomatonBuilder builder, Budget budget, String name, AutomatonBuilder.Tables tables,
            Automaton.LocationForm form) {
        try (Reservation texts = budget.reserve(textBytes(tables))) {
            return builder.build(name, tables, form, 0, texts);
        }
    }

    /** Gives the last edge a guard of one atom, accounted as its caller must. */
    static void guard(AutomatonBuilder builder, Budget budget, GuardAtom atom) {
        try (Reservation accounted = budget.reserve(atom.estimatedBytes())) {
            builder.setGuard(BooleanFormula.of(atom, accounted, budget.meter()), accounted);
        }
    }

    /**
     * Returns an automaton with one clock c and one location 0 with the bound c at most 3, and one
     * loop with the guard c at least {@code constant}, the event and channel go, and the reset of c.
     */
    static Automaton loop(Budget budget, Ext constant) {
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            builder.addLocation();
            builder.addBound(0, false, Ext.of(3));
            builder.addEdge(0, 0);
            guard(builder, budget, compare(0, Comparison.GREATER_OR_EQUAL, constant));
            builder.setChannel(0, Automaton.Direction.EITHER);
            builder.addResets(new int[] {0}, 1);
            builder.addEmissions(new int[] {0}, 1);
            return build(builder, budget, "A", new AutomatonBuilder.Tables(List.of("c"), List.of("go"),
                    List.of("go"), List.of(), List.of("0")), Automaton.LocationForm.NUMBERED);
        }
    }

    /** Returns an automaton with one location and one loop on the channel and event {@code go}. */
    static Automaton partner(Budget budget, String name, Automaton.Direction direction) {
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            builder.addLocation();
            builder.addEdge(0, 0);
            builder.setChannel(0, direction);
            builder.addEmissions(new int[] {0}, 1);
            return build(builder, budget, name, new AutomatonBuilder.Tables(List.of(), List.of("go"),
                    List.of("go"), List.of(), List.of("0")), Automaton.LocationForm.NUMBERED);
        }
    }
}
