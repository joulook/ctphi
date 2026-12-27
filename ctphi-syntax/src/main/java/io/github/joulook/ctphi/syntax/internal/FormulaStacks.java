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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Positioned;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.util.Arrays;

/**
 * The parse stacks of one Boolean formula, so that no parser recurses on the nesting of its input:
 * a negation binds tighter than a conjunction, which binds tighter than a disjunction, and both
 * binary operators are associative to the left.
 *
 * <p>The stacks are accounted in a scratch reservation of their user: the operator stack 12 bytes
 * per slot of capacity (the operator and the slot of its position) and 32 per pending negation or
 * group for its position, the operand stack 4 per slot of capacity. Both grow by the growth
 * protocol of {@link GrowingList}.
 */
final class FormulaStacks {

    /** A negation, which is pending until its operand is complete. */
    static final int NOT = 0;
    /** A conjunction. */
    static final int AND = 1;
    /** A disjunction. */
    static final int OR = 2;
    /** An opening parenthesis, which is pending until it is closed. */
    static final int GROUP = 3;

    /** The accounted bytes of a slot of the operator stack: the operator and its position's slot. */
    private static final long OPERATOR_SLOT_BYTES = 4 + 8;
    /** The accounted bytes of a slot of the operand stack. */
    private static final long OPERAND_SLOT_BYTES = 4;
    /** The first capacity of each stack. */
    private static final int FIRST_STACK = 16;

    private final Reservation scratch;
    private final Budget.Meter meter;
    private int[] operators = new int[0];
    private Position[] positions = new Position[0];
    private int operatorCount;
    private int[] operands = new int[0];
    private int operandCount;

    /**
     * Creates empty stacks.
     *
     * @param scratch the reservation that accounts them; its owner closes it
     * @param meter the meter that counts the copies
     */
    FormulaStacks(Reservation scratch, Budget.Meter meter) {
        this.scratch = scratch;
        this.meter = meter;
    }

    /**
     * Returns the operator on top.
     *
     * @return the operator, or -1 if there is none
     */
    int topOperator() {
        return operatorCount == 0 ? -1 : operators[operatorCount - 1];
    }

    /**
     * Pushes a negation or an opening parenthesis, accounting its position.
     *
     * @param operator {@link #NOT} or {@link #GROUP}
     * @param position its position
     */
    void pushPending(int operator, Position position) {
        scratch.add(Estimates.POSITION);
        boolean pushed = false;
        try {
            pushOperator(operator, position);
            pushed = true;
        } finally {
            if (!pushed) {
                scratch.remove(Estimates.POSITION);
            }
        }
    }

    /**
     * Pops the pending {@code !} or {@code (} on top and returns its position; its accounting
     * moves to {@code keeper}, or is given back if {@code keeper} is null.
     *
     * @param keeper the reservation that takes the accounting of the position, or null
     * @return the position
     */
    Position popPending(Reservation keeper) {
        if (keeper == null) {
            scratch.remove(Estimates.POSITION);
        } else {
            scratch.moveTo(keeper, Estimates.POSITION);
        }
        operatorCount--;
        Position position = positions[operatorCount];
        positions[operatorCount] = null;
        return position;
    }

    /**
     * Pushes a complete operand.
     *
     * @param node its node in the builder
     */
    void pushOperand(int node) {
        if (operandCount == operands.length) {
            int larger = larger(operandCount);
            scratch.add(OPERAND_SLOT_BYTES * larger);
            boolean grown = false;
            try {
                meter.add(operandCount);
                operands = Arrays.copyOf(operands, larger);
                grown = true;
            } finally {
                if (!grown) {
                    scratch.remove(OPERAND_SLOT_BYTES * larger);
                }
            }
            scratch.remove(OPERAND_SLOT_BYTES * operandCount);
        }
        operands[operandCount++] = node;
    }

    /**
     * Returns the operand on top.
     *
     * @return its node in the builder
     */
    int topOperand() {
        return operands[operandCount - 1];
    }

    /**
     * Replaces the operand on top.
     *
     * @param node the node of the new operand
     */
    void replaceOperand(int node) {
        operands[operandCount - 1] = node;
    }

    /** Applies the binary operator on top to the two topmost operands. */
    private <A extends Positioned> void reduce(BooleanFormula.Builder<A> builder) {
        int operator = operators[--operatorCount];
        int left = operands[operandCount - 2];
        int right = operands[operandCount - 1];
        operands[operandCount - 2] = operator == AND ? builder.and(left, right) : builder.or(left, right);
        operandCount--;
    }

    private void pushOperator(int operator, Position position) {
        if (operatorCount == operators.length) {
            int larger = larger(operatorCount);
            scratch.add(OPERATOR_SLOT_BYTES * larger);
            boolean grown = false;
            try {
                meter.add(2L * operatorCount);
                int[] grownOperators = Arrays.copyOf(operators, larger);
                Position[] grownPositions = Arrays.copyOf(positions, larger);
                operators = grownOperators;
                positions = grownPositions;
                grown = true;
            } finally {
                if (!grown) {
                    scratch.remove(OPERATOR_SLOT_BYTES * larger);
                }
            }
            scratch.remove(OPERATOR_SLOT_BYTES * operatorCount);
        }
        positions[operatorCount] = position;
        operators[operatorCount++] = operator;
    }

    private int larger(int length) {
        if (length >= GrowingList.MAX_CAPACITY) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "a formula nests more than " + GrowingList.MAX_CAPACITY + " operators");
        }
        return length == 0 ? FIRST_STACK : (int) Math.min(GrowingList.MAX_CAPACITY, 2L * length);
    }

    /**
     * Applies the operators since the last open group to their operands and removes the group. A
     * parenthesis is not kept: its entry and position are dropped.
     *
     * @param <A> the type of the atoms
     * @param builder the builder of the formula
     */
    <A extends Positioned> void closeGroup(BooleanFormula.Builder<A> builder) {
        while (topOperator() != GROUP) {
            reduce(builder);
        }
        popPending(null);
    }

    /**
     * Pushes a binary operator, after the operators before it that bind at least as tightly were
     * applied.
     *
     * @param <A> the type of the atoms
     * @param operator {@link #AND} or {@link #OR}
     * @param builder the builder of the formula
     */
    <A extends Positioned> void pushBinary(int operator, BooleanFormula.Builder<A> builder) {
        while (topOperator() >= 0 && topOperator() != GROUP && (topOperator() == AND || operator == OR)) {
            reduce(builder);
        }
        pushOperator(operator, null);
    }

    /**
     * Applies the remaining operators at the end of the formula, where no group is open.
     *
     * @param <A> the type of the atoms
     * @param builder the builder of the formula
     */
    <A extends Positioned> void finish(BooleanFormula.Builder<A> builder) {
        while (topOperator() >= 0) {
            reduce(builder);
        }
    }
}
