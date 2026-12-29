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
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckOption;
import io.github.joulook.ctphi.core.api.Clause;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.PropertyTerm;

/**
 * Determines the first unsupported feature of a check for the supplied capability level.
 */
public final class AvailabilityRules {

    /** The capability threshold for checks on a dtg with {@code sd} members and raw clauses. */
    public static final int DTG_CHECKS = 12;

    /** The capability threshold for Boolean combinations and {@code backend lbl}. */
    public static final int COMBINATIONS = 16;

    /** The capability threshold for {@code budget}, {@code backend both} and {@code kleene}. */
    public static final int BUDGETS = 17;

    /** The capability threshold for the members other than {@code sd} and for {@code reference strict}. */
    public static final int MEMBERS = 18;

    /** The capability threshold for checks on networks. */
    public static final int NETWORKS = 19;

    /** The capability threshold for {@code time dense} on networks. */
    public static final int DENSE = 20;

    /** The capability threshold for causal members and the option {@code names}. */
    public static final int CAUSAL = 22;

    /** The capability threshold used for the option {@code lms}. */
    public static final int NEVER = Integer.MAX_VALUE;

    private Position firstPosition;
    private String firstFeature;
    private final int level;

    private final Budget.Meter meter;

    private AvailabilityRules(int level, Budget.Meter meter) {
        this.level = level;
        this.meter = meter;
    }

    /**
     * Returns the refusal of the first feature of a check, by the position of its first token,
     * that a build of the given level does not evaluate, or null if it evaluates them all.
     *
     * @param file the property file
     * @param check the check, free of errors
     * @param model the model it resolves to, available in this build
     * @param level the level of the build
     * @param meter counts one unit per option and per node
     * @return the diagnostic, or null
     */
    public static Diagnostic firstUnavailable(String file, Check check, ModelDeclaration model, int level,
            Budget.Meter meter) {
        AvailabilityRules rules = new AvailabilityRules(level, meter);
        rules.options(check, model);
        rules.formula(check.formula(), model);
        return rules.firstPosition == null ? null
                : rules.firstPosition.error(Messages.FEATURE_UNAVAILABLE, file,
                        Messages.featureUnavailable(rules.firstFeature));
    }

    private void options(Check check, ModelDeclaration model) {
        for (CheckOption option : check.options()) {
            meter.tick();
            if (option instanceof CheckOption.Backend backend) {
                if (backend.engine() == CheckOption.Backend.Engine.LBL) {
                    feature(option.position(), COMBINATIONS, "the option 'backend lbl'");
                } else if (backend.engine() == CheckOption.Backend.Engine.BOTH) {
                    feature(option.position(), BUDGETS, "the option 'backend both'");
                }
            } else if (option instanceof CheckOption.LabellingBudget) {
                feature(option.position(), BUDGETS, "the option 'budget'");
            } else if (option instanceof CheckOption.Kleene) {
                feature(option.position(), BUDGETS, "the option 'kleene'");
            } else if (option instanceof CheckOption.Reference reference
                    && reference.mode() == CheckOption.Reference.Mode.STRICT) {
                feature(option.position(), MEMBERS, "the option 'reference strict'");
            } else if (option instanceof CheckOption.Lms) {
                feature(option.position(), NEVER, "the option 'lms'");
            } else if (option instanceof CheckOption.Names) {
                feature(option.position(), CAUSAL, "the option 'names'");
            } else if (option instanceof CheckOption.Time time && time.mode() == CheckOption.Time.Mode.DENSE
                    && model.kind() == ModelDeclaration.Kind.NETWORK) {
                feature(option.position(), DENSE, "the option 'time dense'");
            }
        }
    }

    private void formula(BooleanFormula<PropertyTerm> formula, ModelDeclaration model) {
        int base = model.kind() == ModelDeclaration.Kind.NETWORK ? NETWORKS
                : model.kind() == ModelDeclaration.Kind.RDTG ? CAUSAL : DTG_CHECKS;
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            switch (formula.operator(node)) {
                case ATOM -> term(formula.atom(node), base);
                case NOT -> feature(formula.position(node), COMBINATIONS, "the operator '!'");
                case AND -> feature(formula.position(node), COMBINATIONS, "the operator '&&'");
                default -> feature(formula.position(node), COMBINATIONS, "the operator '||'");
            }
        }
    }

    /**
     * Records the constraint of a term if this level lacks it on models that are checked from {@code base}.
     * If the level has it, but not on networks, the refusal says so.
     */
    private void term(PropertyTerm term, int base) {
        String name;
        int from;
        if (term instanceof Clause clause) {
            name = "the clause '" + clause.keyword() + "'";
            from = DTG_CHECKS;
        } else {
            Member member = (Member) term;
            name = "the member '" + member.keyword() + "'";
            if (member instanceof Member.Sd) {
                from = DTG_CHECKS;
            } else if (member instanceof Member.Ec || member instanceof Member.Reaction || member instanceof Member.Age
                    || member instanceof Member.Outsync || member instanceof Member.Insync
                    || member instanceof Member.ReactionLocal) {
                from = CAUSAL;
            } else {
                from = MEMBERS;
            }
        }
        boolean onlyOnNetworks = base == NETWORKS && level >= from;
        feature(term.position(), Math.max(base, from), onlyOnNetworks ? name + " on a network" : name);
    }

    /** Records a feature available from {@code from} if this level lacks it and it comes first. */
    private void feature(Position position, int from, String feature) {
        if (level >= from) {
            return;
        }
        if (firstPosition == null || position.line() < firstPosition.line()
                || position.line() == firstPosition.line() && position.column() < firstPosition.column()) {
            firstPosition = position;
            firstFeature = feature;
        }
    }
}
