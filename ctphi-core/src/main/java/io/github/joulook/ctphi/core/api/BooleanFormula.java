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

import java.util.Arrays;

/**
 * An immutable Boolean formula over atoms: atoms combined with negation, binary conjunction and
 * binary disjunction, as written, so {@code a || b || c} is {@code (a || b) || c}. Parentheses are
 * not kept; they only group.
 *
 * <p>The formula is a tree of nodes stored in arrays, children before their parents, so the root
 * is the last node. Nodes are numbered from 0. Nothing here recurses over the depth of the
 * formula: building, comparing, hashing and {@link #toString} run in time and stack independent of
 * the nesting, so a formula nested a million levels deep is as safe as a flat one. Equality is
 * structural: two formulas are equal when their trees, with equal atoms and positions at the same
 * nodes, are.
 *
 * <p>Every node has a position: an atom that of the atom, a negation that of its {@code !}, and a
 * conjunction or disjunction that of its left operand. Parentheses are not positions of nodes.
 *
 * <p>A formula keeps, per node, one byte, two {@code int}s and one reference, and one reference per
 * atom. It is not accounted with a {@link Budget}.
 *
 * @param <A> the type of the atoms, immutable and with value equality
 */
public final class BooleanFormula<A extends Positioned> {

    /** The kinds of node of a formula. */
    public enum Operator {
        /** An atom, a leaf of the tree. */
        ATOM,
        /** The negation of one operand, written {@code !}. */
        NOT,
        /** The conjunction of two operands, written {@code &&}. */
        AND,
        /** The disjunction of two operands, written {@code ||}. */
        OR
    }

    private static final Operator[] OPERATORS = Operator.values();

    private final byte[] operators;
    /** Per node: the atom's index for an atom, otherwise the (first) operand. */
    private final int[] first;
    /** Per node: the second operand of a conjunction or disjunction, otherwise -1. */
    private final int[] second;
    private final Object[] atoms;
    private final Position[] positions;
    private final int hash;

    private BooleanFormula(byte[] operators, int[] first, int[] second, Object[] atoms, Position[] positions) {
        this.operators = operators;
        this.first = first;
        this.second = second;
        this.atoms = atoms;
        this.positions = positions;
        int h = Arrays.hashCode(operators);
        h = 31 * h + Arrays.hashCode(first);
        h = 31 * h + Arrays.hashCode(second);
        h = 31 * h + Arrays.hashCode(atoms);
        this.hash = 31 * h + Arrays.hashCode(positions);
    }

    /**
     * Returns the formula that is one atom.
     *
     * @param <A> the type of the atoms
     * @param atom the atom
     * @return the formula
     * @throws NullPointerException if {@code atom} is null
     */
    public static <A extends Positioned> BooleanFormula<A> of(A atom) {
        Builder<A> builder = new Builder<>();
        builder.atom(atom);
        return builder.build();
    }

    /**
     * Returns the number of nodes.
     *
     * @return the number of nodes, at least 1
     */
    public int size() {
        return operators.length;
    }

    /**
     * Returns the root, the last node.
     *
     * @return the number of the root
     */
    public int root() {
        return operators.length - 1;
    }

    /**
     * Returns the kind of a node.
     *
     * @param node the node
     * @return its operator
     * @throws IndexOutOfBoundsException if there is no such node
     */
    public Operator operator(int node) {
        return OPERATORS[operators[node]];
    }

    /**
     * Returns the operand of a negation, or the left operand of a conjunction or disjunction.
     *
     * @param node the node
     * @return the operand, a smaller node
     * @throws IndexOutOfBoundsException if there is no such node
     * @throws IllegalArgumentException if the node is an atom
     */
    public int operand(int node) {
        if (operators[node] == Operator.ATOM.ordinal()) {
            throw new IllegalArgumentException("node " + node + " is an atom");
        }
        return first[node];
    }

