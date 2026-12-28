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

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.cli.internal.report.DiagnosticCodes;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.api.ComposedModelWriter;
import io.github.joulook.ctphi.frontend.api.NetworkComposer;
import io.github.joulook.ctphi.syntax.api.ComponentFile;
import io.github.joulook.ctphi.syntax.api.CrossFileStep;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.NetworkStep;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The run of {@code compose} from its start to its end: it reads the model files, composes the graph of
 * one network and publishes it as a model file. It writes no report, and nothing to standard output.
 *
 * <ol>
 *   <li>The start checks the paths, creates the temporary file beside the output and then removes an
 *       existing file at the output, as a report command does.</li>
 *   <li>Every model file is read to its end. Component files form one network. Other files must declare
 *       no name twice, and one network of theirs is selected.</li>
 *   <li>The diagnostics are told, once and in the order of the reports, also when a limit, an interrupt
 *       or a failure has cut the reading short. An error among them ends the run.</li>
 *   <li>The graph is composed and written to the temporary file. The budget is polled until then, since
 *       nothing is published yet.</li>
 *   <li>The commit moves the file to the output, unless the run was interrupted before.</li>
 *   <li>A summary is told.</li>
 * </ol>
 *
 * <p>What the run holds is closed at its end. If it ends without a file, the results are closed before the
 * last line is told, because a failed closing is an internal error, which is then reported in place of a
 * rejection, a limit or an interrupt; an earlier internal error or output failure stays. Once the file is
 * published, nothing changes the exit code 0 any more: a failure of the summary or of a closing is ignored.
 */
public final class ComposePipeline {

    private static final String NO_MODEL = "; no model written";

    private final ComposeSpec spec;
    private final Publisher publisher;
    private final Budget budget;
    private final RunDiagnostics diagnostics;
    /** What the run holds; null until the reading begins. */
    private HeldResults held;
    /** What ended the run before its file was published; null while it goes on, and after a rejection. */
    private Throwable ended;

    private ComposePipeline(ComposeSpec spec, Publisher publisher) {
        this.spec = spec;
        this.publisher = publisher;
        this.budget = spec.control().budget();
        this.diagnostics = new RunDiagnostics(spec.inputs());
    }

    /**
     * Runs the command.
     *
     * @param spec what the run reads and writes
     * @return the exit code; {@link ExitCode#TOOL_ERROR} after an interrupt, which has no code of its own
     * @throws NullPointerException if {@code spec} is null
     */
    public static ExitCode run(ComposeSpec spec) {
        if (spec == null) {
            throw new NullPointerException("spec");
        }
        PrintStream err = spec.standardError();
        List<Path> inputs = spec.inputs().stream().map(input -> Path.of(input.path())).toList();
        Optional<StartValidation.Refusal> refusal = StartValidation.validate(inputs, spec.output(), null);
        if (refusal.isPresent()) {
            RunMessages.line(err, refusal.get().message());
            return refusal.get().code();
        }
        ComposePipeline run;
        Publisher publisher;
        try {
            publisher = Publisher.prepare(spec.output(), spec.files());
        } catch (Publisher.UnconfirmedCreation e) {
            tell(err, RunMessages.cause(e.getCause(), true) + NO_MODEL, e.cleanup());
            return ExitCode.TOOL_ERROR;
        } catch (Throwable e) {
            tell(err, RunMessages.cause(e, true) + NO_MODEL, List.of());
            return ExitCode.TOOL_ERROR;
        }
        try {
            run = new ComposePipeline(spec, publisher);
            publisher.removeExisting();
        } catch (Throwable e) {
            abort(err, publisher, e);
            return ExitCode.TOOL_ERROR;
        }
        return run.run();
    }

    private ExitCode run() {
        NetworkDeclaration network = null;
        try {
            budget.poll();
            held = new HeldResults(budget);
            network = read();
            diagnostics.countAndSort(budget);
        } catch (Throwable e) {
            ended = e;
        }
        try {
            diagnostics.sort();
            for (Diagnostic diagnostic : diagnostics.list()) {
                RunMessages.line(spec.standardError(), ComposeTexts.line(diagnostic));
            }
        } catch (Throwable e) {
            ended = ended == null ? e : ended;
        }
        if (ended == null && network != null) {
            List<String> summary = compose(network);
            if (summary != null) {
                finish(summary);
                return ExitCode.SUCCESS;
            }
        }
        return fail();
    }

    // ------------------------------------------------------------------ reading

