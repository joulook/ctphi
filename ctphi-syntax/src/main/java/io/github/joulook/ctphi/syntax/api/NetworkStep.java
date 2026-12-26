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

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.FileReading;
import io.github.joulook.ctphi.syntax.internal.NetworkRules;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.util.ArrayList;
import java.util.List;

/**
 * Makes one network of the component files given, after every one was read to its end: it applies
 * the checks that need all of them, and, if no file and no check has an error, joins their automata.
 * It composes nothing and builds no state.
 *
 * <p>The checks: a component name that two files have ({@code E-TG-NAME}); a clock that two
 * components declare ({@code E-TG-CLOCK-DUP}); a label that three or more components list in
 * {@code #sync} ({@code E-TG-SYNC-ARITY}), that one component lists and another uses without listing
 * it ({@code E-TG-SYNC-MIXED}), that only one component lists, and uses
 * ({@code E-TG-SYNC-ALONE}), or that several use and none lists ({@code W-TG-LOCAL-SHARED}); and a name
 * that is a proposition and a label on an edge ({@code E-TG-NAME-CLASH}).
 */
public final class NetworkStep {

    private NetworkStep() {
    }

    /**
     * Tells whether a name can be that of a network: an identifier that is no reserved word of
     * property files.
     *
     * @param name the name
     * @return whether {@link #run} accepts it
     * @throws NullPointerException if {@code name} is null
     */
    public static boolean isNetworkName(String name) {
        return NetworkRules.isNetworkName(name);
    }

    /**
     * Runs the step. Each diagnostic goes to the sink as it is found, with the file it names.
     *
     * <p>If a file or the step has an error, the result is an {@link InvalidDeclaration} of kind
     * {@link ModelDeclaration.Kind#NETWORK} without names, and the files keep what they hold.
     * Otherwise it is a {@link NetworkDeclaration}, which has taken the automata out of the files:
     * closing it closes them, and closing a file closes its names only. If the step throws, the files
     * still hold their automata.
     *
     * @param files the results of reading the component files, in the order of the network
     * @param name the name of the network
     * @param budget the budget, polled and charged; what the step reserves for itself is given back
     *     whatever it throws
     * @param sink where the diagnostics go
     * @return the declaration, which the caller closes; its file is that of the first component, and
     *     its name stands at line 1, column 1
     * @throws NullPointerException if an argument or an element of {@code files} is null
     * @throws IllegalArgumentException if there is no file, a file was not read to its end, or
     *     {@code name} is not an identifier or is {@code true}, {@code false} or {@code fresh}
     * @throws IllegalStateException if a file is closed, or a network has taken its automaton
     * @throws LimitExceeded if a limit is reached
     * @throws Interrupted if the budget is interrupted
     */
    public static ModelDeclaration run(List<ComponentFile> files, String name, Budget budget, DiagnosticSink sink) {
        if (files == null) {
            throw new NullPointerException("files");
        }
        if (name == null) {
            throw new NullPointerException("name");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        Budget.Meter meter = budget.meter();
        for (int index = 0; index < files.size(); index++) {
            meter.tick();
            if (files.get(index) == null) {
                throw new NullPointerException("files[" + index + "]");
            }
        }
        if (files.isEmpty()) {
            throw new IllegalArgumentException("a network needs a component file");
        }
        if (!NetworkRules.isNetworkName(name)) {
            throw new IllegalArgumentException("not a name of a network");
        }
        for (ComponentFile file : files) {
            meter.tick();
            requireUsable(file);
        }
        Reservation scratch = budget.reserve(2 * (Estimates.ARRAY_HEADER + Estimates.SLOT * files.size()));
        try {
            List<FileReading.Component> components = new ArrayList<>(files.size());
            boolean failed = false;
            for (ComponentFile file : files) {
                meter.tick();
                components.add(file.read());
                failed |= file.hasError();
            }
            failed |= NetworkRules.run(components, scratch, meter, sink);
            Name networkName = new Name(name, new Position(1, 1));
            String firstFile = files.get(0).file();
            return failed ? invalid(networkName, firstFile, budget)
                    : network(files, networkName, firstFile, budget, meter);
        } finally {
            scratch.close();
        }
    }

    private static void requireUsable(ComponentFile file) {
        if (!file.parsed()) {
            throw new IllegalArgumentException(file.file() + " was not parsed to its end");
        }
        if (file.isClosed()) {
            throw new IllegalStateException(file.file() + " is closed");
        }
        if (!file.hasError() && file.automaton().isEmpty()) {
            throw new IllegalStateException("a network has taken the automaton of " + file.file());
        }
    }

    private static ModelDeclaration network(List<ComponentFile> files, Name name, String firstFile, Budget budget,
            Budget.Meter meter) {
        List<Automaton> automata = new ArrayList<>(files.size());
        for (ComponentFile file : files) {
            meter.tick();
            automata.add(file.automaton().orElseThrow());
        }
        NetworkDeclaration network = NetworkDeclaration.of(name, firstFile, automata,
                NetworkDeclaration.ExtraNames.NONE, budget);
        // The network holds the automata now. Nothing below allocates or can fail, so nothing is held twice.
        for (int index = 0; index < files.size(); index++) {
            files.get(index).releaseAutomaton();
        }
        return network;
    }

    private static ModelDeclaration invalid(Name name, String firstFile, Budget budget) {
        Reservation storage = budget.reserve(Estimates.declaration(name.text().length()) + Estimates.ARRAY_HEADER);
        ModelDeclaration declaration = null;
        try {
            declaration = new InvalidDeclaration(ModelDeclaration.Kind.NETWORK, firstFile, name, new String[0], 0,
                    storage);
            return declaration;
        } finally {
            if (declaration == null) {
                storage.close();
            }
        }
    }
}
