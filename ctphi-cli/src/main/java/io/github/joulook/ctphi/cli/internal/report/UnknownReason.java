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

package io.github.joulook.ctphi.cli.internal.report;

import java.util.List;

/**
 * One reason why a completed check is UNKNOWN. A check states every reason that contributed an
 * unknown value to its combination: {@link Budget} first, then {@link DistinctTimestamps}.
 */
public sealed interface UnknownReason permits UnknownReason.Budget, UnknownReason.DistinctTimestamps {

    /**
     * Returns the name of the reason in reports.
     *
     * @return {@code budget} or {@code distinct-event-timestamps-required}
     */
    String id();

    /**
     * Clauses have the value {@code ?} because the budget given in the property is below the lag
     * bound of some event pairs.
     *
     * @param pairs the event pairs whose budget was not sufficient and whose clauses have the value
     *     {@code ?}, each once; not empty
     * @param clauses the jobs of the clauses with the value {@code ?}, each once; not empty
     */
    record Budget(List<EventPair> pairs, List<String> clauses) implements UnknownReason {

        /**
         * Checks the components and copies the lists.
         *
         * @param pairs the event pairs whose budget was not sufficient, each once; not empty
         * @param clauses the jobs of the clauses with the value {@code ?}, each once; not empty
         * @throws NullPointerException if a list or an element is null
         * @throws IllegalArgumentException if a list is empty or repeats an element
         */
        public Budget {
            pairs = Args.copy(pairs, "pairs");
            clauses = Args.copy(clauses, "clauses");
            if (pairs.isEmpty() || clauses.isEmpty()) {
                throw new IllegalArgumentException("a budget reason names its pairs and its clauses");
            }
            Args.distinct(pairs, "the pairs of a budget reason");
            Args.distinct(clauses, "the clauses of a budget reason");
        }

        @Override
        public String id() {
            return "budget";
        }
    }

    /**
     * Members of the combination have the value {@code ?} because their distinct-timestamps
     * prechecks failed.
     *
     * @param events exactly the events whose precheck failed, each once; not empty
     */
    record DistinctTimestamps(List<String> events) implements UnknownReason {

        /**
         * Checks the component and copies the list.
         *
         * @param events the events whose precheck failed, each once; not empty
         * @throws NullPointerException if {@code events} or an element is null
         * @throws IllegalArgumentException if {@code events} is empty or repeats an event
         */
        public DistinctTimestamps {
            events = Args.copy(events, "events");
            if (events.isEmpty()) {
                throw new IllegalArgumentException("a distinct-timestamps reason names its events");
            }
            Args.distinct(events, "the events of a distinct-timestamps reason");
        }

        @Override
        public String id() {
            return Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED.id();
        }
    }

    /**
     * An event pair of the compiled check, named by its two events.
     *
     * @param first the first event
     * @param second the second event
     */
    record EventPair(String first, String second) {

        /**
         * Checks the components.
         *
         * @param first the first event
         * @param second the second event
         * @throws NullPointerException if an event is null
         */
        public EventPair {
            Args.nonNull(first, "first");
            Args.nonNull(second, "second");
        }
    }
}
