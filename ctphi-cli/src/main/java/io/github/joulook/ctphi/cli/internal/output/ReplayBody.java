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

import io.github.joulook.ctphi.cli.internal.report.Args;
import io.github.joulook.ctphi.cli.internal.report.ModelFacts;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.replay.api.CertificateFile;
import io.github.joulook.ctphi.replay.api.CertificateReader;
import io.github.joulook.ctphi.replay.api.CertificateStep;
import io.github.joulook.ctphi.replay.api.Replay;
import io.github.joulook.ctphi.syntax.api.Availability;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * The running phase of {@code replay}: it reads the model files, the property file and the
 * certificates, compares each certificate with the files given, and replays those whose check is
 * selected.
 *
 * <ol>
 *   <li>The model files and the property file are read and checked by {@link ReadStep}.</li>
 *   <li>Every certificate is read to its end, whatever is wrong with the files before it. One that
 *       cannot be read, or whose argument is longer than the tool reads, gives {@code E-IO-READ}, like
 *       every other input.</li>
 *   <li>Only if every file was read and parsed to its end: each certificate, selected or not, is compared
 *       with the files by {@link CertificateStep}. The certificates to replay are those that match and
 *       whose check is selected. The checks that they name are judged for the availability of their
 *       features, each once.</li>
 *   <li>Only if no error was recorded: without a certificate to replay, {@value #NONE} is recorded; if
 *       the checks of those to replay are on different models, {@value #MODELS}.</li>
 *   <li>If an error was recorded, the inputs are rejected. Otherwise they are accepted and the
 *       certificates replayed, in command-line order.</li>
 * </ol>
 *
 * <p>An unselected certificate gets no diagnostic for not being replayed, and no record; the report
 * lists its file among the inputs.
 *
 * <p>Memory: everything that was read, and the lists by which the certificates are chosen, stay
 * accounted until the body ends. They are closed before the body returns or throws, so before the
 * report is written; {@link HeldResults} says what a failure of a closing does.
 *
 * <p>Work: the budget is polled before each certificate is read, also if the file cannot be opened. The
 * work after the reading, besides the replays, is one unit per check and per certificate in each of a
 * fixed number of passes; looking for the check that a certificate names costs at most one unit per check
 * for each certificate.
 */
public final class ReplayBody implements RunBody {

    /** The code for a run in which no given certificate is for a selected check. */
    static final String NONE = "E-CTC-NONE";

    /** The code for certificates to replay for checks on different models. */
    static final String MODELS = "E-CTC-MODELS";

    /** The number that stands for the check of a certificate that is not replayed. */
    private static final int NOT_REPLAYED = -1;

    private final List<String> modelPaths;
    private final String propertyPath;
    private final List<String> certificatePaths;
    private final String networkName;
    private final List<String> selection;
    private final boolean warningsAsErrors;

    /**
     * Creates the running phase of one run. The inputs of its context are the model files, the property
     * file and the certificates, in this order.
     *
     * @param modelPaths the model files, as given on the command line
     * @param propertyPath the property file, as given on the command line
     * @param certificatePaths the certificates, as given on the command line
     * @param networkName the name of the network that component files form, or null for the default
     *     name; not used for other models
     * @param selection the check names given with {@code --check}, or null for every check
     * @param warningsAsErrors whether warnings are recorded as errors
     * @throws NullPointerException if a path or a name in a list is null, or an argument other than
     *     {@code networkName} and {@code selection}
     */
    public ReplayBody(List<String> modelPaths, String propertyPath, List<String> certificatePaths, String networkName,
            List<String> selection, boolean warningsAsErrors) {
        this.modelPaths = Args.copy(modelPaths, "modelPaths");
        this.propertyPath = Args.nonNull(propertyPath, "propertyPath");
        this.certificatePaths = Args.copy(certificatePaths, "certificatePaths");
        this.networkName = networkName == null ? ReadStep.NETWORK_NAME : networkName;
        this.selection = selection == null ? null : Args.copy(selection, "selection");
        this.warningsAsErrors = warningsAsErrors;
    }

    @Override
    public void run(RunContext context) {
        HeldResults held = new HeldResults(context.budget());
        try {
            run(context, held);
        } catch (LimitExceeded | Interrupted e) {
            HeldResults.rethrow(held.closeAll());
            throw e;
        } catch (RuntimeException | Error e) {
            held.closeAll();
            throw e;
        }
        HeldResults.rethrow(held.closeAll());
    }

    private void run(RunContext context, HeldResults held) {
        Budget budget = context.budget();
        ReadStep.Inputs inputs = ReadStep.inputs(context, context::diagnostic, modelPaths, propertyPath, networkName,
                selection, warningsAsErrors, held);
        held.hold(inputs);
        GrowingList<CertificateFile> certificates = new GrowingList<>(held.lists(), budget.meter());
        boolean allParsed = read(context, inputs.reading(), held, certificates);
        // The number of the check of each certificate to replay, or NOT_REPLAYED; null if not every file was parsed.
        int[] numbers = null;
        if (allParsed && inputs.complete()) {
            numbers = compare(inputs, held, certificates, budget);
            choose(inputs, held, numbers, budget);
        }
        int count = 0;
        if (!inputs.reading().hasError()) {
            count = requireOneModel(inputs, numbers, budget);
        }
        if (inputs.reading().hasError()) {
            context.reject();
            return;
        }
        replay(context, inputs, held, certificates, numbers, count);
    }

    /** Reads every certificate and returns whether each was read and parsed to its end. */
    private boolean read(RunContext context, ModelReading reading, HeldResults held,
            GrowingList<CertificateFile> certificates) {
        boolean allParsed = true;
        for (int index = 0; index < certificatePaths.size(); index++) {
            // The reader polls as well, but not for a file that cannot be opened.
            context.budget().poll();
            String path = certificatePaths.get(index);
            CertificateFile certificate = null;
            if (ModelReading.tooLong(path)) {
                reading.unreadable(path, ModelReading.NOT_A_PATH);
            } else {
                try {
                    certificate = CertificateReader.readCtc(Path.of(path), path, context.budget(), reading::record);
                } catch (IOException | InvalidPathException e) {
                    reading.unreadable(path, ModelReading.reason(e));
                }
            }
            if (certificate == null) {
                allParsed = false;
            } else {
                held.hold(certificate);
                certificates.add(certificate);
                context.inputRead(modelPaths.size() + 1 + index, certificate.sha256());
                allParsed &= certificate.parsed();
            }
        }
        return allParsed;
    }

    /**
     * Compares every certificate with the files given, and returns for each the number of its check in
     * the property file, or {@link #NOT_REPLAYED} if it does not match.
     */
    private int[] compare(ReadStep.Inputs inputs, HeldResults held, GrowingList<CertificateFile> certificates,
            Budget budget) {
        Budget.Meter meter = budget.meter();
        held.lists().add(Estimates.ARRAY_HEADER + Estimates.SLOT * modelPaths.size());
        String[] digests = new String[modelPaths.size()];
        for (int index = 0; index < digests.length; index++) {
            meter.tick();
            digests[index] = inputs.modelDigest(index);
        }
        held.lists().add(Estimates.ARRAY_HEADER + (long) Integer.BYTES * certificates.size());
        int[] numbers = new int[certificates.size()];
        for (int index = 0; index < numbers.length; index++) {
            meter.tick();
            numbers[index] = CertificateStep.check(certificates.get(index), modelPaths, Arrays.asList(digests),
                    inputs.properties(), budget, inputs.reading()::record).orElse(NOT_REPLAYED);
        }
        return numbers;
    }

    /**
     * Replaces the number of every certificate whose check is not selected by {@link #NOT_REPLAYED}, and
     * judges the availability of each check that a remaining certificate names.
     */
    private static void choose(ReadStep.Inputs inputs, HeldResults held, int[] numbers, Budget budget) {
        Budget.Meter meter = budget.meter();
        List<CheckDeclaration> checks = inputs.properties().checks();
        List<String> names = inputs.selected();
        held.lists().add(Estimates.ARRAY_HEADER + checks.size());
        boolean[] selected = new boolean[checks.size()];
        // The selected names are in the order of the checks, so one pass finds them all.
        int next = 0;
        for (int number = 0; number < selected.length && next < names.size(); number++) {
            meter.tick();
            if (checks.get(number).check().id().text().equals(names.get(next))) {
                selected[number] = true;
                next++;
            }
        }
        held.lists().add(Estimates.ARRAY_HEADER + checks.size());
        boolean[] named = new boolean[checks.size()];
        for (int index = 0; index < numbers.length; index++) {
            meter.tick();
            if (numbers[index] != NOT_REPLAYED) {
                if (selected[numbers[index]]) {
                    named[numbers[index]] = true;
                } else {
                    numbers[index] = NOT_REPLAYED;
                }
            }
        }
        ReadStep.availability(inputs, Availability.REPLAY_LEVEL, budget, number -> named[number]);
    }

    /**
     * Returns the number of certificates to replay, after an error if there is none or if their checks
     * are on different models. Two checks are on one model if they resolve to the same declaration,
     * however they name it.
     */
    private static int requireOneModel(ReadStep.Inputs inputs, int[] numbers, Budget budget) {
        Budget.Meter meter = budget.meter();
        ModelDeclaration model = null;
        boolean different = false;
        int count = 0;
        for (int number : numbers) {
            meter.tick();
            if (number != NOT_REPLAYED) {
                ModelDeclaration other = inputs.crossFile().model(number);
                different |= count > 0 && other != model;
                model = other;
                count++;
            }
        }
        if (count == 0) {
            inputs.reading().record(new Diagnostic(Diagnostic.Severity.ERROR, NONE, null, 0, 0,
                    "no given certificate is for a selected check"));
        } else if (different) {
            inputs.reading().record(new Diagnostic(Diagnostic.Severity.ERROR, MODELS, null, 0, 0,
                    "the certificates to replay are for checks on different models; replay them one model at a time"
                            + " with '--check'"));
        }
        return count;
    }

    /** Accepts the inputs and replays the {@code count} certificates that have a check number. */
    private static void replay(RunContext context, ReadStep.Inputs inputs, HeldResults held,
            GrowingList<CertificateFile> certificates, int[] numbers, int count) {
        Budget budget = context.budget();
        Budget.Meter meter = budget.meter();
        held.lists().add(Estimates.ARRAY_HEADER + (Estimates.SLOT + RunContext.OBJECT_BYTES) * count);
        RunContext.CertificateRef[] references = new RunContext.CertificateRef[count];
        DtgDeclaration model = null;
        int next = 0;
        for (int index = 0; index < numbers.length; index++) {
            meter.tick();
            if (numbers[index] != NOT_REPLAYED) {
                CertificateFile certificate = certificates.get(index);
                references[next++] = new RunContext.CertificateRef(certificate.file(), certificate.sha256(),
                        certificate.check(), certificate.job());
                // Checks on a model of another kind were refused as not available.
                model = (DtgDeclaration) inputs.crossFile().model(numbers[index]);
            }
        }
        context.acceptCertificates(Arrays.asList(references));
        DtgDeclaration graph = model;
        context.modelBuilt(new ModelFacts(graph.name().text(), ModelFacts.Kind.DTG, graph.dtg().stateCount(),
                graph.dtg().edgeCount(), null, false, List.of()));
        next = 0;
        for (int index = 0; index < numbers.length; index++) {
            meter.tick();
            if (numbers[index] != NOT_REPLAYED) {
                Check check = inputs.properties().checks().get(numbers[index]).check();
                CertificateFile certificate = certificates.get(index);
                context.replay(references[next++], () -> Replay.replay(graph, check, certificate, budget));
            }
        }
    }
}
