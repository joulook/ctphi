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

/** Writes a formula with every operation in parentheses, iteratively; for tests only. */
final class FormulaText {

    private FormulaText() {
    }

    /**
     * Returns the formula with every operation in parentheses, for example
     * {@code ((a && b) || (!c))}, each atom written by its own {@code toString}.
     *
     * @param formula the formula
     * @return the text
     */
    static String render(BooleanFormula<?> formula) {
        final int close = -1;
        final int and = -2;
        final int or = -3;
        StringBuilder text = new StringBuilder();
        int[] stack = new int[3 * formula.size() + 1];
        int top = 0;
        stack[top++] = formula.root();
        while (top > 0) {
            int item = stack[--top];
            if (item == close) {
                text.append(')');
            } else if (item == and) {
                text.append(" && ");
            } else if (item == or) {
                text.append(" || ");
            } else {
                switch (formula.operator(item)) {
                    case ATOM -> text.append(formula.atom(item));
                    case NOT -> {
                        text.append("(!");
                        stack[top++] = close;
                        stack[top++] = formula.operand(item);
                    }
                    default -> {
                        text.append('(');
                        stack[top++] = close;
                        stack[top++] = formula.secondOperand(item);
                        stack[top++] = formula.operator(item) == BooleanFormula.Operator.AND ? and : or;
                        stack[top++] = formula.operand(item);
                    }
                }
            }
        }
        return text.toString();
    }
}
