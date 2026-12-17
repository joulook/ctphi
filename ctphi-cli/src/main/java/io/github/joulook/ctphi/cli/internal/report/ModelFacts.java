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
 * The facts about a completely built model that a report states.
 *
 * <p>The sizes are those of the graph the checks run on: the discrete timed graph itself, the
 * composed graph of a network, or the register graph.
 *
 * @param name the name of the model
 * @param kind the kind of the model
 * @param states the number of states
 * @param edges the number of edges
 * @param closed for a network, whether it is closed; {@code null} for the other kinds, to which
 *     closedness does not apply
 * @param invalidInit whether no initial state of the model is valid
 * @param components the names of the components of a network, in declaration order; empty for
 *     the other kinds
 */
public record ModelFacts(String name, Kind kind, long states, long edges, Boolean closed, boolean invalidInit,
        List<String> components) {

    /** The kinds of model. */
    public enum Kind {
        /** A discrete timed graph. */
        DTG("dtg"),
        /** A network of timed automata. */
        NETWORK("network"),
        /** A register graph. */
        RDTG("rdtg");

        private final String id;

        Kind(String id) {
            this.id = id;
        }

        /**
         * Returns the name of the kind as reports print it.
         *
         * @return {@code dtg}, {@code network} or {@code rdtg}
         */
        public String id() {
            return id;
        }
    }

    /**
     * Checks the components and copies the list.
     *
     * @param name the name of the model
     * @param kind the kind of the model
     * @param states the number of states
     * @param edges the number of edges
     * @param closed for a network, whether it is closed; {@code null} for the other kinds, to which
     *     closedness does not apply
     * @param invalidInit whether no initial state of the model is valid
     * @param components the names of the components of a network, in declaration order; empty for
     *     the other kinds
     * @throws NullPointerException if {@code name}, {@code kind} or {@code components}, or an
     *     element of {@code components}, is null
     * @throws IllegalArgumentException if a size is negative, {@code closed} is null for a network
     *     or given for another kind, or {@code components} is empty for a network or not empty for
     *     another kind
     */
    public ModelFacts {
        Args.nonNull(name, "name");
        Args.nonNull(kind, "kind");
        components = Args.copy(components, "components");
        if (states < 0 || edges < 0) {
            throw new IllegalArgumentException("negative size");
        }
        boolean network = kind == Kind.NETWORK;
        if ((closed != null) != network) {
            throw new IllegalArgumentException("closedness is given for networks and only for them");
        }
        if (components.isEmpty() == network) {
            throw new IllegalArgumentException("components are listed for networks and only for them");
        }
    }
}
