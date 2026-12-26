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
 * An atom of the guard of an edge of an {@link Automaton}: a constant, or the comparison of a clock
 * with a constant.
 */
public sealed interface GuardAtom extends Positioned {

    /**
     * Returns the bytes accounted for this atom: its object and its position, and for a comparison
     * the number it compares with. The reference to the atom belongs to the formula that holds it.
     *
     * @return the bytes
     */
    long estimatedBytes();

    /**
     * A constant.
     *
     * @param value the truth value
     * @param position the position of the constant
     */
    record Constant(boolean value, Position position) implements GuardAtom {

        /**
         * Checks the components.
         *
         * @param value the truth value
         * @param position the position of the constant
         * @throws NullPointerException if {@code position} is null
         */
        public Constant {
            PropertyArgs.nonNull(position, "position");
        }

        @Override
        public long estimatedBytes() {
            return OBJECT_BYTES;
        }
    }

    /**
     * The comparison of a clock with a natural number.
     *
     * @param clock the number of the clock in its automaton
     * @param comparison the comparison, the clock on its left
     * @param constant the constant
     * @param position the position of the clock
     */
    record ClockComparison(int clock, Comparison comparison, Ext constant, Position position) implements GuardAtom {

        /**
         * Checks the components.
         *
         * @param clock the number of the clock in its automaton
         * @param comparison the comparison, the clock on its left
         * @param constant the constant
         * @param position the position of the clock
         * @throws NullPointerException if an argument is null
         * @throws IllegalArgumentException if {@code clock} is negative or {@code constant} is not a
         *     natural number
         */
        public ClockComparison {
            PropertyArgs.nonNull(comparison, "comparison");
            PropertyArgs.nonNull(constant, "constant");
            PropertyArgs.nonNull(position, "position");
            if (clock < 0) {
                throw new IllegalArgumentException("a negative clock number: " + clock);
            }
            if (!constant.isFinite() || constant.signum() < 0) {
                throw new IllegalArgumentException("not a natural number: " + constant);
            }
        }

        @Override
        public long estimatedBytes() {
            return OBJECT_BYTES + constantBytes(constant);
        }
    }

    /** The estimate of an atom's object and position. */
    long OBJECT_BYTES = 48 + 32;

    /**
     * Returns the bytes accounted for a finite constant of an automaton: the number's object, and
     * the value it holds if that is beyond {@code long}.
     *
     * @param constant the constant
     * @return the bytes
     * @throws NullPointerException if {@code constant} is null
     */
    static long constantBytes(Ext constant) {
        PropertyArgs.nonNull(constant, "constant");
        return 32 + (constant.fitsLong() ? 0 : Dtg.valueBytes(constant.bigIntegerValue()));
    }
}
