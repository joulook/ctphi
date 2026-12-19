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
 * An option of a check, as written between its name and its formula. The position of an option
 * is that of its keyword. Whether an option is repeated, or fits the model, is a static check of
 * the reader.
 */
public sealed interface CheckOption extends Positioned {

    /**
     * Returns the keyword that begins the option, for example {@code time}.
     *
     * @return the keyword
     */
    String keyword();

    /**
     * {@code time integer} or {@code time dense}.
     *
     * @param position the position of the keyword
     * @param mode the time domain
     * @param modePosition the position of the word after the keyword
     */
    record Time(Position position, Mode mode, Position modePosition) implements CheckOption {

        /** The time domains. */
        public enum Mode {
            /** {@code integer}. */
            INTEGER,
            /** {@code dense}. */
            DENSE
        }

        /**
         * Checks the components.
         *
         * @param position the position of the keyword
         * @param mode the time domain
         * @param modePosition the position of the word after the keyword
         * @throws NullPointerException if a component is null
         */
        public Time {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(mode, "mode");
            PropertyArgs.nonNull(modePosition, "modePosition");
        }

        /**
         * Returns {@code time}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "time";
        }
    }

    /**
     * {@code backend obs}, {@code backend lbl} or {@code backend both}.
     *
     * @param position the position of the keyword
     * @param engine the engine
     */
    record Backend(Position position, Engine engine) implements CheckOption {

        /** The engines. */
        public enum Engine {
            /** {@code obs}. */
            OBS,
            /** {@code lbl}. */
            LBL,
            /** {@code both}. */
            BOTH
        }

        /**
         * Checks the components.
         *
         * @param position the position of the keyword
         * @param engine the engine
         * @throws NullPointerException if a component is null
         */
        public Backend {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(engine, "engine");
        }

        /**
         * Returns {@code backend}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "backend";
        }
    }

    /**
     * {@code budget (e, f) amount}: the labelling budget of a pair of events.
     */
    final class LabellingBudget extends TreeNode implements CheckOption {

        private final Position position;
        private final Name e;
        private final Name f;
        private final Literal amount;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param e the first event
         * @param f the second event
         * @param amount the budget, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if {@code amount} is not a natural number
         */
        public LabellingBudget(Position position, Name e, Name f, Literal amount) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(amount, "amount");
            PropertyArgs.requireNatural(amount, "amount");
            this.position = position;
            this.e = e;
            this.f = f;
            this.amount = amount;
            this.hash = hashOf(LabellingBudget.class, position, e, f, amount);
        }

        /**
         * Returns the position of the keyword.
         *
         * @return the position of the keyword
         */
        @Override
        public Position position() {
            return position;
        }

        /**
         * Returns the first event.
         *
         * @return the first event
         */
        public Name e() {
            return e;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name f() {
            return f;
        }

        /**
         * Returns the budget, a natural number.
         *
         * @return the budget, a natural number
         */
        public Literal amount() {
            return amount;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, e, f, amount};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code budget}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "budget";
        }
    }

    /**
     * {@code kleene}.
     *
     * @param position the position of the keyword
     */
    record Kleene(Position position) implements CheckOption {

        /**
         * Checks the component.
         *
         * @param position the position of the keyword
         * @throws NullPointerException if {@code position} is null
         */
        public Kleene {
            PropertyArgs.nonNull(position, "position");
        }

        /**
         * Returns {@code kleene}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "kleene";
        }
    }

    /**
     * {@code lms}.
     *
     * @param position the position of the keyword
     */
    record Lms(Position position) implements CheckOption {

        /**
         * Checks the component.
         *
         * @param position the position of the keyword
         * @throws NullPointerException if {@code position} is null
         */
        public Lms {
            PropertyArgs.nonNull(position, "position");
        }

        /**
         * Returns {@code lms}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "lms";
        }
    }

    /**
     * {@code reference nondecreasing} or {@code reference strict}.
     *
     * @param position the position of the keyword
     * @param mode the reference
     */
    record Reference(Position position, Mode mode) implements CheckOption {

        /** The references. */
        public enum Mode {
            /** {@code nondecreasing}. */
            NONDECREASING,
            /** {@code strict}. */
            STRICT
        }

        /**
         * Checks the components.
         *
         * @param position the position of the keyword
         * @param mode the reference
         * @throws NullPointerException if a component is null
         */
        public Reference {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(mode, "mode");
        }

        /**
         * Returns {@code reference}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "reference";
        }
    }

    /**
     * {@code names identity} or {@code names raw}.
     *
     * @param position the position of the keyword
     * @param mode the naming
     */
    record Names(Position position, Mode mode) implements CheckOption {

        /** The namings. */
        public enum Mode {
            /** {@code identity}. */
            IDENTITY,
            /** {@code raw}. */
            RAW
        }

        /**
         * Checks the components.
         *
         * @param position the position of the keyword
         * @param mode the naming
         * @throws NullPointerException if a component is null
         */
        public Names {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(mode, "mode");
        }

        /**
         * Returns {@code names}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "names";
        }
    }
}