    /**
     * Returns the right operand of a conjunction or disjunction.
     *
     * @param node the node
     * @return the operand, a smaller node
     * @throws IndexOutOfBoundsException if there is no such node
     * @throws IllegalArgumentException if the node is not a conjunction or disjunction
     */
    public int secondOperand(int node) {
        if (second[node] < 0) {
            throw new IllegalArgumentException("node " + node + " has no second operand");
        }
        return second[node];
    }

    /**
     * Returns the atom of an atom node.
     *
     * @param node the node
     * @return the atom
     * @throws IndexOutOfBoundsException if there is no such node
     * @throws IllegalArgumentException if the node is not an atom
     */
    @SuppressWarnings("unchecked")
    public A atom(int node) {
        if (operators[node] != Operator.ATOM.ordinal()) {
            throw new IllegalArgumentException("node " + node + " is not an atom");
        }
        return (A) atoms[first[node]];
    }

    /**
     * Returns the position of a node: that of its atom, of its {@code !}, or of its left operand.
     *
     * @param node the node
     * @return the position
     * @throws IndexOutOfBoundsException if there is no such node
     */
    public Position position(int node) {
        return positions[node];
    }

    /**
     * Returns the number of atom nodes.
     *
     * @return the number of atoms
     */
    public int atomCount() {
        return atoms.length;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof BooleanFormula<?> formula && hash == formula.hash
                && Arrays.equals(operators, formula.operators) && Arrays.equals(first, formula.first)
                && Arrays.equals(second, formula.second) && Arrays.equals(atoms, formula.atoms)
                && Arrays.equals(positions, formula.positions);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    /**
     * Returns the operator of the root, the position of the root and the number of nodes, for
     * example {@code BooleanFormula[AND, 1:16, 7 nodes]}. The text does not descend into the
     * formula, so its length does not grow with the formula.
     *
     * @return the text
     */
    @Override
    public String toString() {
        Position position = positions[root()];
        return "BooleanFormula[" + operator(root()) + ", " + position.line() + ":" + position.column() + ", "
                + size() + (size() == 1 ? " node]" : " nodes]");
    }

    /**
     * Builds a formula from its leaves up. Each method adds one node and returns its number; an
     * operator takes nodes added before it that no other operator has taken, so the nodes form a
     * tree, and {@link #build} makes the last node the root. A builder is confined to one thread.
     *
     * @param <A> the type of the atoms
     */
    public static final class Builder<A extends Positioned> {

        /** The most nodes a formula can have. */
        public static final int MAX_NODES = Integer.MAX_VALUE - 8;

        private byte[] operators = new byte[8];
        private int[] first = new int[8];
        private int[] second = new int[8];
        private boolean[] taken = new boolean[8];
        private Object[] atoms = new Object[4];
        private Position[] positions = new Position[8];
        private int size;
        private int atomCount;
        private boolean built;

        /** Creates an empty builder. */
        public Builder() {
        }

        /**
         * Returns the number of nodes added so far.
         *
         * @return the number of nodes
         */
        public int size() {
            return size;
        }

        /**
         * Adds an atom, at the position of the atom.
         *
         * @param atom the atom
         * @return the number of its node
         * @throws NullPointerException if {@code atom} or its position is null
         * @throws IllegalStateException if the formula is built, or has {@link #MAX_NODES} nodes
         */
        public int atom(A atom) {
            PropertyArgs.nonNull(atom, "atom");
            Position position = PropertyArgs.nonNull(atom.position(), "atom.position()");
            checkOpen();
            ensureRoom();
            if (atomCount == atoms.length) {
                atoms = Arrays.copyOf(atoms, grown(atoms.length));
            }
            int node = add(Operator.ATOM, atomCount, -1, position);
            atoms[atomCount++] = atom;
            return node;
        }

        /**
         * Adds the negation of a node.
         *
         * @param operand the node to negate
         * @param position the position of the {@code !}
         * @return the number of the new node
         * @throws NullPointerException if {@code position} is null
         * @throws IllegalArgumentException if {@code operand} is not a node that no operator has
         *     taken
         * @throws IllegalStateException if the formula is built, or has {@link #MAX_NODES} nodes
         */
        public int not(int operand, Position position) {
            PropertyArgs.nonNull(position, "position");
            checkOpen();
            checkOperand(operand);
            ensureRoom();
            taken[operand] = true;
            return add(Operator.NOT, operand, -1, position);
        }

        /**
         * Adds the conjunction of two nodes, at the position of the left operand.
         *
         * @param left the left operand
         * @param right the right operand
         * @return the number of the new node
         * @throws IllegalArgumentException if an operand is not a node that no operator has taken,
         *     or both are the same node
         * @throws IllegalStateException if the formula is built, or has {@link #MAX_NODES} nodes
         */
        public int and(int left, int right) {
            return binary(Operator.AND, left, right);
        }

        /**
         * Adds the disjunction of two nodes, at the position of the left operand.
         *
         * @param left the left operand
         * @param right the right operand
         * @return the number of the new node
         * @throws IllegalArgumentException if an operand is not a node that no operator has taken,
         *     or both are the same node
         * @throws IllegalStateException if the formula is built, or has {@link #MAX_NODES} nodes
         */
        public int or(int left, int right) {
            return binary(Operator.OR, left, right);
        }

        /**
         * Returns the formula whose root is the last node added. The builder cannot be used
         * afterwards.
         *
         * @return the formula
         * @throws IllegalStateException if the formula is built, no node was added, or a node other
         *     than the last was taken by no operator
         */
        public BooleanFormula<A> build() {
            checkOpen();
            if (size == 0) {
                throw new IllegalStateException("a formula has at least one node");
            }
            for (int node = 0; node < size - 1; node++) {
                if (!taken[node]) {
                    throw new IllegalStateException("node " + node + " is not an operand of any operator");
                }
            }
            built = true;
            BooleanFormula<A> formula = new BooleanFormula<>(Arrays.copyOf(operators, size),
                    Arrays.copyOf(first, size), Arrays.copyOf(second, size), Arrays.copyOf(atoms, atomCount),
                    Arrays.copyOf(positions, size));
            operators = null;
            positions = null;
            first = null;
            second = null;
            taken = null;
            atoms = null;
            return formula;
        }

        private int binary(Operator operator, int left, int right) {
            checkOpen();
            if (left == right) {
                throw new IllegalArgumentException("node " + left + " cannot be both operands");
            }
            checkOperand(left);
            checkOperand(right);
            ensureRoom();
            taken[left] = true;
            taken[right] = true;
            return add(operator, left, right, positions[left]);
        }

        private void checkOperand(int node) {
            if (node < 0 || node >= size) {
                throw new IllegalArgumentException("no node " + node);
            }
            if (taken[node]) {
                throw new IllegalArgumentException("node " + node + " is already an operand");
            }
        }

        /** Makes room for one more node, or fails without a change. */
        private void ensureRoom() {
            if (size == MAX_NODES) {
                throw new IllegalStateException("a formula has at most " + MAX_NODES + " nodes");
            }
            if (size == operators.length) {
                int capacity = grown(size);
                operators = Arrays.copyOf(operators, capacity);
                first = Arrays.copyOf(first, capacity);
                second = Arrays.copyOf(second, capacity);
                taken = Arrays.copyOf(taken, capacity);
                positions = Arrays.copyOf(positions, capacity);
            }
        }

        /** Adds a node, for which there is room. */
        private int add(Operator operator, int firstValue, int secondValue, Position position) {
            operators[size] = (byte) operator.ordinal();
            positions[size] = position;
            first[size] = firstValue;
            second[size] = secondValue;
            return size++;
        }

        private void checkOpen() {
            if (built) {
                throw new IllegalStateException("the formula is built");
            }
        }

        private static int grown(int length) {
            return (int) Math.min(MAX_NODES, 2L * length);
        }
    }
}
