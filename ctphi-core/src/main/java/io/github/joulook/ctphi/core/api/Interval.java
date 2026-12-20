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
 * An interval of a property as it is written: the keyword {@code empty}, or two bounds, each open
 * or closed. An infinite bound is always open. The bounds are not compared here: an interval whose
 * lower bound exceeds its upper bound is kept as written, for the static checks of the reader.
 */
public sealed interface Interval extends Positioned {

    /**
     * The interval written with the keyword {@code empty}.
     *
     * @param position the position of the keyword
     */
    record Empty(Position position) implements Interval {

        /**
         * Checks the component.
         *
         * @param position the position of the keyword
         * @throws NullPointerException if {@code position} is null
         */
        public Empty {
            PropertyArgs.nonNull(position, "position");
        }
    }

    /**
     * An interval written with two bounds, for example {@code [0, 5)} or {@code (-inf, 3]}.
     */
    final class Bounded extends TreeNode implements Interval {

        private final Position position;
        private final Literal lower;
        private final boolean lowerClosed;
        private final Literal upper;
        private final boolean upperClosed;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the opening bracket or parenthesis
         * @param lower the lower bound: an integer, or {@code -inf}
         * @param lowerClosed whether the lower bound belongs to the interval
         * @param upper the upper bound: an integer, or {@code +inf}
         * @param upperClosed whether the upper bound belongs to the interval
         * @throws NullPointerException if {@code position}, {@code lower} or {@code upper} is null
         * @throws IllegalArgumentException if {@code lower} is {@code +inf} or {@code upper} is
         *     {@code -inf}, or an infinite bound is closed
         */
        public Bounded(Position position, Literal lower, boolean lowerClosed, Literal upper, boolean upperClosed) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            if (lowerClosed && !lower.value().isFinite() || upperClosed && !upper.value().isFinite()) {
                throw new IllegalArgumentException("an infinite bound is open");
            }
            this.position = position;
            this.lower = lower;
            this.lowerClosed = lowerClosed;
            this.upper = upper;
            this.upperClosed = upperClosed;
            this.hash = hashOf(Bounded.class, position, lower, lowerClosed, upper, upperClosed);
        }

        /**
         * Returns the position of the opening bracket or parenthesis.
         *
         * @return the position of the opening bracket or parenthesis
         */
        @Override
        public Position position() {
            return position;
        }

        /**
         * Returns the lower bound: an integer, or {@code -inf}.
         *
         * @return the lower bound: an integer, or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns whether the lower bound belongs to the interval, written {@code [}.
         *
         * @return whether the lower bound belongs to the interval, written {@code [}
         */
        public boolean lowerClosed() {
            return lowerClosed;
        }

        /**
         * Returns the upper bound: an integer, or {@code +inf}.
         *
         * @return the upper bound: an integer, or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        /**
         * Returns whether the upper bound belongs to the interval, written {@code ]}.
         *
         * @return whether the upper bound belongs to the interval, written {@code ]}
         */
        public boolean upperClosed() {
            return upperClosed;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, lower, lowerClosed, upper, upperClosed};
        }

        @Override
        int storedHash() {
            return hash;
        }
    }
}
