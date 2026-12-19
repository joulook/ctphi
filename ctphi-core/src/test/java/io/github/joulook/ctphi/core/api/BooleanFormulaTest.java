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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.BooleanFormula.Operator;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Tests the structure, the equality and the builder of Boolean formulas, also very deep ones. */
class BooleanFormulaTest {

    /** The position of every {@code !} in these tests. */
    private static final Position BANG = new Position(9, 9);

    /** An atom of the tests: its text, at line 1 and a column of its own. */
    private record Atom(String text, Position position) implements Positioned {

        @Override
        public String toString() {
            return text;
        }
    }

    /** The budget of the tests that do not look at the accounting. */
    private static final Budget FREE = Budget.unlimited();

    private static Atom atom(String text) {
        return new Atom(text, new Position(1, 1 + text.hashCode() % 1000 + 1000));
    }

    /** Returns an empty builder on the free budget. */
    private static BooleanFormula.Builder<Atom> builder() {
        return new BooleanFormula.Builder<>(FREE.reserve(0), FREE.meter());
    }

    /** Returns the formula of one atom, on the free budget. */
    private static BooleanFormula<Atom> one(Atom atom) {
        return BooleanFormula.of(atom, FREE.reserve(0), FREE.meter());
    }

    /** Builds {@code (a && b) || !c}. */
    private static BooleanFormula<Atom> sample() {
        BooleanFormula.Builder<Atom> builder = builder();
        int a = builder.atom(atom("a"));
        int b = builder.atom(atom("b"));
        int and = builder.and(a, b);
        int c = builder.atom(atom("c"));
        int not = builder.not(c, BANG);
        builder.or(and, not);
        return builder.build(FREE.reserve(0));
    }

