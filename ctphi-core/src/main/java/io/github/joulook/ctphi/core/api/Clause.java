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
 * A raw clause, as written: the pair of events {@code (e, f)} it is about, and its state formulas
 * and interval. Which atoms each formula admits, and whether {@code e} and {@code f} differ, are
 * static checks of the reader.
 */
public sealed interface Clause extends PropertyTerm {

    /**
     * Returns the first event of the pair.
     *
     * @return the event {@code e}
     */
    Name e();

    /**
     * Returns the second event of the pair.
     *
     * @return the event {@code f}
     */
    Name f();

    /**
     * {@code clauseI(e, f; formula)}: the formula holds in every reachable state.
     */
    final class ClauseI extends TreeNode implements Clause {

        private final Position position;
        private final Name e;
        private final Name f;
        private final BooleanFormula<StateAtom> formula;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param e the first event of the pair
         * @param f the second event of the pair
         * @param formula the state formula
         * @throws NullPointerException if a component is null
         */
        public ClauseI(Position position, Name e, Name f, BooleanFormula<StateAtom> formula) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(formula, "formula");
            this.position = position;
            this.e = e;
            this.f = f;
            this.formula = formula;
            this.hash = hashOf(ClauseI.class, position, e, f, formula);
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
         * Returns the first event of the pair.
         *
         * @return the first event of the pair
         */
        public Name e() {
            return e;
        }

        /**
         * Returns the second event of the pair.
         *
         * @return the second event of the pair
         */
        public Name f() {
            return f;
        }

        /**
         * Returns the state formula.
         *
         * @return the state formula
         */
        public BooleanFormula<StateAtom> formula() {
            return formula;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, e, f, formula};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code clauseI}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "clauseI";
        }
    }

    /**
     * {@code clauseR(e, f; trigger ...; skip ...; left ...; within ...; target ...)}.
     */
    final class ClauseR extends TreeNode implements Clause {

        private final Position position;
        private final Name e;
        private final Name f;
        private final BooleanFormula<StateAtom> trigger;
        private final BooleanFormula<StateAtom> skip;
        private final BooleanFormula<StateAtom> left;
        private final Interval within;
        private final BooleanFormula<StateAtom> target;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param e the first event of the pair
         * @param f the second event of the pair
         * @param trigger the formula after {@code trigger}
         * @param skip the formula after {@code skip}
         * @param left the formula after {@code left}
         * @param within the interval after {@code within}
         * @param target the formula after {@code target}
         * @throws NullPointerException if a component is null
         */
        public ClauseR(
                Position position, Name e, Name f, BooleanFormula<StateAtom> trigger, BooleanFormula<StateAtom> skip,
                BooleanFormula<StateAtom> left, Interval within, BooleanFormula<StateAtom> target) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(trigger, "trigger");
            PropertyArgs.nonNull(skip, "skip");
            PropertyArgs.nonNull(left, "left");
            PropertyArgs.nonNull(within, "within");
            PropertyArgs.nonNull(target, "target");
            this.position = position;
            this.e = e;
            this.f = f;
            this.trigger = trigger;
            this.skip = skip;
            this.left = left;
            this.within = within;
            this.target = target;
            this.hash = hashOf(ClauseR.class, position, e, f, trigger, skip, left, within, target);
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
         * Returns the first event of the pair.
         *
         * @return the first event of the pair
         */
        public Name e() {
            return e;
        }

        /**
         * Returns the second event of the pair.
         *
         * @return the second event of the pair
         */
        public Name f() {
            return f;
        }

        /**
         * Returns the formula after {@code trigger}.
         *
         * @return the formula after {@code trigger}
         */
        public BooleanFormula<StateAtom> trigger() {
            return trigger;
        }

        /**
         * Returns the formula after {@code skip}.
         *
         * @return the formula after {@code skip}
         */
        public BooleanFormula<StateAtom> skip() {
            return skip;
        }

        /**
         * Returns the formula after {@code left}.
         *
         * @return the formula after {@code left}
         */
        public BooleanFormula<StateAtom> left() {
            return left;
        }

        /**
         * Returns the interval after {@code within}.
         *
         * @return the interval after {@code within}
         */
        public Interval within() {
            return within;
        }

        /**
         * Returns the formula after {@code target}.
         *
         * @return the formula after {@code target}
         */
        public BooleanFormula<StateAtom> target() {
            return target;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, e, f, trigger, skip, left, within, target};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code clauseR}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "clauseR";
        }
    }

    /**
     * {@code clauseS(e, f; trigger ...; skip ...; within ...)}.
     */
    final class ClauseS extends TreeNode implements Clause {

        private final Position position;
        private final Name e;
        private final Name f;
        private final BooleanFormula<StateAtom> trigger;
        private final BooleanFormula<StateAtom> skip;
        private final Interval within;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param e the first event of the pair
         * @param f the second event of the pair
         * @param trigger the formula after {@code trigger}
         * @param skip the formula after {@code skip}
         * @param within the interval after {@code within}
         * @throws NullPointerException if a component is null
         */
        public ClauseS(
                Position position, Name e, Name f, BooleanFormula<StateAtom> trigger, BooleanFormula<StateAtom> skip,
                Interval within) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(trigger, "trigger");
            PropertyArgs.nonNull(skip, "skip");
            PropertyArgs.nonNull(within, "within");
            this.position = position;
            this.e = e;
            this.f = f;
            this.trigger = trigger;
            this.skip = skip;
            this.within = within;
            this.hash = hashOf(ClauseS.class, position, e, f, trigger, skip, within);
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
         * Returns the first event of the pair.
         *
         * @return the first event of the pair
         */
        public Name e() {
            return e;
        }

        /**
         * Returns the second event of the pair.
         *
         * @return the second event of the pair
         */
        public Name f() {
            return f;
        }

        /**
         * Returns the formula after {@code trigger}.
         *
         * @return the formula after {@code trigger}
         */
        public BooleanFormula<StateAtom> trigger() {
            return trigger;
        }

        /**
         * Returns the formula after {@code skip}.
         *
         * @return the formula after {@code skip}
         */
        public BooleanFormula<StateAtom> skip() {
            return skip;
        }

        /**
         * Returns the interval after {@code within}.
         *
         * @return the interval after {@code within}
         */
        public Interval within() {
            return within;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, e, f, trigger, skip, within};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code clauseS}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "clauseS";
        }
    }
}
