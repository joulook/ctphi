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

/**
 * A member of the property classes, as written in a property file: one class per keyword, with
 * the position of the keyword and its arguments in the order written, each at its own position.
 * The types fix only what the syntax fixes: natural numbers are not negative, lower bounds are
 * integers or {@code -inf}, upper bounds and tolerances are integers or {@code +inf}, and lists
 * that the syntax requires to be non-empty are. Conditions between arguments, such as distinct
 * events or a lower bound not above an upper bound, are static checks of the reader.
 */
public sealed interface Member extends PropertyTerm {

    /**
     * {@code sd(first, second, lower, upper)}.
     */
    final class Sd extends TreeNode implements Member {

        private final Position position;
        private final Name first;
        private final Name second;
        private final Literal lower;
        private final Literal upper;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param first the first event
         * @param second the second event
         * @param lower the lower bound, an integer or {@code -inf}
         * @param upper the upper bound, an integer or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Sd(Position position, Name first, Name second, Literal lower, Literal upper) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(first, "first");
            PropertyArgs.nonNull(second, "second");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            this.position = position;
            this.first = first;
            this.second = second;
            this.lower = lower;
            this.upper = upper;
            this.hash = hashOf(Sd.class, position, first, second, lower, upper);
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
        public Name first() {
            return first;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name second() {
            return second;
        }

        /**
         * Returns the lower bound, an integer or {@code -inf}.
         *
         * @return the lower bound, an integer or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, an integer or {@code +inf}.
         *
         * @return the upper bound, an integer or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, first, second, lower, upper};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code sd}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "sd";
        }
    }

    /**
     * {@code order(first, second)}.
     */
    final class Order extends TreeNode implements Member {

        private final Position position;
        private final Name first;
        private final Name second;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param first the first event
         * @param second the second event
         * @throws NullPointerException if a component is null
         */
        public Order(Position position, Name first, Name second) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(first, "first");
            PropertyArgs.nonNull(second, "second");
            this.position = position;
            this.first = first;
            this.second = second;
            this.hash = hashOf(Order.class, position, first, second);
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
        public Name first() {
            return first;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name second() {
            return second;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, first, second};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code order}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "order";
        }
    }

    /**
     * {@code strongsync(events; tolerance)}.
     */
    final class StrongSync extends TreeNode implements Member {

        private final Position position;
        private final List<Name> events;
        private final Literal tolerance;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param events the events, at least one, in the order written
         * @param tolerance the tolerance, a natural number or {@code +inf}
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty, or a number is of the wrong kind
         */
        public StrongSync(Position position, List<Name> events, Literal tolerance) {
            PropertyArgs.nonNull(position, "position");
            events = PropertyArgs.copy(events, "events");
            PropertyArgs.nonNull(tolerance, "tolerance");
            PropertyArgs.requireNotEmpty(events, "events");
            PropertyArgs.requireNaturalOrInfinity(tolerance, "tolerance");
            this.position = position;
            this.events = events;
            this.tolerance = tolerance;
            this.hash = hashOf(StrongSync.class, position, events, tolerance);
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
         * Returns the events, at least one, in the order written.
         *
         * @return the events, at least one, in the order written
         */
        public List<Name> events() {
            return events;
        }

        /**
         * Returns the tolerance, a natural number or {@code +inf}.
         *
         * @return the tolerance, a natural number or {@code +inf}
         */
        public Literal tolerance() {
            return tolerance;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, events, tolerance};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code strongsync}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "strongsync";
        }
    }

    /** An item of a rank conjunction, also written alone as a member. */
    sealed interface RankItem extends Member {
    }

    /**
     * {@code rank(g; e, f; interval)}.
     */
    final class Rank extends TreeNode implements RankItem {