    @Test
    void theBuilderItsBuildAndTheOneAtomFormulaPollOnEntry() {
        AtomicLong clock = new AtomicLong();
        Budget timed = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 10, clock::get);
        Budget interrupted = Budget.unlimited();
        for (Budget budget : new Budget[] {interrupted, timed}) {
            Reservation storage = budget.reserve(0);
            Budget.Meter meter = budget.meter();
            BooleanFormula.Builder<Atom> builder = new BooleanFormula.Builder<>(storage, meter);
            builder.atom(atom("a"));
            long held = storage.accountedBytes();
            assertEquals(272, held, "the first capacities of the builder");
            Reservation target = budget.reserve(0);
            if (budget == interrupted) {
                budget.interrupt();
            } else {
                clock.set(11);
            }
            Class<? extends RuntimeException> stop = budget == interrupted ? Interrupted.class : LimitExceeded.class;
            Reservation refused = budget.reserve(0);
            List<RuntimeException> stops = new ArrayList<>();
            stops.add(assertThrows(stop, () -> new BooleanFormula.Builder<Atom>(refused, meter)));
            assertEquals(0, refused.accountedBytes(), "a refused builder reserves nothing");
            assertFalse(refused.isClosed(), "a refused builder leaves the caller's reservation open");
            stops.add(assertThrows(stop, () -> builder.build(target), "a one-node build polls on entry"));
            assertEquals(1, builder.size(), "a stopped build leaves the builder as it was");
            assertEquals(held, storage.accountedBytes());
            assertEquals(0, target.accountedBytes());
            stops.add(assertThrows(stop, () -> BooleanFormula.of(atom("a"), target, meter)));
            assertEquals(0, target.accountedBytes());
            if (budget == timed) {
                for (RuntimeException thrown : stops) {
                    assertEquals(LimitExceeded.Kind.TIME, ((LimitExceeded) thrown).kind());
                }
            }
            refused.close();
            target.close();
            storage.close();
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void theOneAtomFormulaPollsBeforeItReservesItsBuilder() {
        MemoryFaults recording = MemoryFaults.recording();
        Budget budget = recording.budget();
        Reservation target = budget.reserve(0);
        Budget.Meter meter = budget.meter();
        int before = recording.requests().size();
        budget.interrupt();
        assertThrows(Interrupted.class, () -> BooleanFormula.of(atom("a"), target, meter));
        assertEquals(before, recording.requests().size(), "an interrupted formula requests no memory");
        assertEquals(0, target.accountedBytes());
        target.close();
        assertEquals(0, budget.accountedMemory());

        // Request 1 is the target; request 2 would be the builder's reservation, which must not come.
        MemoryFaults failing = MemoryFaults.failingAt(2);
        Budget stopped = failing.budget();
        Reservation caller = stopped.reserve(0);
        Budget.Meter counter = stopped.meter();
        stopped.interrupt();
        assertThrows(Interrupted.class, () -> BooleanFormula.of(atom("a"), caller, counter),
                "the interruption is seen before the builder's reservation fails");
        assertEquals(1, failing.requests().size());
        assertEquals(0, caller.accountedBytes());
        caller.close();
        assertEquals(0, stopped.accountedMemory());
    }

    @Test
    void aCountedBuilderPollsWhileItGrowsAndBuilds() {
        Budget budget = Budget.unlimited();
        Reservation storage = budget.reserve(0);
        BooleanFormula.Builder<Atom> builder = new BooleanFormula.Builder<>(storage, budget.meter());
        int root = builder.atom(atom("a"));
        for (int i = 0; i < 4000; i++) {
            root = builder.and(root, builder.atom(atom("a")));
        }
        long held = storage.accountedBytes();
        Reservation target = budget.reserve(0);
        budget.interrupt();
        assertThrows(Interrupted.class, () -> builder.build(target), "the scan and the copies of the build poll");
        assertEquals(8001, builder.size(), "a stopped build leaves the builder as it was");
        assertEquals(held, storage.accountedBytes(), "a stopped build keeps the builder's bytes");
        assertEquals(0, target.accountedBytes(), "a stopped build reserves nothing in the target");
        Budget growing = Budget.unlimited();
        BooleanFormula.Builder<Atom> large = new BooleanFormula.Builder<>(growing.reserve(0), growing.meter());
        large.atom(atom("a"));
        growing.interrupt();
        assertThrows(Interrupted.class, () -> {
            for (int i = 0; i < 4096; i++) {
                large.atom(atom("a"));
            }
        }, "the copy of a growth of 1024 nodes or more polls");
        Budget free = Budget.unlimited();
        assertThrows(NullPointerException.class, () -> new BooleanFormula.Builder<Atom>(null, free.meter()));
        assertThrows(NullPointerException.class, () -> new BooleanFormula.Builder<Atom>(free.reserve(0), null));
        assertThrows(NullPointerException.class, () -> builder().build(null));
    }

    @Test
    void theBuilderReservesItsArraysBeforeItMakesThem() {
        // 8 node slots of 18 bytes, 4 atom slots of 8 and the headers of six arrays, 96.
        Budget tight = Budget.of(Budget.NO_LIMIT, 271, Budget.NO_LIMIT);
        assertThrows(LimitExceeded.class, () -> new BooleanFormula.Builder<Atom>(tight.reserve(0), tight.meter()));
        assertEquals(0, tight.accountedMemory(), "a refused builder accounts nothing");
        Budget exact = Budget.of(Budget.NO_LIMIT, 272, Budget.NO_LIMIT);
        Reservation storage = exact.reserve(0);
        BooleanFormula.Builder<Atom> builder = new BooleanFormula.Builder<>(storage, exact.meter());
        assertEquals(272, storage.accountedBytes());
        builder.atom(atom("a"));
        assertThrows(LimitExceeded.class, () -> builder.build(exact.reserve(0)), "the formula needs 160 more");
        assertEquals(272, exact.accountedMemory(), "a refused build gives back what it reserved");

        Budget budget = Budget.unlimited();
        Reservation scratch = budget.reserve(0);
        BooleanFormula.Builder<Atom> growing = new BooleanFormula.Builder<>(scratch, budget.meter());
        int root = growing.atom(atom("a"));
        for (int i = 0; i < 4; i++) {
            root = growing.and(root, growing.atom(atom("b")));
        }
        // 9 nodes and 5 atoms: 16 node slots and 8 atom slots, each grown once.
        assertEquals(16 * 18 + 8 * 8 + 96, scratch.accountedBytes());
        Reservation target = budget.reserve(0);
        BooleanFormula<Atom> formula = growing.build(target);
        assertEquals(9, formula.size());
        // 40, operators 16 + 9 -> 32, operands 2 * (16 + 36 -> 56), atoms 16 + 40, positions 16 + 72.
        assertEquals(40 + 32 + 2 * 56 + 56 + 88, target.accountedBytes());
        assertEquals(0, scratch.accountedBytes(), "the builder's bytes are given back after the copy");
        Reservation single = budget.reserve(0);
        BooleanFormula.of(atom("p"), single, budget.meter());
        assertEquals(160, single.accountedBytes(), "a formula of one atom");
        assertEquals(328 + 160, budget.accountedMemory(), "only the two formulas stay accounted");
    }

    @Test
    void aFormulaKeepsItsTreeWithChildrenBeforeParents() {
        BooleanFormula<Atom> formula = sample();
        assertEquals(6, formula.size());
        assertEquals(5, formula.root());
        assertEquals(3, formula.atomCount());
        assertEquals(Operator.OR, formula.operator(5));
        assertEquals(2, formula.operand(5));
        assertEquals(4, formula.secondOperand(5));
        assertEquals(Operator.AND, formula.operator(2));
        assertEquals(atom("a"), formula.atom(formula.operand(2)));
        assertEquals(atom("b"), formula.atom(formula.secondOperand(2)));
        assertEquals(Operator.NOT, formula.operator(4));
        assertEquals(atom("c"), formula.atom(formula.operand(4)));
        assertEquals("((a && b) || (!c))", FormulaText.render(formula));
        assertEquals("p", FormulaText.render(one(atom("p"))));
        assertEquals(Operator.ATOM, one(atom("p")).operator(0));
        assertEquals("BooleanFormula[OR, 1:" + atom("a").position().column() + ", 6 nodes]", formula.toString(),
                "the text names the root and the size and does not descend");
        assertEquals("BooleanFormula[ATOM, 9:9, 1 node]", one(new Atom("p", BANG)).toString());
    }

    @Test
    void everyNodeHasAPosition() {
        BooleanFormula<Atom> formula = sample();
        Position a = atom("a").position();
        assertEquals(a, formula.position(0));
        assertEquals(atom("b").position(), formula.position(1));
        assertEquals(a, formula.position(2), "a conjunction is at its left operand");
        assertEquals(BANG, formula.position(4), "a negation is at its '!'");
        assertEquals(a, formula.position(5), "a disjunction is at its left operand");
        BooleanFormula.Builder<Atom> moved = builder();
        int first = moved.atom(atom("a"));
        int second = moved.atom(atom("b"));
        int and = moved.and(first, second);
        int c = moved.atom(atom("c"));
        moved.or(and, moved.not(c, new Position(9, 10)));
        BooleanFormula<Atom> other = moved.build(FREE.reserve(0));
        assertNotEquals(sample(), other, "positions take part in equality");
        assertEquals(FormulaText.render(sample()), FormulaText.render(other));
        assertNotEquals(one(atom("a")), one(new Atom("a", new Position(2, 1))));
    }

    @Test
    void accessorsRefuseNodesOfTheWrongKind() {
        BooleanFormula<Atom> formula = sample();
        assertThrows(IllegalArgumentException.class, () -> formula.operand(0));
        assertThrows(IllegalArgumentException.class, () -> formula.secondOperand(0));
        assertThrows(IllegalArgumentException.class, () -> formula.secondOperand(4));
        assertThrows(IllegalArgumentException.class, () -> formula.atom(2));
        assertThrows(IndexOutOfBoundsException.class, () -> formula.operator(6));
        assertThrows(IndexOutOfBoundsException.class, () -> formula.atom(-1));
    }

    @Test
    void equalityIsStructural() {
        assertEquals(sample(), sample());
        assertEquals(sample().hashCode(), sample().hashCode());
        BooleanFormula.Builder<Atom> left = builder();
        left.and(left.and(left.atom(atom("a")), left.atom(atom("b"))), left.atom(atom("c")));
        BooleanFormula.Builder<Atom> right = builder();
        int a = right.atom(atom("a"));
        right.and(a, right.and(right.atom(atom("b")), right.atom(atom("c"))));
        BooleanFormula<Atom> leftFormula = left.build(FREE.reserve(0));
        BooleanFormula<Atom> rightFormula = right.build(FREE.reserve(0));
        assertEquals("((a && b) && c)", FormulaText.render(leftFormula));
        assertEquals("(a && (b && c))", FormulaText.render(rightFormula));
        assertNotEquals(leftFormula, rightFormula);
        BooleanFormula.Builder<Atom> or = builder();
        or.or(or.or(or.atom(atom("a")), or.atom(atom("b"))), or.atom(atom("c")));
        assertNotEquals(leftFormula, or.build(FREE.reserve(0)));
        assertNotEquals(one(atom("a")), one(atom("b")));
        assertNotEquals(one(atom("a")), "a");
    }

    @Test
    void theBuilderMakesATree() {
        BooleanFormula.Builder<Atom> builder = builder();
        assertEquals("atom", assertThrows(NullPointerException.class, () -> builder.atom(null)).getMessage());
        assertEquals("atom.position()",
                assertThrows(NullPointerException.class, () -> builder.atom(new Atom("a", null))).getMessage());
        assertEquals("position",
                assertThrows(NullPointerException.class, () -> builder.not(0, null)).getMessage());
        assertThrows(IllegalStateException.class, () -> builder.build(FREE.reserve(0)));
        int a = builder.atom(atom("a"));
        int b = builder.atom(atom("b"));
        assertThrows(IllegalArgumentException.class, () -> builder.and(a, a));
        assertThrows(IllegalArgumentException.class, () -> builder.and(a, 2));
        assertThrows(IllegalArgumentException.class, () -> builder.or(-1, b));
        assertThrows(IllegalArgumentException.class, () -> builder.not(5, BANG));
        assertEquals(2, builder.size(), "a refused operation adds nothing");
        int not = builder.not(a, BANG);
        assertThrows(IllegalArgumentException.class, () -> builder.not(a, BANG), "a node is an operand once");
        assertThrows(IllegalArgumentException.class, () -> builder.and(not, a));
        assertEquals(3, builder.size());
        assertThrows(IllegalStateException.class, () -> builder.build(FREE.reserve(0)), "node b is not an operand");
        builder.or(not, b);
        assertEquals("((!a) || b)", FormulaText.render(builder.build(FREE.reserve(0))));
        assertThrows(IllegalStateException.class, () -> builder.atom(atom("c")));
        assertThrows(IllegalStateException.class, () -> builder.build(FREE.reserve(0)));
    }

    @Test
    void aRefusedBinaryOperationTakesNoOperand() {
        BooleanFormula.Builder<Atom> builder = builder();
        int a = builder.atom(atom("a"));
        int b = builder.atom(atom("b"));
        assertThrows(IllegalArgumentException.class, () -> builder.and(a, 7));
        assertThrows(IllegalArgumentException.class, () -> builder.or(7, b));
        builder.and(a, b);
        assertEquals("(a && b)", FormulaText.render(builder.build(FREE.reserve(0))));
    }

    @Test
    void deepFormulasNeedNoDeepStack() throws InterruptedException {
        int depth = 1_000_000;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                BooleanFormula.Builder<Atom> nots = builder();
                int node = nots.atom(atom("p"));
                for (int i = 0; i < depth; i++) {
                    node = nots.not(node, BANG);
                }
                BooleanFormula<Atom> negations = nots.build(FREE.reserve(0));
                assertEquals(depth + 1, negations.size());
                String text = FormulaText.render(negations);
                assertEquals(3 * depth + 1, text.length());
                BooleanFormula.Builder<Atom> chain = builder();
                int left = chain.atom(atom("a0"));
                for (int i = 1; i <= depth; i++) {
                    left = chain.and(left, chain.atom(atom("a" + i)));
                }
                BooleanFormula<Atom> conjunction = chain.build(FREE.reserve(0));
                BooleanFormula.Builder<Atom> again = builder();
                int other = again.atom(atom("a0"));
                for (int i = 1; i <= depth; i++) {
                    other = again.and(other, again.atom(atom("a" + i)));
                }
                BooleanFormula<Atom> same = again.build(FREE.reserve(0));
                assertEquals(conjunction, same);
                assertEquals(conjunction.hashCode(), same.hashCode());
                assertEquals(2 * depth + 1, conjunction.size());
                assertEquals('(', FormulaText.render(conjunction).charAt(0));
                BooleanFormula.Builder<Atom> rightDeep = builder();
                int[] atoms = new int[depth + 1];
                for (int i = 0; i <= depth; i++) {
                    atoms[i] = rightDeep.atom(atom("a" + i));
                }
                int right = atoms[depth];
                for (int i = depth - 1; i >= 0; i--) {
                    right = rightDeep.or(atoms[i], right);
                }
                BooleanFormula<Atom> disjunction = rightDeep.build(FREE.reserve(0));
                assertNotEquals(conjunction, disjunction);
                String disjunctionText = FormulaText.render(disjunction);
                assertEquals(')', disjunctionText.charAt(disjunctionText.length() - 1));
                assertEquals("BooleanFormula[OR, " + disjunction.position(disjunction.root()).line() + ":"
                        + disjunction.position(disjunction.root()).column() + ", " + (2 * depth + 1) + " nodes]",
                        disjunction.toString());
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "small-stack", 1 << 18);
        thread.start();
        thread.join();
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }
}
