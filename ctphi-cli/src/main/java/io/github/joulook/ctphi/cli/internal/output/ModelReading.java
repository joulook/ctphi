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
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.syntax.api.ComponentFile;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.TgReader;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * The reading of the model files of a run, shared by the commands: it reads one file at a time to its
 * end, holds the result, and publishes every diagnostic of the run's reading.
 *
 * <p>A file that cannot be opened or read gives {@code E-IO-READ}, which says
 * {@value #IO_READ_MESSAGE} and a short reason. An argument longer than
 * {@link ModelReader#MAX_FILE_LABEL} UTF-16 units as given is not read, whether or not it names a
 * readable file: it gives {@code E-IO-READ} with the reason {@value #NOT_A_PATH} and the whole
 * argument as its file.
 *
 * <p>Under {@code --warnings-as-errors} each warning is published with severity {@code error}.
 */
final class ModelReading {

    /** The message of {@code E-IO-READ}, before the reason. */
    static final String IO_READ_MESSAGE = "cannot read the file: ";

    /** The reason of {@code E-IO-READ} for an argument that is not a path the tool reads. */
    static final String NOT_A_PATH = "not a valid path";

    /** Takes the digest of an input whose complete bytes were read. */
    @FunctionalInterface
    interface Digests {

        /**
         * Takes one digest.
         *
         * @param index the input's position on the command line, from 0
         * @param sha256 the digest
         */
        void inputRead(int index, String sha256);
    }

    private final Budget budget;
    private final DiagnosticSink publish;
    private final Digests digests;
    private final HeldResults held;
    private final boolean warningsAsErrors;
    private boolean hasError;

    /**
     * Creates the reading of one run.
     *
     * @param budget the run's budget
     * @param publish where each diagnostic goes, with the severity it is published with
     * @param digests where the digest of each file read goes
     * @param held what holds the results
     * @param warningsAsErrors whether warnings are published as errors
     */
    ModelReading(Budget budget, DiagnosticSink publish, Digests digests, HeldResults held, boolean warningsAsErrors) {
        this.budget = budget;
        this.publish = publish;
        this.digests = digests;
        this.held = held;
        this.warningsAsErrors = warningsAsErrors;
    }

    /**
     * Tells whether a model argument names a component file, by its extension.
     *
     * @param path the argument
     * @return whether it does
     */
    static boolean isComponent(String path) {
        return InputKind.ofFileName(path).orElse(null) == InputKind.TG;
    }

    /**
     * Returns whether an argument is longer than the tool reads: more than
     * {@link ModelReader#MAX_FILE_LABEL} UTF-16 units as given, whatever path it resolves to.
     *
     * @param argument the argument
     * @return whether it is too long
     */
    static boolean tooLong(String argument) {
        return argument.length() > ModelReader.MAX_FILE_LABEL;
    }

    /**
     * Returns the reason that {@code E-IO-READ} gives for a failure to open or read a file.
     *
     * @param failure the failure
     * @return the reason
     */
    static String reason(Exception failure) {
        if (failure instanceof NoSuchFileException) {
            return "no such file";
        } else if (failure instanceof AccessDeniedException) {
            return "permission denied";
        } else if (failure instanceof InvalidPathException) {
            return NOT_A_PATH;
        }
        return "an input or output error";
    }

    /**
     * Reads one {@code .ctm} file.
     *
     * @param index its position on the command line, from 0
     * @param path the argument
     * @param models where its result is added
     * @return whether it was read and parsed to its end
     */
    boolean model(int index, String path, GrowingList<ModelFile> models) {
        ModelFile model = null;
        if (tooLong(path)) {
            unreadable(path, NOT_A_PATH);
        } else {
            try {
                model = ModelReader.readCtm(Path.of(path), path, budget, this::record);
            } catch (IOException | InvalidPathException e) {
                unreadable(path, reason(e));
            }
        }
        if (model == null) {
            return false;
        }
        held.hold(model);
        models.add(model);
        digests.inputRead(index, model.sha256());
        return model.parsed();
    }

    /**
     * Reads one component file.
     *
     * @param index its position on the command line, from 0
     * @param path the argument
     * @param components where its result is added
     * @return whether it was read and parsed to its end
     */
    boolean component(int index, String path, GrowingList<ComponentFile> components) {
        ComponentFile component = null;
        if (tooLong(path)) {
            unreadable(path, NOT_A_PATH);
        } else {
            try {
                component = TgReader.readTg(Path.of(path), path, budget, this::record);
            } catch (IOException | InvalidPathException e) {
                unreadable(path, reason(e));
            }
        }
        if (component == null) {
            return false;
        }
        held.hold(component);
        components.add(component);
        digests.inputRead(index, component.sha256());
        return component.parsed();
    }

    /**
     * Publishes {@code E-IO-READ} for a file that was not read, with the whole argument as its file.
     *
     * @param path the argument
     * @param reason the reason
     */
    void unreadable(String path, String reason) {
        record(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.IO_READ, path, 0, 0,
                IO_READ_MESSAGE + reason));
    }

    /**
     * Publishes a diagnostic, as an error under {@code --warnings-as-errors}.
     *
     * @param diagnostic the diagnostic
     */
    void record(Diagnostic diagnostic) {
        Diagnostic published = diagnostic;
        if (warningsAsErrors && diagnostic.severity() == Diagnostic.Severity.WARNING) {
            published = new Diagnostic(Diagnostic.Severity.ERROR, diagnostic.code(), diagnostic.file(),
                    diagnostic.line(), diagnostic.column(), diagnostic.message());
        }
        publish.report(published);
        hasError |= published.severity() == Diagnostic.Severity.ERROR;
    }

    /**
     * Returns whether an error was published.
     *
     * @return whether an error was published
     */
    boolean hasError() {
        return hasError;
    }
}
