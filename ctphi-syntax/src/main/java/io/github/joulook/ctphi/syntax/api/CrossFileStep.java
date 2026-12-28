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

package io.github.joulook.ctphi.syntax.api;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.CrossFileRules;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.util.ArrayList;
import java.util.List;

/**
 * The static checks that need all inputs, run after every input file was read and parsed to its
 * end, and never otherwise: a declaration name that an earlier model file also declares
 * ({@code E-CTM-NAME-DUP}); the model of each check ({@code E-CTP-ON}); and, for each check whose
 * model resolves to a dtg, the names it uses ({@code E-CTP-UNKNOWN-NAME},
 * {@code E-CTP-NOT-EVENT}), {@code time dense} ({@code E-CTP-DENSE}), causal members
 * ({@code E-CTP-CAUSAL}) and the option {@code names} ({@code E-CTP-OPTION}).
 * For a check whose model resolves to a network, only the last two hold: {@code time dense} is
 * allowed there, and the names that the check uses are not looked up yet.
 *
 * <p>A check resolves to the earliest declaration of the name after its {@code on}, in
 * command-line order and then file order; without {@code on}, to the only model given, where the
 * models given are the distinct declaration names. A check whose model is a declaration this
 * build does not read is not checked further.
 */
public final class CrossFileStep {

    private CrossFileStep() {
    }

    /**
     * Runs the step. Each diagnostic goes to the sink as it is found, with the file it names.
     *
     * @param models the results of reading the model files, in command-line order
     * @param properties the result of reading the property file
     * @param budget the budget, polled and charged; what the step reserves for itself is given
     *     back whatever it throws
     * @param sink where the diagnostics go
     * @return what the step found per check, held by the caller
     * @throws NullPointerException if an argument or an element of {@code models} is null
     * @throws IllegalArgumentException if a file was not parsed to its end
     * @throws IllegalStateException if a result is closed
     * @throws LimitExceeded if a limit is reached
     * @throws Interrupted if the budget is interrupted
     */
    public static CrossFileResult run(List<ModelFile> models, PropertyFile properties, Budget budget,
            DiagnosticSink sink) {
        if (models == null) {
            throw new NullPointerException("models");
        }
        if (properties == null) {
            throw new NullPointerException("properties");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        requireUsable(models);
        requireUsable(properties.parsed(), properties.isClosed(), properties.file());
        Reservation list = reserveLists(budget, models);
        try {
            return apply(declarationsOf(models), properties.checks(), budget, sink);
        } finally {
            list.close();
        }
    }

    /**
     * Runs the part of the step that needs no property file: each declaration whose name an earlier
     * model file declares too gives {@code E-CTM-NAME-DUP}, with the file it stands in.
     *
     * @param models the results of reading the model files, in command-line order
     * @param budget the budget, polled and charged; all is given back on return, whatever is thrown
     * @param sink where the diagnostics go
     * @throws NullPointerException if an argument or an element of {@code models} is null
     * @throws IllegalArgumentException if a file was not parsed to its end
     * @throws IllegalStateException if a result is closed
     * @throws LimitExceeded if a limit is reached
     * @throws Interrupted if the budget is interrupted
     */
    public static void declarations(List<ModelFile> models, Budget budget, DiagnosticSink sink) {
        if (models == null) {
            throw new NullPointerException("models");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        requireUsable(models);
        Reservation list = reserveLists(budget, models);
        try {
            CrossFileRules.declarations(declarationsOf(models), budget, sink);
        } finally {
            list.close();
        }
    }

    /** Reserves the list of the files' declaration lists, whose size is known; the inner lists are the results' own. */
    private static Reservation reserveLists(Budget budget, List<ModelFile> models) {
        return budget.reserve(Estimates.ARRAY_HEADER + Estimates.SLOT * models.size());
    }

    private static List<List<ModelDeclaration>> declarationsOf(List<ModelFile> models) {
        List<List<ModelDeclaration>> declarations = new ArrayList<>(models.size());
        for (ModelFile model : models) {
            declarations.add(model.declarations());
        }
        return declarations;
    }

    /**
     * Runs the step on a network, the only model of its run. It checks what the kind of the model
     * decides: a check that names another model ({@code E-CTP-ON}), causal members
     * ({@code E-CTP-CAUSAL}) and the option {@code names} ({@code E-CTP-OPTION}). The names that a
     * check uses are not looked up in a network yet, and {@code time dense} is written for networks.
     * This holds for a network with an error as well.
     *
     * @param network the network, or the declaration that stands for one with an error
     * @param properties the result of reading the property file
     * @param budget the budget, polled and charged; what the step reserves for itself is given
     *     back whatever it throws
     * @param sink where the diagnostics go
     * @return what the step found per check, held by the caller
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if {@code network} is of another kind, or the property file
     *     was not parsed to its end
     * @throws IllegalStateException if the network or the result is closed
     * @throws LimitExceeded if a limit is reached
     * @throws Interrupted if the budget is interrupted
     */
    public static CrossFileResult runOnNetwork(ModelDeclaration network, PropertyFile properties, Budget budget,
            DiagnosticSink sink) {
        if (network == null) {
            throw new NullPointerException("network");
        }
        if (properties == null) {
            throw new NullPointerException("properties");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        if (network.kind() != ModelDeclaration.Kind.NETWORK) {
            throw new IllegalArgumentException("a " + network.kind().keyword() + " is no network");
        }
        if (network.isClosed()) {
            throw new IllegalStateException("the network is closed");
        }
        requireUsable(properties.parsed(), properties.isClosed(), properties.file());
        return apply(List.of(List.of(network)), properties.checks(), budget, sink);
    }

    /** Runs the rules on the declarations of each file and makes the result. */
    private static CrossFileResult apply(List<List<ModelDeclaration>> declarations, List<CheckDeclaration> checks,
            Budget budget, DiagnosticSink sink) {
        CrossFileRules.Outcome outcome = CrossFileRules.run(declarations, checks, budget, sink);
        // The outcome's reservation stays owned here until the result that takes it exists.
        CrossFileResult result = null;
        try {
            ModelReader.beforeConstruction();
            result = new CrossFileResult(outcome.models(), outcome.errors(), outcome.storage());
        } finally {
            if (result == null) {
                outcome.storage().close();
            }
        }
        return result;
    }

    private static void requireUsable(List<ModelFile> models) {
        for (int index = 0; index < models.size(); index++) {
            ModelFile model = models.get(index);
            if (model == null) {
                throw new NullPointerException("models[" + index + "]");
            }
            requireUsable(model.parsed(), model.isClosed(), model.file());
        }
    }

    private static void requireUsable(boolean parsed, boolean closed, String file) {
        if (!parsed) {
            throw new IllegalArgumentException(file + " was not parsed to its end");
        }
        if (closed) {
            throw new IllegalStateException(file + " is closed");
        }
    }
}
