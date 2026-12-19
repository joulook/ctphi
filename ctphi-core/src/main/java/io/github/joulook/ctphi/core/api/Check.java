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
import java.util.Optional;

/**
 * One check of a property file, as written:
 * {@code check id [on model] option* { formula; }}.
 */
public final class Check extends TreeNode implements Positioned {

    private final Position position;
    private final Name id;
    private final Optional<Name> model;
    private final List<CheckOption> options;
    private final BooleanFormula<PropertyTerm> formula;
    private final int hash;

    /**
     * Creates the node, checking and copying the components.
     *
     * @param position the position of the keyword {@code check}
     * @param id the name of the check
     * @param model the model named after {@code on}, or empty when the check names none
     * @param options the options, in the order written
     * @param formula the formula over members and raw clauses
     * @throws NullPointerException if a component is null, or {@code options} holds a null element
     */
    public Check(
            Position position, Name id, Optional<Name> model, List<CheckOption> options,
            BooleanFormula<PropertyTerm> formula) {
        PropertyArgs.nonNull(position, "position");
        PropertyArgs.nonNull(id, "id");
        PropertyArgs.nonNull(model, "model");
        options = PropertyArgs.copy(options, "options");
        PropertyArgs.nonNull(formula, "formula");
        this.position = position;
        this.id = id;
        this.model = model;
        this.options = options;
        this.formula = formula;
        this.hash = hashOf(Check.class, position, id, model, options, formula);
    }

    /**
     * Returns the position of the keyword {@code check}.
     *
     * @return the position of the keyword {@code check}
     */
    @Override
    public Position position() {
        return position;
    }

    /**
     * Returns the name of the check.
     *
     * @return the name of the check
     */
    public Name id() {
        return id;
    }

    /**
     * Returns the model named after {@code on}, or empty when the check names none.
     *
     * @return the model named after {@code on}, or empty when the check names none
     */
    public Optional<Name> model() {
        return model;
    }

    /**
     * Returns the options, in the order written, repetitions kept.
     *
     * @return the options, in the order written, repetitions kept
     */
    public List<CheckOption> options() {
        return options;
    }

    /**
     * Returns the formula over members and raw clauses.
     *
     * @return the formula over members and raw clauses
     */
    public BooleanFormula<PropertyTerm> formula() {
        return formula;
    }

    @Override
    Object[] parts() {
        return new Object[] {position, id, model, options, formula};
    }

    @Override
    int storedHash() {
        return hash;
    }
}