        private final Position position;
        private final Name g;
        private final Name e;
        private final Name f;
        private final Interval interval;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param g the first event, before the semicolon
         * @param e the second event
         * @param f the third event
         * @param interval the signed interval
         * @throws NullPointerException if a component is null
         */
        public Rank(Position position, Name g, Name e, Name f, Interval interval) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(g, "g");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(interval, "interval");
            this.position = position;
            this.g = g;
            this.e = e;
            this.f = f;
            this.interval = interval;
            this.hash = hashOf(Rank.class, position, g, e, f, interval);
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
         * Returns the first event, before the semicolon.
         *
         * @return the first event, before the semicolon
         */
        public Name g() {
            return g;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name e() {
            return e;
        }

        /**
         * Returns the third event.
         *
         * @return the third event
         */
        public Name f() {
            return f;
        }

        /**
         * Returns the signed interval.
         *
         * @return the signed interval
         */
        public Interval interval() {
            return interval;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, g, e, f, interval};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code rank}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "rank";
        }
    }

    /**
     * {@code oblig(e -> f, interval)}.
     */
    final class Oblig extends TreeNode implements RankItem {

        private final Position position;
        private final Name e;
        private final Name f;
        private final Interval interval;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param e the event before the arrow
         * @param f the event after the arrow
         * @param interval the signed interval
         * @throws NullPointerException if a component is null
         */
        public Oblig(Position position, Name e, Name f, Interval interval) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(interval, "interval");
            this.position = position;
            this.e = e;
            this.f = f;
            this.interval = interval;
            this.hash = hashOf(Oblig.class, position, e, f, interval);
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
         * Returns the event before the arrow.
         *
         * @return the event before the arrow
         */
        public Name e() {
            return e;
        }

        /**
         * Returns the event after the arrow.
         *
         * @return the event after the arrow
         */
        public Name f() {
            return f;
        }

        /**
         * Returns the signed interval.
         *
         * @return the signed interval
         */
        public Interval interval() {
            return interval;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, e, f, interval};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code oblig}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "oblig";
        }
    }

    /**
     * {@code nn(e, f, interval)}.
     */
    final class Nn extends TreeNode implements RankItem {

        private final Position position;
        private final Name e;
        private final Name f;
        private final Interval interval;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param e the first event
         * @param f the second event
         * @param interval the signed interval
         * @throws NullPointerException if a component is null
         */
        public Nn(Position position, Name e, Name f, Interval interval) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(e, "e");
            PropertyArgs.nonNull(f, "f");
            PropertyArgs.nonNull(interval, "interval");
            this.position = position;
            this.e = e;
            this.f = f;
            this.interval = interval;
            this.hash = hashOf(Nn.class, position, e, f, interval);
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
         * Returns the signed interval.
         *
         * @return the signed interval
         */
        public Interval interval() {
            return interval;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, e, f, interval};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code nn}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "nn";
        }
    }

    /**
     * {@code card(g <= e)}.
     */
    final class Card extends TreeNode implements RankItem {

        private final Position position;
        private final Name g;
        private final Name e;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param g the event before {@code <=}
         * @param e the event after {@code <=}
         * @throws NullPointerException if a component is null
         */
        public Card(Position position, Name g, Name e) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(g, "g");
            PropertyArgs.nonNull(e, "e");
            this.position = position;
            this.g = g;
            this.e = e;
            this.hash = hashOf(Card.class, position, g, e);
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
         * Returns the event before {@code <=}.
         *
         * @return the event before {@code <=}
         */
        public Name g() {
            return g;
        }

        /**
         * Returns the event after {@code <=}.
         *
         * @return the event after {@code <=}
         */
        public Name e() {
            return e;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, g, e};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code card}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "card";
        }
    }

    /**
     * {@code ranks { item; item; ... }}: one conjunction of rank items, kept as written.
     */
    final class Ranks extends TreeNode implements Member {

        private final Position position;
        private final List<RankItem> items;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param items the items, at least one, in the order written
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty
         */
        public Ranks(Position position, List<RankItem> items) {
            PropertyArgs.nonNull(position, "position");
            items = PropertyArgs.copy(items, "items");
            PropertyArgs.requireNotEmpty(items, "items");
            this.position = position;
            this.items = items;
            this.hash = hashOf(Ranks.class, position, items);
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
         * Returns the items, at least one, in the order written.
         *
         * @return the items, at least one, in the order written
         */
        public List<RankItem> items() {
            return items;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, items};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code ranks}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "ranks";
        }
    }

    /**
     * {@code reaction_idx(stimulus, response, lower, upper)}.
     */
    final class ReactionIdx extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final Name response;
        private final Literal lower;
        private final Literal upper;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param stimulus the first event
         * @param response the second event
         * @param lower the lower bound, an integer or {@code -inf}
         * @param upper the upper bound, an integer or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public ReactionIdx(Position position, Name stimulus, Name response, Literal lower, Literal upper) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            this.position = position;
            this.stimulus = stimulus;
            this.response = response;
            this.lower = lower;
            this.upper = upper;
            this.hash = hashOf(ReactionIdx.class, position, stimulus, response, lower, upper);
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
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the lower bound, an integer or {@code -inf}.
         *
         * @return the lower bound, an integer or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, an integer or {@code +inf}.
         *
         * @return the upper bound, an integer or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, response, lower, upper};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code reaction_idx}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "reaction_idx";
        }
    }

    /**
     * {@code age_idx(stimulus, response, lower, upper)}.
     */
    final class AgeIdx extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final Name response;
        private final Literal lower;
        private final Literal upper;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param stimulus the first event
         * @param response the second event
         * @param lower the lower bound, an integer or {@code -inf}
         * @param upper the upper bound, an integer or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public AgeIdx(Position position, Name stimulus, Name response, Literal lower, Literal upper) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            this.position = position;
            this.stimulus = stimulus;
            this.response = response;
            this.lower = lower;
            this.upper = upper;
            this.hash = hashOf(AgeIdx.class, position, stimulus, response, lower, upper);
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
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the lower bound, an integer or {@code -inf}.
         *
         * @return the lower bound, an integer or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, an integer or {@code +inf}.
         *
         * @return the upper bound, an integer or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, response, lower, upper};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code age_idx}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "age_idx";
        }
    }

    /**
     * {@code insync_idx(stimuli; response; tolerance)}.
     */
    final class InsyncIdx extends TreeNode implements Member {

        private final Position position;
        private final List<Name> stimuli;
        private final Name response;
        private final Literal tolerance;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param stimuli the events before the first semicolon, at least one
         * @param response the event between the semicolons
         * @param tolerance the tolerance, a natural number or {@code +inf}
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty, or a number is of the wrong kind
         */
        public InsyncIdx(Position position, List<Name> stimuli, Name response, Literal tolerance) {
            PropertyArgs.nonNull(position, "position");
            stimuli = PropertyArgs.copy(stimuli, "stimuli");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(tolerance, "tolerance");
            PropertyArgs.requireNotEmpty(stimuli, "stimuli");
            PropertyArgs.requireNaturalOrInfinity(tolerance, "tolerance");
            this.position = position;
            this.stimuli = stimuli;
            this.response = response;
            this.tolerance = tolerance;
            this.hash = hashOf(InsyncIdx.class, position, stimuli, response, tolerance);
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
         * Returns the events before the first semicolon, at least one.
         *
         * @return the events before the first semicolon, at least one
         */
        public List<Name> stimuli() {
            return stimuli;
        }

        /**
         * Returns the event between the semicolons.
         *
         * @return the event between the semicolons
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the tolerance, a natural number or {@code +inf}.
         *
         * @return the tolerance, a natural number or {@code +inf}
         */
        public Literal tolerance() {
            return tolerance;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimuli, response, tolerance};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code insync_idx}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "insync_idx";
        }
    }

    /**
     * {@code repeat(event, lower, upper, step)}.
     */
    final class Repeat extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final Literal lower;
        private final Literal upper;
        private final Literal step;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param lower the lower bound, a natural number
         * @param upper the upper bound, a natural number or {@code +inf}
         * @param step the distance in occurrences, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Repeat(Position position, Name event, Literal lower, Literal upper, Literal step) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.nonNull(step, "step");
            PropertyArgs.requireNatural(lower, "lower");
            PropertyArgs.requireNaturalOrInfinity(upper, "upper");
            PropertyArgs.requireNatural(step, "step");
            this.position = position;
            this.event = event;
            this.lower = lower;
            this.upper = upper;
            this.step = step;
            this.hash = hashOf(Repeat.class, position, event, lower, upper, step);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the lower bound, a natural number.
         *
         * @return the lower bound, a natural number
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, a natural number or {@code +inf}.
         *
         * @return the upper bound, a natural number or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        /**
         * Returns the distance in occurrences, a natural number.
         *
         * @return the distance in occurrences, a natural number
         */
        public Literal step() {
            return step;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, lower, upper, step};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code repeat}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "repeat";
        }
    }

    /**
     * A span {@code (min, max)} of the member {@code arbitrary}.
     */
    final class Span extends TreeNode implements Positioned {

        private final Position position;
        private final Literal min;
        private final Literal max;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the opening parenthesis
         * @param min the smallest distance, a natural number
         * @param max the largest distance, a natural number or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Span(Position position, Literal min, Literal max) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(min, "min");
            PropertyArgs.nonNull(max, "max");
            PropertyArgs.requireNatural(min, "min");
            PropertyArgs.requireNaturalOrInfinity(max, "max");
            this.position = position;
            this.min = min;
            this.max = max;
            this.hash = hashOf(Span.class, position, min, max);
        }

        /**
         * Returns the position of the opening parenthesis.
         *
         * @return the position of the opening parenthesis
         */
        @Override
        public Position position() {
            return position;
        }

        /**
         * Returns the smallest distance, a natural number.
         *
         * @return the smallest distance, a natural number
         */
        public Literal min() {
            return min;
        }

        /**
         * Returns the largest distance, a natural number or {@code +inf}.
         *
         * @return the largest distance, a natural number or {@code +inf}
         */
        public Literal max() {
            return max;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, min, max};
        }

        @Override
        int storedHash() {
            return hash;
        }
    }

    /**
     * {@code arbitrary(event; span, span, ...)}.
     */
    final class Arbitrary extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final List<Span> spans;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param spans the spans, at least one, in the order written
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty
         */
        public Arbitrary(Position position, Name event, List<Span> spans) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            spans = PropertyArgs.copy(spans, "spans");
            PropertyArgs.requireNotEmpty(spans, "spans");
            this.position = position;
            this.event = event;
            this.spans = spans;
            this.hash = hashOf(Arbitrary.class, position, event, spans);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the spans, at least one, in the order written.
         *
         * @return the spans, at least one, in the order written
         */
        public List<Span> spans() {
            return spans;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, spans};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code arbitrary}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "arbitrary";
        }
    }

    /**
     * {@code burst(event, length, maximum, minimum)}.
     */
    final class Burst extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final Literal length;
        private final Literal maximum;
        private final Literal minimum;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param length the length of a burst, a natural number
         * @param maximum the largest number of occurrences in a burst, a natural number
         * @param minimum the smallest distance between occurrences, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Burst(Position position, Name event, Literal length, Literal maximum, Literal minimum) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(length, "length");
            PropertyArgs.nonNull(maximum, "maximum");
            PropertyArgs.nonNull(minimum, "minimum");
            PropertyArgs.requireNatural(length, "length");
            PropertyArgs.requireNatural(maximum, "maximum");
            PropertyArgs.requireNatural(minimum, "minimum");
            this.position = position;
            this.event = event;
            this.length = length;
            this.maximum = maximum;
            this.minimum = minimum;
            this.hash = hashOf(Burst.class, position, event, length, maximum, minimum);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the length of a burst, a natural number.
         *
         * @return the length of a burst, a natural number
         */
        public Literal length() {
            return length;
        }

        /**
         * Returns the largest number of occurrences in a burst, a natural number.
         *
         * @return the largest number of occurrences in a burst, a natural number
         */
        public Literal maximum() {
            return maximum;
        }

        /**
         * Returns the smallest distance between occurrences, a natural number.
         *
         * @return the smallest distance between occurrences, a natural number
         */
        public Literal minimum() {
            return minimum;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, length, maximum, minimum};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code burst}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "burst";
        }
    }

    /**
     * {@code repetition0(event, lower, upper, step)}.
     */
    final class Repetition0 extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final Literal lower;
        private final Literal upper;
        private final Literal step;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param lower the lower bound, a natural number
         * @param upper the upper bound, a natural number or {@code +inf}
         * @param step the distance in occurrences, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Repetition0(Position position, Name event, Literal lower, Literal upper, Literal step) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.nonNull(step, "step");
            PropertyArgs.requireNatural(lower, "lower");
            PropertyArgs.requireNaturalOrInfinity(upper, "upper");
            PropertyArgs.requireNatural(step, "step");
            this.position = position;
            this.event = event;
            this.lower = lower;
            this.upper = upper;
            this.step = step;
            this.hash = hashOf(Repetition0.class, position, event, lower, upper, step);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the lower bound, a natural number.
         *
         * @return the lower bound, a natural number
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, a natural number or {@code +inf}.
         *
         * @return the upper bound, a natural number or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        /**
         * Returns the distance in occurrences, a natural number.
         *
         * @return the distance in occurrences, a natural number
         */
        public Literal step() {
            return step;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, lower, upper, step};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code repetition0}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "repetition0";
        }
    }

    /**
     * {@code sporadic0(event, lower, upper, minimumInterArrival)}.
     */
    final class Sporadic0 extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final Literal lower;
        private final Literal upper;
        private final Literal minimumInterArrival;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param lower the lower bound, a natural number
         * @param upper the upper bound, a natural number or {@code +inf}
         * @param minimumInterArrival the smallest distance between two occurrences, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Sporadic0(Position position, Name event, Literal lower, Literal upper, Literal minimumInterArrival) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.nonNull(minimumInterArrival, "minimumInterArrival");
            PropertyArgs.requireNatural(lower, "lower");
            PropertyArgs.requireNaturalOrInfinity(upper, "upper");
            PropertyArgs.requireNatural(minimumInterArrival, "minimumInterArrival");
            this.position = position;
            this.event = event;
            this.lower = lower;
            this.upper = upper;
            this.minimumInterArrival = minimumInterArrival;
            this.hash = hashOf(Sporadic0.class, position, event, lower, upper, minimumInterArrival);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the lower bound, a natural number.
         *
         * @return the lower bound, a natural number
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, a natural number or {@code +inf}.
         *
         * @return the upper bound, a natural number or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        /**
         * Returns the smallest distance between two occurrences, a natural number.
         *
         * @return the smallest distance between two occurrences, a natural number
         */
        public Literal minimumInterArrival() {
            return minimumInterArrival;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, lower, upper, minimumInterArrival};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code sporadic0}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "sporadic0";
        }
    }

    /**
     * {@code periodic0(event, period, minimumInterArrival)}.
     */
    final class Periodic0 extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final Literal period;
        private final Literal minimumInterArrival;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param period the period, a natural number
         * @param minimumInterArrival the smallest distance between two occurrences, a natural number
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Periodic0(Position position, Name event, Literal period, Literal minimumInterArrival) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(period, "period");
            PropertyArgs.nonNull(minimumInterArrival, "minimumInterArrival");
            PropertyArgs.requireNatural(period, "period");
            PropertyArgs.requireNatural(minimumInterArrival, "minimumInterArrival");
            this.position = position;
            this.event = event;
            this.period = period;
            this.minimumInterArrival = minimumInterArrival;
            this.hash = hashOf(Periodic0.class, position, event, period, minimumInterArrival);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the period, a natural number.
         *
         * @return the period, a natural number
         */
        public Literal period() {
            return period;
        }

        /**
         * Returns the smallest distance between two occurrences, a natural number.
         *
         * @return the smallest distance between two occurrences, a natural number
         */
        public Literal minimumInterArrival() {
            return minimumInterArrival;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, period, minimumInterArrival};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code periodic0}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "periodic0";
        }
    }

    /**
     * {@code pattern(event, period; offset, offset, ...; jitter, minimumInterArrival)}.
     */
    final class Pattern extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final Literal period;
        private final List<Literal> offsets;
        private final Literal jitter;
        private final Literal minimumInterArrival;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @param period the period, a natural number
         * @param offsets the offsets, at least one, natural numbers in the order written
         * @param jitter the jitter, a natural number
         * @param minimumInterArrival the smallest distance between two occurrences, a natural number
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty, or a number is of the wrong kind
         */
        public Pattern(
                Position position, Name event, Literal period, List<Literal> offsets, Literal jitter,
                Literal minimumInterArrival) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            PropertyArgs.nonNull(period, "period");
            offsets = PropertyArgs.copy(offsets, "offsets");
            PropertyArgs.nonNull(jitter, "jitter");
            PropertyArgs.nonNull(minimumInterArrival, "minimumInterArrival");
            PropertyArgs.requireNatural(period, "period");
            PropertyArgs.requireNotEmpty(offsets, "offsets");
            for (int i = 0; i < offsets.size(); i++) {
                PropertyArgs.requireNatural(offsets.get(i), "offsets[" + i + "]");
            }
            PropertyArgs.requireNatural(jitter, "jitter");
            PropertyArgs.requireNatural(minimumInterArrival, "minimumInterArrival");
            this.position = position;
            this.event = event;
            this.period = period;
            this.offsets = offsets;
            this.jitter = jitter;
            this.minimumInterArrival = minimumInterArrival;
            this.hash = hashOf(Pattern.class, position, event, period, offsets, jitter, minimumInterArrival);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        /**
         * Returns the period, a natural number.
         *
         * @return the period, a natural number
         */
        public Literal period() {
            return period;
        }

        /**
         * Returns the offsets, at least one, natural numbers in the order written.
         *
         * @return the offsets, at least one, natural numbers in the order written
         */
        public List<Literal> offsets() {
            return offsets;
        }

        /**
         * Returns the jitter, a natural number.
         *
         * @return the jitter, a natural number
         */
        public Literal jitter() {
            return jitter;
        }

        /**
         * Returns the smallest distance between two occurrences, a natural number.
         *
         * @return the smallest distance between two occurrences, a natural number
         */
        public Literal minimumInterArrival() {
            return minimumInterArrival;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event, period, offsets, jitter, minimumInterArrival};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code pattern}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "pattern";
        }
    }

    /**
     * {@code se(event)}.
     */
    final class Se extends TreeNode implements Member {

        private final Position position;
        private final Name event;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param event the event
         * @throws NullPointerException if a component is null
         */
        public Se(Position position, Name event) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(event, "event");
            this.position = position;
            this.event = event;
            this.hash = hashOf(Se.class, position, event);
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
         * Returns the event.
         *
         * @return the event
         */
        public Name event() {
            return event;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, event};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code se}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "se";
        }
    }

    /**
     * {@code ec(stimulus, response)}.
     */
    final class Ec extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final Name response;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param stimulus the first event
         * @param response the second event
         * @throws NullPointerException if a component is null
         */
        public Ec(Position position, Name stimulus, Name response) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            PropertyArgs.nonNull(response, "response");
            this.position = position;
            this.stimulus = stimulus;
            this.response = response;
            this.hash = hashOf(Ec.class, position, stimulus, response);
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
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name response() {
            return response;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, response};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code ec}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "ec";
        }
    }

    /**
     * {@code reaction(stimulus, response, lower, upper)}.
     */
    final class Reaction extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final Name response;
        private final Literal lower;
        private final Literal upper;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param stimulus the first event
         * @param response the second event
         * @param lower the lower bound, an integer or {@code -inf}
         * @param upper the upper bound, an integer or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Reaction(Position position, Name stimulus, Name response, Literal lower, Literal upper) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            this.position = position;
            this.stimulus = stimulus;
            this.response = response;
            this.lower = lower;
            this.upper = upper;
            this.hash = hashOf(Reaction.class, position, stimulus, response, lower, upper);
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
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the lower bound, an integer or {@code -inf}.
         *
         * @return the lower bound, an integer or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, an integer or {@code +inf}.
         *
         * @return the upper bound, an integer or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, response, lower, upper};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code reaction}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "reaction";
        }
    }

    /**
     * {@code age(stimulus, response, lower, upper)}.
     */
    final class Age extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final Name response;
        private final Literal lower;
        private final Literal upper;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param stimulus the first event
         * @param response the second event
         * @param lower the lower bound, an integer or {@code -inf}
         * @param upper the upper bound, an integer or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public Age(Position position, Name stimulus, Name response, Literal lower, Literal upper) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            this.position = position;
            this.stimulus = stimulus;
            this.response = response;
            this.lower = lower;
            this.upper = upper;
            this.hash = hashOf(Age.class, position, stimulus, response, lower, upper);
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
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the lower bound, an integer or {@code -inf}.
         *
         * @return the lower bound, an integer or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, an integer or {@code +inf}.
         *
         * @return the upper bound, an integer or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, response, lower, upper};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code age}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "age";
        }
    }

    /**
     * {@code outsync(stimulus; responses; tolerance)}.
     */
    final class Outsync extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final List<Name> responses;
        private final Literal tolerance;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param stimulus the event before the first semicolon
         * @param responses the events between the semicolons, at least one
         * @param tolerance the tolerance, a natural number or {@code +inf}
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty, or a number is of the wrong kind
         */
        public Outsync(Position position, Name stimulus, List<Name> responses, Literal tolerance) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            responses = PropertyArgs.copy(responses, "responses");
            PropertyArgs.nonNull(tolerance, "tolerance");
            PropertyArgs.requireNotEmpty(responses, "responses");
            PropertyArgs.requireNaturalOrInfinity(tolerance, "tolerance");
            this.position = position;
            this.stimulus = stimulus;
            this.responses = responses;
            this.tolerance = tolerance;
            this.hash = hashOf(Outsync.class, position, stimulus, responses, tolerance);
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
         * Returns the event before the first semicolon.
         *
         * @return the event before the first semicolon
         */
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the events between the semicolons, at least one.
         *
         * @return the events between the semicolons, at least one
         */
        public List<Name> responses() {
            return responses;
        }

        /**
         * Returns the tolerance, a natural number or {@code +inf}.
         *
         * @return the tolerance, a natural number or {@code +inf}
         */
        public Literal tolerance() {
            return tolerance;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, responses, tolerance};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code outsync}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "outsync";
        }
    }

    /**
     * {@code insync(stimuli; response; tolerance)}.
     */
    final class Insync extends TreeNode implements Member {

        private final Position position;
        private final List<Name> stimuli;
        private final Name response;
        private final Literal tolerance;
        private final int hash;

        /**
         * Creates the node, checking and copying the components.
         *
         * @param position the position of the keyword
         * @param stimuli the events before the first semicolon, at least one
         * @param response the event between the semicolons
         * @param tolerance the tolerance, a natural number or {@code +inf}
         * @throws NullPointerException if a component is null, or a list holds a null element
         * @throws IllegalArgumentException if a list is empty, or a number is of the wrong kind
         */
        public Insync(Position position, List<Name> stimuli, Name response, Literal tolerance) {
            PropertyArgs.nonNull(position, "position");
            stimuli = PropertyArgs.copy(stimuli, "stimuli");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(tolerance, "tolerance");
            PropertyArgs.requireNotEmpty(stimuli, "stimuli");
            PropertyArgs.requireNaturalOrInfinity(tolerance, "tolerance");
            this.position = position;
            this.stimuli = stimuli;
            this.response = response;
            this.tolerance = tolerance;
            this.hash = hashOf(Insync.class, position, stimuli, response, tolerance);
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
         * Returns the events before the first semicolon, at least one.
         *
         * @return the events before the first semicolon, at least one
         */
        public List<Name> stimuli() {
            return stimuli;
        }

        /**
         * Returns the event between the semicolons.
         *
         * @return the event between the semicolons
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the tolerance, a natural number or {@code +inf}.
         *
         * @return the tolerance, a natural number or {@code +inf}
         */
        public Literal tolerance() {
            return tolerance;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimuli, response, tolerance};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code insync}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "insync";
        }
    }

    /**
     * {@code reaction_local(stimulus, response, lower, upper)}.
     */
    final class ReactionLocal extends TreeNode implements Member {

        private final Position position;
        private final Name stimulus;
        private final Name response;
        private final Literal lower;
        private final Literal upper;
        private final int hash;

        /**
         * Creates the node, checking the components.
         *
         * @param position the position of the keyword
         * @param stimulus the first event
         * @param response the second event
         * @param lower the lower bound, an integer or {@code -inf}
         * @param upper the upper bound, an integer or {@code +inf}
         * @throws NullPointerException if a component is null
         * @throws IllegalArgumentException if a number is of the wrong kind
         */
        public ReactionLocal(Position position, Name stimulus, Name response, Literal lower, Literal upper) {
            PropertyArgs.nonNull(position, "position");
            PropertyArgs.nonNull(stimulus, "stimulus");
            PropertyArgs.nonNull(response, "response");
            PropertyArgs.nonNull(lower, "lower");
            PropertyArgs.nonNull(upper, "upper");
            PropertyArgs.requireLowerBound(lower, "lower");
            PropertyArgs.requireUpperBound(upper, "upper");
            this.position = position;
            this.stimulus = stimulus;
            this.response = response;
            this.lower = lower;
            this.upper = upper;
            this.hash = hashOf(ReactionLocal.class, position, stimulus, response, lower, upper);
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
        public Name stimulus() {
            return stimulus;
        }

        /**
         * Returns the second event.
         *
         * @return the second event
         */
        public Name response() {
            return response;
        }

        /**
         * Returns the lower bound, an integer or {@code -inf}.
         *
         * @return the lower bound, an integer or {@code -inf}
         */
        public Literal lower() {
            return lower;
        }

        /**
         * Returns the upper bound, an integer or {@code +inf}.
         *
         * @return the upper bound, an integer or {@code +inf}
         */
        public Literal upper() {
            return upper;
        }

        @Override
        Object[] parts() {
            return new Object[] {position, stimulus, response, lower, upper};
        }

        @Override
        int storedHash() {
            return hash;
        }

        /**
         * Returns {@code reaction_local}.
         *
         * @return the keyword
         */
        @Override
        public String keyword() {
            return "reaction_local";
        }
    }
}
