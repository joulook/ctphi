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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Comparison;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.StateAtom;
import java.math.BigInteger;
import java.util.OptionalInt;

/**
 * The state formulas of a clause about two events, evaluated at a boundary of a path. A formula is
 * evaluated node by node, operands first, without recursion; one byte per node is accounted while it
 * runs, and each node is a unit of work.
 *
 * <p>Known limit: a comparison of two counts is one unit too, however long the counts are, although equal
 * counts are read to their last word. With very long counts, a formula with many comparisons therefore
 * works longer between two checks of the limits than its units say.
 *
 * @param model the model
 * @param first the first event of the clause
 * @param second the second event of the clause
 * @param storage takes the bytes of an evaluation
 * @param meter counts the work
 */
record StateFormulas(DtgDeclaration model, Name first, Name second, Reservation storage, Budget.Meter meter) {

    /**
     * Returns the number of an event of a model.
     *
     * @param model the model
     * @param event the event
     * @return its number
     * @throws IllegalArgumentException if the model declares no such event
     */
    static int event(DtgDeclaration model, Name event) {
        OptionalInt number = model.dtg().proposition(event.text());
        if (number.isEmpty() || number.getAsInt() >= model.eventCount()) {
            throw new IllegalArgumentException("the model has no event '" + Texts.cut(event.text()) + "'");
        }
        return number.getAsInt();
    }

    /**
     * Checks that a formula can be evaluated: the model declares its propositions, and it compares
     * the counts of the two events of the clause only, and a frozen count with the second event only.
     *
     * @param formula the formula
     * @param frozen whether the formula may use the frozen count
     * @throws IllegalArgumentException if it cannot
     */
    void require(BooleanFormula<StateAtom> formula, boolean frozen) {
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            if (formula.operator(node) != BooleanFormula.Operator.ATOM) {
                continue;
            }
            StateAtom atom = formula.atom(node);
            if (atom instanceof StateAtom.Proposition proposition) {
                proposition(proposition.name().text());
            } else if (atom instanceof StateAtom.Location location) {
                proposition(location.text());
            } else if (atom instanceof StateAtom.CountComparison count) {
                isFirst(count.left());
                isFirst(count.right());
            } else if (atom instanceof StateAtom.FreezeComparison freeze) {
                boolean ofFirst = isFirst(freeze.event());
                if (!frozen) {
                    throw new IllegalArgumentException("the clause uses a frozen count where none is defined");
                }
                if (ofFirst) {
                    throw new IllegalArgumentException("the clause compares its frozen count with the event '"
                            + Texts.cut(freeze.event().text()) + "', which is not its second event");
                }
            }
        }
    }

    /**
     * Evaluates a formula at a boundary.
     *
     * @param formula the formula
     * @param boundary the boundary: its state and the counts of the two events
     * @param frozen the frozen count, or null for a formula without one
     * @return whether the formula holds
     */
    boolean holds(BooleanFormula<StateAtom> formula, PathReplay.Boundary boundary, BigInteger frozen) {
        long bytes = Sizes.ARRAY + formula.size();
        storage.add(bytes);
        boolean[] values = new boolean[formula.size()];
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            values[node] = switch (formula.operator(node)) {
                case ATOM -> holds(formula.atom(node), boundary, frozen);
                case NOT -> !values[formula.operand(node)];
                case AND -> values[formula.operand(node)] && values[formula.secondOperand(node)];
                case OR -> values[formula.operand(node)] || values[formula.secondOperand(node)];
            };
        }
        boolean value = values[formula.root()];
        storage.remove(bytes);
        return value;
    }

    private boolean holds(StateAtom atom, PathReplay.Boundary boundary, BigInteger frozen) {
        if (atom instanceof StateAtom.Constant constant) {
            return constant.value();
        }
        if (atom instanceof StateAtom.CountComparison count) {
            return compare(count(count.left(), boundary), count.comparison(), count(count.right(), boundary));
        }
        if (atom instanceof StateAtom.FreezeComparison freeze) {
            return compare(count(freeze.event(), boundary), freeze.comparison(), frozen);
        }
        String name = atom instanceof StateAtom.Location location ? location.text()
                : ((StateAtom.Proposition) atom).name().text();
        Dtg graph = model.dtg();
        return graph.labelContains(graph.label(boundary.state()), proposition(name));
    }

    private int proposition(String name) {
        OptionalInt number = model.dtg().proposition(name);
        if (number.isEmpty()) {
            throw new IllegalArgumentException("the model has no proposition '" + Texts.cut(name) + "'");
        }
        return number.getAsInt();
    }

    private BigInteger count(Name event, PathReplay.Boundary boundary) {
        return isFirst(event) ? boundary.firstCount() : boundary.secondCount();
    }

    private boolean isFirst(Name event) {
        if (event.text().equals(first.text())) {
            return true;
        }
        if (event.text().equals(second.text())) {
            return false;
        }
        throw new IllegalArgumentException("the clause counts the event '" + Texts.cut(event.text())
                + "', which is not one of its two events");
    }

    private static boolean compare(BigInteger left, Comparison comparison, BigInteger right) {
        int order = left.compareTo(right);
        return switch (comparison) {
            case LESS -> order < 0;
            case LESS_OR_EQUAL -> order <= 0;
            case EQUAL -> order == 0;
            case GREATER_OR_EQUAL -> order >= 0;
            case GREATER -> order > 0;
        };
    }
}
