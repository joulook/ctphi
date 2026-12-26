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

/**
 * One declaration of a model: its kind, its name at its position, and the file that declares it, or
 * the first of them for a network whose automata each have a file. A declaration holds accounted
 * memory, which {@link #close} gives back.
 */
public sealed interface ModelDeclaration extends Accounted
        permits DtgDeclaration, InvalidDeclaration, NetworkDeclaration, UnavailableDeclaration {

    /** The kinds of declaration of a model file. */
    enum Kind {
        /** A discrete timed graph, written {@code dtg}. */
        DTG("dtg"),
        /** A network of timed automata, written {@code network}. */
        NETWORK("network"),
        /** A register graph, written {@code rdtg}. */
        RDTG("rdtg");

        private final String keyword;

        Kind(String keyword) {
            this.keyword = keyword;
        }

        /**
         * Returns the keyword that begins a declaration of this kind.
         *
         * @return the keyword
         */
        public String keyword() {
            return keyword;
        }
    }

    /**
     * Returns the kind of the declaration.
     *
     * @return the kind
     */
    Kind kind();

    /**
     * Returns the name of the declaration, at its position.
     *
     * @return the name
     */
    Name name();

    /**
     * Returns the path of the file that declares it, as given on the command line.
     *
     * @return the path
     */
    String file();
}