    /** Reads the model files; returns the network to compose, or null if an error was recorded. */
    private NetworkDeclaration read() {
        List<InputFile> inputs = spec.inputs();
        ModelReading reading = new ModelReading(budget, this::keep, (index, sha256) -> { }, held,
                spec.warningsAsErrors());
        boolean allParsed = true;
        NetworkDeclaration network = null;
        if (hasComponents()) {
            GrowingList<ComponentFile> files = new GrowingList<>(held.lists(), budget.meter());
            for (int index = 0; index < inputs.size(); index++) {
                allParsed &= reading.component(index, inputs.get(index).path(), files);
            }
            if (allParsed) {
                String name = spec.modelName() == null ? ReadStep.NETWORK_NAME : spec.modelName();
                ModelDeclaration declaration = NetworkStep.run(files.view(), name, budget, reading::record);
                held.hold(declaration);
                network = declaration instanceof NetworkDeclaration valid ? valid : null;
            }
        } else {
            GrowingList<ModelFile> files = new GrowingList<>(held.lists(), budget.meter());
            for (int index = 0; index < inputs.size(); index++) {
                allParsed &= reading.model(index, inputs.get(index).path(), files);
            }
            if (allParsed) {
                CrossFileStep.declarations(files.view(), budget, reading::record);
                if (!reading.hasError()) {
                    network = NetworkSelection.select(files.view(), spec.model(), budget.meter(), reading::record);
                }
            }
        }
        return reading.hasError() ? null : network;
    }

    private boolean hasComponents() {
        return ModelReading.isComponent(spec.inputs().get(0).path());
    }

    /** Records a diagnostic after reserving its storage, which stays reserved until the results are closed. */
    private void keep(Diagnostic diagnostic) {
        held.lists().add(RunContext.diagnosticBytes(diagnostic));
        diagnostics.add(diagnostic);
    }

    // ------------------------------------------------------------------ composing

    /** Composes, writes and publishes the graph; returns the lines of the summary, or null if the run has ended. */
    private List<String> compose(NetworkDeclaration declaration) {
        try {
            String network = declaration.name().text();
            String name = spec.modelName() == null ? network : spec.modelName();
            ComposedGraph graph = NetworkComposer.compose(declaration.network(), budget);
            held.hold(graph);
            List<String> header = ComposeTexts.header(spec.inputs(), hasComponents(), network, graph.invalidStart(),
                    held.lists(), budget.meter());
            ComposedModelWriter.write(graph, declaration.network(), name, header, publisher.stream(), budget);
            // Made before the commit, since a failure after it can no longer be reported.
            List<String> summary = ComposeTexts.summary(spec.output(), network, name, graph);
            budget.poll();
            if (spec.control().enterCommit()) {
                throw new Interrupted("the run was interrupted before the commit");
            }
            publisher.complete();
            return summary;
        } catch (Throwable e) {
            ended = e;
            return null;
        }
    }

    // ------------------------------------------------------------------ the end

    /** Tells the summary and closes the results after the file was published; no failure counts any more. */
    private void finish(List<String> summary) {
        try {
            for (String line : summary) {
                RunMessages.line(spec.standardError(), line);
            }
        } catch (Throwable ignored) {
            // The file is published.
        }
        try {
            held.closeAll();
        } catch (Throwable ignored) {
            // The file is published.
        }
    }

    /** Ends a run without a file: closes the results, withdraws the temporary file and tells why. */
    private ExitCode fail() {
        try {
            Throwable failure = held == null ? null : held.closeAll();
            if (failure != null && (ended == null || ended instanceof LimitExceeded || ended instanceof Interrupted)) {
                ended = failure;
            }
        } catch (Throwable e) {
            ended = ended == null ? e : ended;
        }
        if (ended == null) {
            tell(spec.standardError(), "inputs rejected" + NO_MODEL, publisher.abort());
            return rejection();
        } else if (ended instanceof LimitExceeded limit) {
            tell(spec.standardError(), "the limit on " + limit.kind().name().toLowerCase(Locale.ROOT)
                    + " was reached" + NO_MODEL, publisher.abort());
            return diagnostics.hasError() ? rejection() : ExitCode.RESOURCE_LIMIT;
        } else if (ended instanceof Interrupted) {
            tell(spec.standardError(), "interrupted" + NO_MODEL, publisher.abort());
            return ExitCode.TOOL_ERROR;
        }
        abort(spec.standardError(), publisher, ended);
        return ExitCode.TOOL_ERROR;
    }

    /** Returns the exit code for the errors recorded, of which there is at least one. */
    private ExitCode rejection() {
        for (Diagnostic diagnostic : diagnostics.list()) {
            if (diagnostic.code().equals(DiagnosticCodes.FEATURE_UNAVAILABLE)) {
                return ExitCode.TOOL_ERROR;
            }
        }
        return ExitCode.INPUT_REJECTED;
    }

    private static void abort(PrintStream err, Publisher publisher, Throwable failure) {
        List<String> cleanup = publisher.abort();
        try {
            tell(err, RunMessages.cause(failure, true) + NO_MODEL, cleanup);
        } catch (Throwable ignored) {
            // The exit code reports the failure; nothing more can be done.
        }
    }

    /** Tells the last line of a run without a file and each cleanup step that failed; a failure to tell is ignored. */
    private static void tell(PrintStream err, String line, List<String> cleanup) {
        try {
            RunMessages.line(err, line);
            for (String step : cleanup) {
                RunMessages.line(err, step);
            }
        } catch (Throwable ignored) {
            // The exit code reports the outcome.
        }
    }
}
