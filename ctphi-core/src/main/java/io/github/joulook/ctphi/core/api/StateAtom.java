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
 * An atom of the state formulas inside a raw clause, as written. Which atoms a part of a clause
 * admits is a static check of the reader.
 */
public sealed interface StateAtom extends Positioned {

    /**
     * {@code true} or {@code false}.
     *
     * @param position the position of the keyword
     * @param value the constant
     */
    record Constant(Position position, boolean value) implements StateAtom {

        /**
         * Creates the node, checking the component.
         *
         * @param position the position of the keyword
         * @param value the constant
         * @throws NullPointerException if {@code position} is null
         */
        public Constant {
            PropertyArgs.nonNull(position, "position");
        }
    }

    /**
     * A proposition or event named by an identifier.
     */
    final class Proposition extends TreeNode implements StateAtom {

        private final Name name;
        private final int hash;

        /**
         * Creates the node, checking the component.
         *
         * @param name the name
         * @throws NullPointerException if {@code name} is null
         */
        public Proposition(Name name) {
            PropertyArgs.nonNull(name, "name");
            this.name = name;
            this.hash = hashOf(Proposition.class, name);
        }

        /**
         * Returns the name.
         *
         * @return the name
         */
        public Name name() {
            return name;
        }

        @Override
        Object[] parts() {
            return new Object[] {name};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns the position of the name.
         *
         * @return the position
         */
        @Override
        public Position position() {
            return name.position();
        }
    }

    /**
     * {@code component@location}: a location of a component, written as one token.
     *
     * @param position the position of the token
     * @param component the name of the component
     * @param location the number of the location, a natural number
     */
    record Location(Position position, String component, Ext location) implements StateAtom {

        /**
         * Checks the components.
         *
         * @param position the position of the token
         * @param component the name of the component
         * @param location the number of the location, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if {@code component} is not a name or {@code location}
         *     is not a natural number
         */
        public Location {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(component, "component");
            PropertyArgs.nonNull(location, "location");
            if (!Name.isName(component)) {
                throw new IllegalArgumentException("component is not a name: '" + component + "'");
            }
            if (!location.isFinite() || location.signum() < 0) {
                throw new IllegalArgumentException("location is not a natural number: " + location);
            }
        }

        /**
         * Returns the atom as one token: the component, {@code @} and the location in decimal
         * without leading zeros.
         *
         * @return the text
         */
        public String text() {
            return component + "@" + location;
        }
    }

    /**
     * {@code #left comparison #right}: a comparison of the counts of two events.
     */
    final class CountComparison extends TreeNode implements StateAtom {

        private final Position position;
        private final Name left;
        private final Comparison comparison;
        private final Name right;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the first {@code #}
         * @param left the event on the left
         * @param comparison the comparison
         * @param right the event on the right
         * @throws NullPointerException if a component is null
         */
        public CountComparison(Position position, Name left, Comparison comparison, Name right) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(left, "left");
            PropertyArgs.nonNull(comparison, "comparison");
            PropertyArgs.nonNull(right, "right");
            this.position = position;
            this.left = left;
            this.comparison = comparison;
            this.right = right;
            this.hash = hashOf(CountComparison.class, position, left, comparison, right);
        }

        /**
         * Returns the position of the first {@code #}.
         *
         * @return the position of the first {@code #}
         */
        @Override
        public Position position() {
            return position;
        }

        /**
         * Returns the event on the left.
         *
         * @return the event on the left
         */
        public Name left() {
            return left;
        }

        /**
         * Returns the comparison.
         *
         * @return the comparison
         */
        public Comparison comparison() {
            return comparison;
        }

        /**
         * Returns the event on the right.
         *
         * @return the event on the right
         */
        public Name right() {
            return right;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, left, comparison, right};
        }

        @Override
        int storedHash() {
            return hash;
        }
    }

    /**
     * {@code #event comparison $x}: a comparison of the count of an event with the frozen value.
     */
    final class FreezeComparison extends TreeNode implements StateAtom {

        private final Position position;
        private final Name event;
        private final Comparison comparison;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the {@code #}
         * @param event the event
         * @param comparison the comparison
         * @throws NullPointerException if a component is null
         */
        public FreezeComparison(Position position, Name event, Comparison comparison) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(comparison, "comparison");
            this.position = position;
            this.event = event;
            this.comparison = comparison;
            this.hash = hashOf(FreezeComparison.class, position, event, comparison);
        }

        /**
         * Returns the position of the {@code #}.
         *
         * @return the position of the {@code #}
         */
        @Override
        public Position position() {
            return position;
        }

        /**
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the comparison.
         *
         * @return the comparison
         */
        public Comparison comparison() {
            return comparison;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, comparison};
        }

        @Override
        int storedHash() {
            return hash;
        }
    }
}
