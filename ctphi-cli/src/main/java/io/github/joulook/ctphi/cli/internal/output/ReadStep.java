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
import io.github.joulook.ctphi.syntax.api.NetworkStep;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import io.github.joulook.ctphi.syntax.internal.accounting.MessageNames;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * The read step of the running phase of the commands that read properties: it reads the model files
 * and then the property file, in command-line order, and checks them, recording each input's digest
 * and every diagnostic in the run context. {@link #run} is the whole step, for a caller that needs
 * its outcome only; {@link #inputs} and {@link #availability} are its two parts, for a caller that
 * uses the inputs afterwards.
 *
 * <ol>
 *   <li>Each file is read to its end, with the static checks that need that file only. A file
 *       that cannot be opened or read, or whose argument is longer than the tool reads, gives
 *       {@code E-IO-READ} and no digest, as {@link ModelReading} says; the other files are still
 *       read.</li>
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
 * <p>Diagnostic wording: {@code E-CHECK-UNKNOWN} says "no check named '&lt;id&gt;' in the property
 * file", the name cut like every name a message quotes: past its first 32 code points it is
 * followed by {@code ...}.
 *
 * <p>Under {@code --warnings-as-errors} each warning is recorded with severity {@code error}; the
 * readers and the later steps classify it by its own severity, so it suppresses nothing.
 *
 * <p>{@link #run} closes the results of the readers when it returns or throws; {@link #inputs}
 * leaves them to its caller, in the {@link HeldResults} it is given. The sets by which the selection
 * is made are accounted as long as these results; the list of selected names is accounted by what the
 * step returns, which the caller closes. The step does not reject or accept the inputs; its caller
 * does. A limit or an interrupt leaves {@link #run} with its exception after everything it made was
 * closed.
 *
 * <p>{@link #run} closes every result, also when closing another one fails. Such a failure is an
 * internal error and leaves the step in place of the outcome, which the step then closes itself, or in
 * place of a limit or an interrupt; any other exception under way leaves the step instead.
 */
final class ReadStep {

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

    /**
     * The inputs that were read. The results themselves belong to the {@link HeldResults} that the step
     * was given and are open as long as those are. The inputs own one thing, the list of the selected
     * names, which is accounted as {@link Outcome} says; closing them closes that list only.
     */
    static final class Inputs implements Accounted {

        private final ModelReading reading;
        private final GrowingList<ModelFile> models;
        /** The component files, or null if the model files are others. */
        private final GrowingList<ComponentFile> components;
        private final PropertyFile properties;
        private final CrossFileResult crossFile;
        private final List<String> selected;
        private final Reservation storage;

        private Inputs(ModelReading reading, GrowingList<ModelFile> models, GrowingList<ComponentFile> components,
                PropertyFile properties, CrossFileResult crossFile, List<String> selected, Reservation storage) {
            this.reading = reading;
            this.models = models;
            this.components = components;
            this.properties = properties;
            this.crossFile = crossFile;
            this.selected = selected;
            this.storage = storage;
        }

        /**
         * Returns whether every model file and the property file were read and parsed to their end.
         *
         * @return whether they were
         */
        boolean complete() {
            return crossFile != null;
        }

        /**
         * Returns the digest of a model file.
         *
         * @param index the position of the file on the command line, from 0
         * @return 64 lower-case hexadecimal digits
         * @throws IllegalStateException if the inputs are not complete
         */
        String modelDigest(int index) {
            if (!complete()) {
                throw new IllegalStateException("not every input was read and parsed to its end");
            }
            return components == null ? models.get(index).sha256() : components.get(index).sha256();
        }

        /**
         * Returns the property file.
         *
         * @return the property file, or null if it could not be read
         */
        PropertyFile properties() {
            return properties;
        }

        /**
         * Returns the result of the checks across all inputs.
         *
         * @return the result, or null if the inputs are not complete
         */
        CrossFileResult crossFile() {
            return crossFile;
        }

        /**
         * Returns the names of the selected checks, in property-file order.
         *
         * @return the names, unmodifiable; empty if the property file was not parsed to its end
         */
        List<String> selected() {
            return selected;
        }

        /**
         * Returns the reading, through which every diagnostic of the run's reading is published.
         *
         * @return the reading
         */
        ModelReading reading() {
            return reading;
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
        ReadStep step = new ReadStep(context, publish, warningsAsErrors);
        boolean network = step.enter(modelPaths, propertyPath, networkName);
        // The lists across files are accounted by capacity in one reservation, which is closed last.
        HeldResults held = new HeldResults(context.budget());
        Outcome outcome;
        try {
            outcome = step.outcome(step.read(modelPaths, propertyPath, network ? networkName : null, selection, held),
                    level);
        } catch (LimitExceeded | Interrupted e) {
            HeldResults.rethrow(held.closeAll());
            throw e;
        } catch (RuntimeException | Error e) {
            held.closeAll();
            throw e;
        }
        Throwable failure = held.closeAll();
        if (failure != null) {
            // The caller will not get the outcome, so it is closed here.
            HeldResults.close(outcome);
            HeldResults.rethrow(failure);
        }
        return outcome;
    }

    /**
     * Reads and checks the inputs for a caller that uses them afterwards: everything the step does but
     * the judgement of availability, for which the caller calls {@link #availability}.
     *
     * @param context the run context, whose inputs begin with the model files and then the property
     *     file, in this order; it records the digests
     * @param publish where each diagnostic goes, with the severity it is published with:
     *     {@code context::diagnostic}, or a sink that forwards to it
     * @param modelPaths the model files, as given on the command line; borrowed, not copied, so
     *     the caller must not change the list during the call
     * @param propertyPath the property file, as given on the command line
     * @param networkName the name of the network that component files form; not used for other models
     * @param selection the check names given with {@code --check}, or null for every check
     * @param warningsAsErrors whether warnings are recorded as errors
     * @param held what holds the results that were read; the caller closes it, also when this method
     *     throws
     * @return the inputs, which the caller closes; they refer to the results in {@code held}
     * @throws NullPointerException if {@code context}, {@code publish}, {@code modelPaths}, an
     *     element of it, {@code propertyPath} or {@code networkName} is null
     * @throws IllegalArgumentException if some of the model files are component files and others are
     *     not, or {@code networkName} is not the name of a network; nothing is read then
     * @throws LimitExceeded if a limit is reached, also when the context cannot keep a diagnostic
     * @throws Interrupted if the run is interrupted
     */
    static Inputs inputs(RunContext context, DiagnosticSink publish, List<String> modelPaths, String propertyPath,
            String networkName, List<String> selection, boolean warningsAsErrors, HeldResults held) {
        ReadStep step = new ReadStep(context, publish, warningsAsErrors);
        boolean network = step.enter(modelPaths, propertyPath, networkName);
        return step.read(modelPaths, propertyPath, network ? networkName : null, selection, held);
    }

    /**
     * Records, for each of some checks without an error that resolves to a model this build reads, the
     * first of its features that is not available at a level.
     *
     * @param inputs the inputs, which are complete
     * @param level the level of the build for the availability of features
     * @param budget counts the work, one unit per check of the property file besides that of the
     *     judgements
     * @param judged tells by the number of a check, in file order from 0, whether it is judged
     * @throws LimitExceeded if a limit is reached, also when the context cannot keep a diagnostic
     * @throws Interrupted if the run is interrupted
     */
    static void availability(Inputs inputs, int level, Budget budget, IntPredicate judged) {
        List<CheckDeclaration> checks = inputs.properties().checks();
        CrossFileResult crossFile = inputs.crossFile();
        DiagnosticSink sink = inputs.reading()::record;
        Budget.Meter meter = budget.meter();
        for (int index = 0; index < checks.size(); index++) {
            meter.tick();
            ModelDeclaration model = crossFile.model(index);
            if (judged.test(index) && !crossFile.hasError(index)
                    && model != null && !(model instanceof UnavailableDeclaration)) {
                Availability.firstUnavailable(checks.get(index), model, level, budget).ifPresent(sink::report);
            }
        }
    }

    /**
     * Checks the arguments before anything is read.
     *
     * @return whether the model files are component files
     */
    private boolean enter(List<String> modelPaths, String propertyPath, String networkName) {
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
        boolean network = !modelPaths.isEmpty() && ModelReading.isComponent(modelPaths.get(0));
        for (String path : modelPaths) {
            if (ModelReading.isComponent(path) != network) {
                throw new IllegalArgumentException("component files and other model files in one run");
            }
        }
        Consumer<List<String>> hook = readingHook;
        if (hook != null) {
            hook.accept(modelPaths);
        }
        return network;
    }

    /**
     * Judges the selected checks and makes the outcome, which takes the list of their names over; if
     * that fails, the list is closed.
     */
    private Outcome outcome(Inputs inputs, int level) {
        boolean handedOver = false;
        try {
            if (inputs.complete()) {
                List<CheckDeclaration> checks = inputs.properties().checks();
                Set<String> chosen = new HashSet<>(inputs.selected());
                availability(inputs, level, context.budget(),
                        index -> chosen.contains(checks.get(index).check().id().text()));
            }
            handOver("outcome");
            Outcome outcome = new Outcome(inputs.reading().hasError(), inputs.selected(), inputs.storage);
            handedOver = true;
            return outcome;
        } finally {
            if (!handedOver) {
                inputs.close();
            }
        }
    }

    /**
     * Reads every file, selects the checks and checks across the files; the results it reads are added
     * to {@code held}, which the caller closes. {@code networkName} is null unless the model files are
     * component files.
     */
    private Inputs read(List<String> modelPaths, String propertyPath, String networkName, List<String> selection,
            HeldResults held) {
        Budget budget = context.budget();
        ModelReading reading = new ModelReading(budget, publish, context::inputRead, held, warningsAsErrors);
        DiagnosticSink sink = reading::record;
        GrowingList<ModelFile> models = new GrowingList<>(held.lists(), budget.meter());
        GrowingList<ComponentFile> components = null;
        ModelDeclaration network = null;
        boolean allParsed = true;
        if (networkName == null) {
            for (int index = 0; index < modelPaths.size(); index++) {
                allParsed &= reading.model(index, modelPaths.get(index), models);
            }
        } else {
            components = new GrowingList<>(held.lists(), budget.meter());
            for (int index = 0; index < modelPaths.size(); index++) {
                allParsed &= reading.component(index, modelPaths.get(index), components);
            }
            if (allParsed) {
                // Before the property file: what is wrong with the network does not depend on it.
                network = NetworkStep.run(components.view(), networkName, budget, sink);
                held.hold(network);
            }
        }
        PropertyFile properties = null;
        if (ModelReading.tooLong(propertyPath)) {
            reading.unreadable(propertyPath, ModelReading.NOT_A_PATH);
        } else {
            try {
                properties = PropertyReader.readCtp(Path.of(propertyPath), propertyPath, budget, sink);
            } catch (IOException | InvalidPathException e) {
                reading.unreadable(propertyPath, ModelReading.reason(e));
            }
        }
        if (properties != null) {
            held.hold(properties);
            context.inputRead(modelPaths.size(), properties.sha256());
        }
        // The selected list's reservation, held here until the inputs take it.
        Reservation storage = budget.reserve(0);
        try {
            List<String> selected = List.of();
            CrossFileResult crossFile = null;
            if (properties == null || !properties.parsed()) {
                storage.add(Estimates.ARRAY_HEADER);
            } else {
                held.hold(chargeSelectionSets(budget, properties.checks().size(), selection));
                selected = select(properties.checks(), selection, budget.meter(), storage, sink);
                if (allParsed) {
                    crossFile = network == null
                            ? CrossFileStep.run(models.view(), properties, budget, sink)
                            : CrossFileStep.runOnNetwork(network, properties, budget, sink);
                    held.hold(crossFile);
                }
            }
            Inputs inputs = new Inputs(reading, models, components, properties, crossFile, selected, storage);
            storage = null;
            return inputs;
        } finally {
            if (storage != null) {
                storage.close();
            }
        }
    }

    /**
     * Calls the hand-over test hook, if a test set one.
     *
     * @param what what is handed over
     */
    static void handOver(String what) {
        Consumer<String> hook = handOverHook;
        if (hook != null) {
            hook.accept(what);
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
    private static List<String> select(List<CheckDeclaration> checks, List<String> selection, Budget.Meter meter,
            Reservation storage, DiagnosticSink sink) {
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
                    sink.report(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.CHECK_UNKNOWN, null, 0, 0,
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
}
