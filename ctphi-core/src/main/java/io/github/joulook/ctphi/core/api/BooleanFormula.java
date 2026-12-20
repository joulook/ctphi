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
 * atom. It holds no reservation of its own: {@link Builder#build} and {@link #of} charge its
 * bytes to the reservation their caller gives them.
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
     * Returns the formula that is one atom, accounted in {@code target} like a formula of
     * {@link Builder#build}; the builder it uses is accounted until then in a reservation of its
     * own on the same budget.
     *
     * @param <A> the type of the atoms
     * @param atom the atom
     * @param target the reservation that takes the accounting of the formula
     * @param meter the meter that counts the work
     * @return the formula
     * @throws NullPointerException if an argument or the atom's position is null
     * @throws LimitExceeded if the bytes exceed the memory limit or the deadline has passed
     * @throws Interrupted if the budget is interrupted
     */
    public static <A extends Positioned> BooleanFormula<A> of(A atom, Reservation target, Budget.Meter meter) {
        PropertyArgs.nonNull(atom, "atom");
        PropertyArgs.nonNull(target, "target");
        PropertyArgs.nonNull(meter, "meter");
        target.budget().poll();
        Reservation scratch = target.budget().reserve(0);
        try {
            Builder<A> builder = new Builder<>(scratch, meter);
            builder.atom(atom);
            return builder.build(target);
        } finally {
            scratch.close();
        }
    }

    /**
     * Returns the bytes a formula of {@code size} nodes and {@code atoms} atoms accounts: the
     * object, 40, and its five arrays at exact length, each with a header of 16 (one byte per
     * operator, two of 4 bytes per operand, 8 per atom and 8 per position, rounded up to 8).
     */
    private static long storageBytes(int size, int atoms) {
        return 40 + roundUp8(16L + size) + 2 * roundUp8(16L + 4L * size) + 16 + 8L * atoms + 16 + 8L * size;
    }

    private static long roundUp8(long bytes) {
        return (bytes + 7) & ~7L;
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
     * <p>Memory: the builder accounts its arrays in a reservation that its caller gives it and
     * owns: 18 bytes per node slot of capacity (the operator, two operands, the flag that an
     * operator took the node, and its position), 8 per atom slot, and 96 for the headers of its
     * six arrays. No array is made
     * before its bytes are reserved. The arrays grow by doubling: the whole new capacity is
     * reserved, the arrays are copied, and the old capacity is given back; if the growth fails, the
     * new capacity is given back. {@link #build} reserves the formula in its target before the
     * copy and gives the builder's bytes back to the caller's reservation after it.
     *
     * <p>Work, counted on the meter as array lengths: a growth of the node arrays 5 units per node
     * copied and of the atom array its length; {@link #build} 9 per node and 2 per atom (the scan,
     * the copies and the hash).
     *
     * @param <A> the type of the atoms
     */
    public static final class Builder<A extends Positioned> {

        /** The most nodes a formula can have. */
        public static final int MAX_NODES = Integer.MAX_VALUE - 8;

        /** The accounted bytes of one node slot: operator 1, operands 4 + 4, flag 1, position 8. */
        private static final long NODE_SLOT_BYTES = 18;
        /** The accounted bytes of one atom slot. */
        private static final long ATOM_SLOT_BYTES = 8;
        /** The headers of the six arrays. */
        private static final long HEADER_BYTES = 96;
        /** The node slots made at first. */
        private static final int FIRST_NODES = 8;
        /** The atom slots made at first. */
        private static final int FIRST_ATOMS = 4;

        private byte[] operators;
        private int[] first;
        private int[] second;
        private boolean[] taken;
        private Object[] atoms;
        private Position[] positions;
        private int size;
        private int atomCount;
        private boolean built;
        /** Accounts the arrays; the caller owns it. */
        private final Reservation storage;
        /** Counts the copies and the scans of the arrays. */
        private final Budget.Meter meter;

        /**
         * Creates an empty builder: reserves its first capacities, 8 node slots and 4 atom slots
         * with the headers of its arrays (272 bytes), in {@code storage}, and then makes them. The
         * work is counted on {@code meter}, which polls as its units come due.
         *
         * @param storage the reservation that accounts the arrays; the caller owns and closes it
         * @param meter the meter
         * @throws NullPointerException if an argument is null
         * @throws LimitExceeded if the deadline has passed or the first capacities exceed the memory
         *     limit
         * @throws Interrupted if the budget is interrupted
         */
        public Builder(Reservation storage, Budget.Meter meter) {
            this.storage = PropertyArgs.nonNull(storage, "storage");
            this.meter = PropertyArgs.nonNull(meter, "meter");
            storage.budget().poll();
            long bytes = bytes(FIRST_NODES, FIRST_ATOMS);
            storage.add(bytes);
            boolean made = false;
            try {
                operators = new byte[FIRST_NODES];
                first = new int[FIRST_NODES];
                second = new int[FIRST_NODES];
                taken = new boolean[FIRST_NODES];
                positions = new Position[FIRST_NODES];
                atoms = new Object[FIRST_ATOMS];
                made = true;
            } finally {
                if (!made) {
                    storage.remove(bytes);
                }
            }
        }

        /** Returns the bytes the arrays account at the given capacities. */
        private static long bytes(int nodeSlots, int atomSlots) {
            return NODE_SLOT_BYTES * nodeSlots + ATOM_SLOT_BYTES * atomSlots + HEADER_BYTES;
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
                int capacity = grown(atoms.length);
                storage.add(ATOM_SLOT_BYTES * capacity);
                boolean grown = false;
                try {
                    meter.add(atoms.length);
                    atoms = Arrays.copyOf(atoms, capacity);
                    grown = true;
                } finally {
                    if (!grown) {
                        storage.remove(ATOM_SLOT_BYTES * capacity);
                    }
                }
                storage.remove(ATOM_SLOT_BYTES * atomCount);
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
         * Returns the formula whose root is the last node added, accounted in {@code target}: its
         * bytes are reserved there before the copy, and the builder's are given back to its own
         * reservation after it. The builder cannot be used afterwards.
         *
         * @param target the reservation that takes the accounting of the formula
         * @return the formula
         * @throws NullPointerException if {@code target} is null
         * @throws IllegalStateException if the formula is built, no node was added, or a node other
         *     than the last was taken by no operator
         * @throws Interrupted if the budget is interrupted
         * @throws LimitExceeded if the formula exceeds the memory limit or the deadline has passed
         */
        public BooleanFormula<A> build(Reservation target) {
            PropertyArgs.nonNull(target, "target");
            checkOpen();
            if (size == 0) {
                throw new IllegalStateException("a formula has at least one node");
            }
            storage.budget().poll();
            // The scan, then the four copies of the node arrays, the copy of the atoms and the
            // hash of the copies.
            meter.add(size);
            for (int node = 0; node < size - 1; node++) {
                if (!taken[node]) {
                    throw new IllegalStateException("node " + node + " is not an operand of any operator");
                }
            }
            meter.add(8L * size + 2L * atomCount);
            long bytes = storageBytes(size, atomCount);
            target.add(bytes);
            BooleanFormula<A> formula = null;
            try {
                formula = new BooleanFormula<>(Arrays.copyOf(operators, size), Arrays.copyOf(first, size),
                        Arrays.copyOf(second, size), Arrays.copyOf(atoms, atomCount), Arrays.copyOf(positions, size));
            } finally {
                if (formula == null) {
                    target.remove(bytes);
                }
            }
            built = true;
            storage.remove(bytes(operators.length, atoms.length));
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
                storage.add(NODE_SLOT_BYTES * capacity);
                boolean grown = false;
                try {
                    meter.add(5L * size);
                    byte[] newOperators = Arrays.copyOf(operators, capacity);
                    int[] newFirst = Arrays.copyOf(first, capacity);
                    int[] newSecond = Arrays.copyOf(second, capacity);
                    boolean[] newTaken = Arrays.copyOf(taken, capacity);
                    Position[] newPositions = Arrays.copyOf(positions, capacity);
                    operators = newOperators;
                    first = newFirst;
                    second = newSecond;
                    taken = newTaken;
                    positions = newPositions;
                    grown = true;
                } finally {
                    if (!grown) {
                        storage.remove(NODE_SLOT_BYTES * capacity);
                    }
                }
                storage.remove(NODE_SLOT_BYTES * size);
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
