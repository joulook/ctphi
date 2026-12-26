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

package io.github.joulook.ctphi.cli.internal.output;

import io.github.joulook.ctphi.cli.internal.report.DiagnosticCodes;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.UnavailableDeclaration;
import io.github.joulook.ctphi.syntax.api.Availability;
import io.github.joulook.ctphi.syntax.api.ComponentFile;
import io.github.joulook.ctphi.syntax.api.CrossFileResult;
import io.github.joulook.ctphi.syntax.api.CrossFileStep;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.NetworkStep;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import io.github.joulook.ctphi.syntax.api.TgReader;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import io.github.joulook.ctphi.syntax.internal.accounting.MessageNames;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The read step of the running phase of {@code check}: it reads the model files and then the
 * property file, in command-line order, and checks them, recording each input's digest and every
 * diagnostic in the run context.
 *
 * <ol>
 *   <li>Each file is read to its end, with the static checks that need that file only. A file
 *       that cannot be opened or read gives {@code E-IO-READ} and no digest; the other files are
 *       still read. An argument longer than {@link ModelReader#MAX_FILE_LABEL} UTF-16 units as
 *       given is not read, whether or not it names a readable file: it gives {@code E-IO-READ}
 *       with the reason {@value #NOT_A_PATH} and the whole argument as its file.</li>
 *   <li>If the model files are component files ({@code .tg}) and every one was read and parsed to its
 *       end, they form one network: the checks across them run before the property file is read, so
 *       that what is wrong with the network shows whatever the property file holds.</li>
 *   <li>Once the property file has been parsed to its end, each selected check name that names no
 *       check gives {@code E-CHECK-UNKNOWN}.</li>
 *   <li>Only if every file was read and parsed to its end: the checks across all inputs, then,
 *       for each selected check without an error that resolves to a model this build reads, the
 *       availability of its features at the given level.</li>
 * </ol>
 *
 * <p>Diagnostic wording: {@code E-IO-READ} says {@value #IO_READ_MESSAGE} and a short reason;
 * {@code E-CHECK-UNKNOWN} says "no check named '&lt;id&gt;' in the property file", the name cut
 * like every name a message quotes: past its first 32 code points it is followed by
 * {@code ...}.
 *
 * <p>Under {@code --warnings-as-errors} each warning is recorded with severity {@code error}; the
 * readers and the later steps classify it by its own severity, so it suppresses nothing.
 *
 * <p>The results of the readers are closed when the step returns or throws: no later step of this
 * build uses them. The sets by which the selection is made are accounted until the step returns;
 * the list of selected names it returns is accounted by its outcome, which the caller closes once
 * the inputs are accepted or rejected. The step does not reject or accept the inputs; its caller
 * does, from the
 * outcome. A limit or an interrupt leaves the step with its exception after everything it made was
 * closed.
 */
final class ReadStep {

    /** The message of {@code E-IO-READ}, before the reason. */
    static final String IO_READ_MESSAGE = "cannot read the file: ";

    /** The reason of {@code E-IO-READ} for an argument that is not a path the tool reads. */
    static final String NOT_A_PATH = "not a valid path";

    /** The name of the network of component files when none is given. */
    static final String NETWORK_NAME = "system";

    /**
     * A test hook, null in a run: called with the caller's list of model paths at the entry of the
     * reading, so that a test can see that the step reads the list it was given.
     */
    static volatile Consumer<List<String>> readingHook;

    /**
     * A test hook, null in a run: called at each hand-over, with {@code "result"} when a reader's
     * result or a reservation of the step passes to the list of what the step holds, and
     * {@code "outcome"} when the selected list passes to the outcome, just before the new holder
     * takes it.
     */
    static volatile Consumer<String> handOverHook;

    /**
     * What the step found: whether an error was recorded, by its published severity, and the names
     * of the selected checks, in property-file order (empty when the property file was not parsed
     * to its end). The outcome accounts its list of names, {@code 16} bytes and per name a slot and
     * the name's text; the caller closes it once the inputs are accepted or rejected.
     */
    static final class Outcome implements Accounted {

        private final boolean hasError;
        private final List<String> selected;
        private final Reservation storage;

        private Outcome(boolean hasError, List<String> selected, Reservation storage) {
            this.hasError = hasError;
            this.selected = selected;
            this.storage = storage;
        }

        /**
         * Returns whether an error was recorded.
         *
         * @return whether an error was recorded
         */
        boolean hasError() {
            return hasError;
        }

        /**
         * Returns the names of the selected checks, in property-file order.
         *
         * @return the names, unmodifiable
         */
        List<String> selected() {
            return selected;
        }

        @Override
        public long accountedBytes() {
            return storage.accountedBytes();
        }

        @Override
        public boolean isClosed() {
            return storage.isClosed();
        }

        @Override
        public void close() {
            storage.close();
        }
    }

    private final RunContext context;
    private final DiagnosticSink publish;
    private final boolean warningsAsErrors;
    private boolean hasError;

    private ReadStep(RunContext context, DiagnosticSink publish, boolean warningsAsErrors) {
        this.context = context;
        this.publish = publish;
        this.warningsAsErrors = warningsAsErrors;
    }

    /**
     * Runs the step.
     *
     * @param context the run context, of kind {@code check}, whose inputs are the model files and
     *     then the property file, in this order; it records the digests
     * @param publish where each diagnostic goes, with the severity it is published with:
     *     {@code context::diagnostic}, or a sink that forwards to it
     * @param modelPaths the model files, as given on the command line; borrowed, not copied, so
     *     the caller must not change the list during the call
     * @param propertyPath the property file, as given on the command line
     * @param networkName the name of the network that component files form; not used for other models
     * @param selection the check names given with {@code --check}, or null for every check
     * @param warningsAsErrors whether warnings are recorded as errors
     * @param level the level of the build for the availability of features
     * @return the outcome, which the caller closes
     * @throws NullPointerException if {@code context}, {@code publish}, {@code modelPaths}, an
     *     element of it, {@code propertyPath} or {@code networkName} is null
     * @throws IllegalArgumentException if some of the model files are component files and others are
     *     not, or {@code networkName} is not the name of a network; nothing is read then
     * @throws LimitExceeded if a limit is reached, also when the context cannot keep a diagnostic
     * @throws Interrupted if the run is interrupted
     */
    static Outcome run(RunContext context, DiagnosticSink publish, List<String> modelPaths, String propertyPath,
            String networkName, List<String> selection, boolean warningsAsErrors, int level) {
        if (context == null) {
            throw new NullPointerException("context");
        }
        if (publish == null) {
            throw new NullPointerException("publish");
        }
        // The list is borrowed, not copied: the caller must not change it during the call.
        if (modelPaths == null) {
            throw new NullPointerException("modelPaths");
        }
        for (int index = 0; index < modelPaths.size(); index++) {
            if (modelPaths.get(index) == null) {
                throw new NullPointerException("modelPaths[" + index + "]");
            }
        }
        if (propertyPath == null) {
            throw new NullPointerException("propertyPath");
        }
        if (networkName == null) {
            throw new NullPointerException("networkName");
        }
        if (!NetworkStep.isNetworkName(networkName)) {
            throw new IllegalArgumentException("not a name of a network");
        }
        boolean network = !modelPaths.isEmpty() && isComponent(modelPaths.get(0));
        for (String path : modelPaths) {
            if (isComponent(path) != network) {
                throw new IllegalArgumentException("component files and other model files in one run");
            }
        }
        return new ReadStep(context, publish, warningsAsErrors).read(modelPaths, propertyPath,
                network ? networkName : null, selection, level);
    }

    /** Tells whether a model argument names a component file, by its extension. */
    private static boolean isComponent(String path) {
        return InputKind.ofFileName(path).orElse(null) == InputKind.TG;
    }

    private Outcome read(List<String> modelPaths, String propertyPath, String networkName, List<String> selection,
            int level) {
        Consumer<List<String>> hook = readingHook;
        if (hook != null) {
            hook.accept(modelPaths);
        }
        Budget budget = context.budget();
        // The lists across files are accounted by capacity in one reservation, made before either
        // list and closed last, after every result held is closed.
        Reservation lists = budget.reserve(0);
        try {
            GrowingList<Accounted> held = new GrowingList<>(lists, budget.meter());
            try {
                return read(modelPaths, propertyPath, networkName, selection, level, held, lists);
            } finally {
                for (Accounted result : held.view()) {
                    result.close();
                }
            }
        } finally {
            lists.close();
        }
    }

    /**
     * Reads every file and selects the checks; the results it reads are added to {@code held},
     * which the caller closes, and the list of model files is accounted in {@code lists}.
     * {@code networkName} is null unless the model files are component files.
     */
    private Outcome read(List<String> modelPaths, String propertyPath, String networkName, List<String> selection,
            int level, GrowingList<Accounted> held, Reservation lists) {
        Budget budget = context.budget();
        DiagnosticSink sink = this::record;
        GrowingList<ModelFile> models = new GrowingList<>(lists, budget.meter());
        ModelDeclaration network = null;
        boolean allParsed = true;
        if (networkName == null) {
            for (int index = 0; index < modelPaths.size(); index++) {
                allParsed &= model(index, modelPaths.get(index), held, models);
            }
        } else {
            GrowingList<ComponentFile> components = new GrowingList<>(lists, budget.meter());
            for (int index = 0; index < modelPaths.size(); index++) {
                allParsed &= component(index, modelPaths.get(index), held, components);
            }
            if (allParsed) {
                // Before the property file: what is wrong with the network does not depend on it.
                network = NetworkStep.run(components.view(), networkName, budget, sink);
                hold(held, network);
            }
        }
        PropertyFile properties = null;
        if (tooLong(propertyPath)) {
            unreadable(propertyPath, NOT_A_PATH);
        } else {
            try {
                properties = PropertyReader.readCtp(Path.of(propertyPath), propertyPath, budget, sink);
            } catch (IOException | InvalidPathException e) {
                unreadable(propertyPath, reason(e));
            }
        }
        if (properties != null) {
            hold(held, properties);
            context.inputRead(modelPaths.size(), properties.sha256());
        }
        // The selected list's reservation, held here until the outcome takes it.
        Reservation storage = budget.reserve(0);
        try {
            List<String> selected = List.of();
            if (properties == null || !properties.parsed()) {
                storage.add(Estimates.ARRAY_HEADER);
            } else {
                hold(held, chargeSelectionSets(budget, properties.checks().size(), selection));
                selected = select(properties.checks(), selection, budget.meter(), storage);
                if (allParsed) {
                    CrossFileResult crossFile = network == null
                            ? CrossFileStep.run(models.view(), properties, budget, sink)
                            : CrossFileStep.runOnNetwork(network, properties, budget, sink);
                    hold(held, crossFile);
                    Set<String> chosen = new HashSet<>(selected);
                    Budget.Meter meter = budget.meter();
                    for (int index = 0; index < properties.checks().size(); index++) {
                        meter.tick();
                        CheckDeclaration check = properties.checks().get(index);
                        ModelDeclaration model = crossFile.model(index);
                        if (chosen.contains(check.check().id().text()) && !crossFile.hasError(index)
                                && model != null && !(model instanceof UnavailableDeclaration)) {
                            Availability.firstUnavailable(check, model, level, budget).ifPresent(sink::report);
                        }
                    }
                }
            }
            handOver("outcome");
            Outcome outcome = new Outcome(hasError, selected, storage);
            storage = null;
            return outcome;
        } finally {
            if (storage != null) {
                storage.close();
            }
        }
    }

    /** Reads one model file; returns whether it was read and parsed to its end. */
    private boolean model(int index, String path, GrowingList<Accounted> held, GrowingList<ModelFile> models) {
        ModelFile model = null;
        if (tooLong(path)) {
            unreadable(path, NOT_A_PATH);
        } else {
            try {
                model = ModelReader.readCtm(Path.of(path), path, context.budget(), this::record);
            } catch (IOException | InvalidPathException e) {
                unreadable(path, reason(e));
            }
        }
        if (model == null) {
            return false;
        }
        hold(held, model);
        models.add(model);
        context.inputRead(index, model.sha256());
        return model.parsed();
    }

    /** Reads one component file; returns whether it was read and parsed to its end. */
    private boolean component(int index, String path, GrowingList<Accounted> held,
            GrowingList<ComponentFile> components) {
        ComponentFile component = null;
        if (tooLong(path)) {
            unreadable(path, NOT_A_PATH);
        } else {
            try {
                component = TgReader.readTg(Path.of(path), path, context.budget(), this::record);
            } catch (IOException | InvalidPathException e) {
                unreadable(path, reason(e));
            }
        }
        if (component == null) {
            return false;
        }
        hold(held, component);
        components.add(component);
        context.inputRead(index, component.sha256());
        return component.parsed();
    }

    /** Calls the hand-over test hook, if a test set one. */
    private static void handOver(String what) {
        Consumer<String> hook = handOverHook;
        if (hook != null) {
            hook.accept(what);
        }
    }

    /**
     * Registers a result for closing; if the registration itself fails, the result is closed at
     * once, so that it never lacks an owner.
     */
    private static void hold(GrowingList<Accounted> held, Accounted result) {
        boolean registered = false;
        try {
            handOver("result");
            held.add(result);
            registered = true;
        } finally {
            if (!registered) {
                result.close();
            }
        }
    }

    /**
     * Reserves the sets by which the selection is made, until the step returns: per check an entry
     * in the set of check names, in the set of names taken and in the set of chosen names; per
     * given check name an entry in the set of given names; and the allowance for the tables of
     * each set that is made (three, and the set of given names when names are given).
     */
    private static Reservation chargeSelectionSets(Budget budget, int checks, List<String> selection) {
        long given = selection == null ? 0 : selection.size();
        long sets = selection == null ? 3 : 4;
        return budget.reserve(3 * Estimates.SET_ENTRY * checks + Estimates.SET_ENTRY * given
                + sets * Estimates.TABLE_ALLOWANCE);
    }

    /**
     * Returns the names of the selected checks in property-file order, and records
     * {@code E-CHECK-UNKNOWN} for each given name that names no check. The selected names are
     * counted first, with the length of each; their list is then reserved in {@code storage},
     * 16 bytes and per name a slot and its text, and only then made at its exact size.
     */
    private List<String> select(List<CheckDeclaration> checks, List<String> selection, Budget.Meter meter,
            Reservation storage) {
        Set<String> names = new HashSet<>();
        for (CheckDeclaration check : checks) {
            meter.tick();
            names.add(check.check().id().text());
        }
        Set<String> wanted = selection == null ? names : new HashSet<>(selection);
        if (selection != null) {
            for (String name : selection) {
                meter.tick();
                if (!names.contains(name)) {
                    record(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.CHECK_UNKNOWN, null, 0, 0,
                            "no check named '" + MessageNames.cut(name) + "' in the property file"));
                }
            }
        }
        Set<String> taken = new HashSet<>();
        int count = 0;
        long bytes = Estimates.ARRAY_HEADER;
        for (CheckDeclaration check : checks) {
            meter.tick();
            String name = check.check().id().text();
            if (wanted.contains(name) && taken.add(name)) {
                count++;
                bytes += Estimates.SLOT + Estimates.string(name.length());
            }
        }
        storage.add(bytes);
        String[] selected = new String[count];
        int next = 0;
        for (CheckDeclaration check : checks) {
            meter.tick();
            String name = check.check().id().text();
            // Only the first check of each selected name is still in the set.
            if (taken.remove(name)) {
                selected[next++] = name;
            }
        }
        return Collections.unmodifiableList(Arrays.asList(selected));
    }

    /**
     * Returns whether an argument is longer than the tool reads: more than
     * {@link ModelReader#MAX_FILE_LABEL} UTF-16 units as given, whatever path it resolves to.
     */
    private static boolean tooLong(String argument) {
        return argument.length() > ModelReader.MAX_FILE_LABEL;
    }

    /** Returns the reason that {@code E-IO-READ} gives for a failure to open or read a file. */
    private static String reason(Exception failure) {
        if (failure instanceof NoSuchFileException) {
            return "no such file";
        } else if (failure instanceof AccessDeniedException) {
            return "permission denied";
        } else if (failure instanceof InvalidPathException) {
            return NOT_A_PATH;
        }
        return "an input or output error";
    }

    /** Records {@code E-IO-READ} for a file that was not read, with the whole argument as its file. */
    private void unreadable(String path, String reason) {
        record(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.IO_READ, path, 0, 0,
                IO_READ_MESSAGE + reason));
    }

    /** Records a diagnostic in the context, as an error under {@code --warnings-as-errors}. */
    private void record(Diagnostic diagnostic) {
        Diagnostic published = diagnostic;
        if (warningsAsErrors && diagnostic.severity() == Diagnostic.Severity.WARNING) {
            published = new Diagnostic(Diagnostic.Severity.ERROR, diagnostic.code(), diagnostic.file(),
                    diagnostic.line(), diagnostic.column(), diagnostic.message());
        }
        publish.report(published);
        hasError |= published.severity() == Diagnostic.Severity.ERROR;
    }
}
