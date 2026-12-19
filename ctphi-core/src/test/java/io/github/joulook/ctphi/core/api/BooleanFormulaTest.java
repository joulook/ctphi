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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.BooleanFormula.Operator;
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

    private static Atom atom(String text) {
        return new Atom(text, new Position(1, 1 + text.hashCode() % 1000 + 1000));
    }

    /** Builds {@code (a && b) || !c}. */
    private static BooleanFormula<Atom> sample() {
        BooleanFormula.Builder<Atom> builder = new BooleanFormula.Builder<>();
        int a = builder.atom(atom("a"));
        int b = builder.atom(atom("b"));
        int and = builder.and(a, b);
        int c = builder.atom(atom("c"));
        int not = builder.not(c, BANG);
        builder.or(and, not);
        return builder.build();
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
        assertEquals("p", FormulaText.render(BooleanFormula.of(atom("p"))));
        assertEquals(Operator.ATOM, BooleanFormula.of(atom("p")).operator(0));
        assertEquals("BooleanFormula[OR, 1:" + atom("a").position().column() + ", 6 nodes]", formula.toString(),
                "the text names the root and the size and does not descend");
        assertEquals("BooleanFormula[ATOM, 9:9, 1 node]", BooleanFormula.of(new Atom("p", BANG)).toString());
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
        BooleanFormula.Builder<Atom> moved = new BooleanFormula.Builder<>();
        int first = moved.atom(atom("a"));
        int second = moved.atom(atom("b"));
        int and = moved.and(first, second);
        int c = moved.atom(atom("c"));
        moved.or(and, moved.not(c, new Position(9, 10)));
        BooleanFormula<Atom> other = moved.build();
        assertNotEquals(sample(), other, "positions take part in equality");
        assertEquals(FormulaText.render(sample()), FormulaText.render(other));
        assertNotEquals(BooleanFormula.of(atom("a")), BooleanFormula.of(new Atom("a", new Position(2, 1))));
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
        BooleanFormula.Builder<Atom> left = new BooleanFormula.Builder<>();
        left.and(left.and(left.atom(atom("a")), left.atom(atom("b"))), left.atom(atom("c")));
        BooleanFormula.Builder<Atom> right = new BooleanFormula.Builder<>();
        int a = right.atom(atom("a"));
        right.and(a, right.and(right.atom(atom("b")), right.atom(atom("c"))));
        BooleanFormula<Atom> leftFormula = left.build();
        BooleanFormula<Atom> rightFormula = right.build();
        assertEquals("((a && b) && c)", FormulaText.render(leftFormula));
        assertEquals("(a && (b && c))", FormulaText.render(rightFormula));
        assertNotEquals(leftFormula, rightFormula);
        BooleanFormula.Builder<Atom> or = new BooleanFormula.Builder<>();
        or.or(or.or(or.atom(atom("a")), or.atom(atom("b"))), or.atom(atom("c")));
        assertNotEquals(leftFormula, or.build());
        assertNotEquals(BooleanFormula.of(atom("a")), BooleanFormula.of(atom("b")));
        assertNotEquals(BooleanFormula.of(atom("a")), "a");
    }

    @Test
    void theBuilderMakesATree() {
        BooleanFormula.Builder<Atom> builder = new BooleanFormula.Builder<>();
        assertEquals("atom", assertThrows(NullPointerException.class, () -> builder.atom(null)).getMessage());
        assertEquals("atom.position()",
                assertThrows(NullPointerException.class, () -> builder.atom(new Atom("a", null))).getMessage());
        assertEquals("position",
                assertThrows(NullPointerException.class, () -> builder.not(0, null)).getMessage());
        assertThrows(IllegalStateException.class, builder::build);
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
        assertThrows(IllegalStateException.class, builder::build, "node b is not an operand");
        builder.or(not, b);
        assertEquals("((!a) || b)", FormulaText.render(builder.build()));
        assertThrows(IllegalStateException.class, () -> builder.atom(atom("c")));
        assertThrows(IllegalStateException.class, builder::build);
    }

    @Test
    void aRefusedBinaryOperationTakesNoOperand() {
        BooleanFormula.Builder<Atom> builder = new BooleanFormula.Builder<>();
        int a = builder.atom(atom("a"));
        int b = builder.atom(atom("b"));
        assertThrows(IllegalArgumentException.class, () -> builder.and(a, 7));
        assertThrows(IllegalArgumentException.class, () -> builder.or(7, b));
        builder.and(a, b);
        assertEquals("(a && b)", FormulaText.render(builder.build()));
    }

    @Test
    void deepFormulasNeedNoDeepStack() throws InterruptedException {
        int depth = 1_000_000;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                BooleanFormula.Builder<Atom> nots = new BooleanFormula.Builder<>();
                int node = nots.atom(atom("p"));
                for (int i = 0; i < depth; i++) {
                    node = nots.not(node, BANG);
                }
                BooleanFormula<Atom> negations = nots.build();
                assertEquals(depth + 1, negations.size());
                String text = FormulaText.render(negations);
                assertEquals(3 * depth + 1, text.length());
                BooleanFormula.Builder<Atom> chain = new BooleanFormula.Builder<>();
                int left = chain.atom(atom("a0"));
                for (int i = 1; i <= depth; i++) {
                    left = chain.and(left, chain.atom(atom("a" + i)));
                }
                BooleanFormula<Atom> conjunction = chain.build();
                BooleanFormula.Builder<Atom> again = new BooleanFormula.Builder<>();
                int other = again.atom(atom("a0"));
                for (int i = 1; i <= depth; i++) {
                    other = again.and(other, again.atom(atom("a" + i)));
                }
                BooleanFormula<Atom> same = again.build();
                assertEquals(conjunction, same);
                assertEquals(conjunction.hashCode(), same.hashCode());
                assertEquals(2 * depth + 1, conjunction.size());
                assertEquals('(', FormulaText.render(conjunction).charAt(0));
                BooleanFormula.Builder<Atom> rightDeep = new BooleanFormula.Builder<>();
                int[] atoms = new int[depth + 1];
                for (int i = 0; i <= depth; i++) {
                    atoms[i] = rightDeep.atom(atom("a" + i));
                }
                int right = atoms[depth];
                for (int i = depth - 1; i >= 0; i--) {
                    right = rightDeep.or(atoms[i], right);
                }
                BooleanFormula<Atom> disjunction = rightDeep.build();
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
