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
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.syntax.internal.FileReading;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads model files ({@code .ctm}): their {@code dtg} declarations, built into graphs; their {@code
 * network} declarations, built into networks of timed automata; and the names of {@code rdtg}
 * declarations, which this build refuses.
 */
public final class ModelReader {

    /**
     * A test hook, null in a read: run by the readers of model, component and property files just before
     * the result of a read is constructed, and by the cross-file step just before its result is
     * constructed, so that a test can make the construction fail.
     */
    static volatile Runnable constructionHook;

    /**
     * The most characters ({@link String#length()}) of the file label that a reader takes. The
     * label is quoted whole in diagnostics, so this bounds the length of every message that names
     * the file.
     */
    public static final int MAX_FILE_LABEL = 4096;

    private ModelReader() {
    }

    /**
     * Refuses a file label longer than {@link #MAX_FILE_LABEL} characters.
     *
     * @param file the label, not null
     * @throws IllegalArgumentException if the label is too long
     */
    static void checkLabel(String file) {
        if (file.length() > MAX_FILE_LABEL) {
            throw new IllegalArgumentException("the file label has " + file.length()
                    + " characters; at most " + MAX_FILE_LABEL + " are allowed");
        }
    }

    /** Runs the construction test hook, if a test set one. */
    static void beforeConstruction() {
        Runnable hook = constructionHook;
        if (hook != null) {
            hook.run();
        }
    }

    /**
     * Reads one file as {@link #readCtm(Path, String, Budget, DiagnosticSink)} does, naming it by the
     * string form of its path.
     *
     * @param path the file; its string form names it in diagnostics
     * @param budget the budget of the read
     * @param sink takes the diagnostics
     * @return the result, which the caller closes
     * @throws NullPointerException if {@code path}, {@code budget} or {@code sink} is null
     * @throws IllegalArgumentException if the string form of {@code path} has more than
     *     {@link #MAX_FILE_LABEL} characters; nothing is opened or read then
     * @throws IOException if the file cannot be opened or read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep a
     *     diagnostic
     */
    public static ModelFile readCtm(Path path, Budget budget, DiagnosticSink sink) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        return readCtm(path, path.toString(), budget, sink);
    }

    /**
     * Reads one model file to its end and applies the static checks that need this file only.
     *
     * <p>Each diagnostic goes to the sink when it becomes final: one of reading at once, one of
     * the static checks when the parsing reaches the end of the file. A syntax error, a number
     * with more than 1000 digits or an encoding error ends the parsing; the static checks found
     * until then are dropped, and the file gives no declaration. The reader keeps no diagnostic.
     *
     * <p>The graphs, the names and the diagnostics not yet given are accounted with the budget as
     * they are read, and every state added to a graph is claimed from it, so a limit ends the read
     * with an exception, after which nothing read stays accounted. The work is counted on meters of
     * the budget.
     *
     * @param path the file
     * @param file the name of the file in diagnostics and in the result: the path as given on the
     *     command line; at most {@link #MAX_FILE_LABEL} characters
     * @param budget the budget of the read
     * @param sink takes the diagnostics
     * @return the declarations of the file, which the caller closes
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if {@code file} has more than {@link #MAX_FILE_LABEL}
     *     characters; nothing is opened or read then
     * @throws IOException if the file cannot be opened or read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep a
     *     diagnostic
     */
    public static ModelFile readCtm(Path path, String file, Budget budget, DiagnosticSink sink) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        if (file == null) {
            throw new NullPointerException("file");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        checkLabel(file);
        return readCtm(Files.newInputStream(path), file, budget, sink);
    }

    /**
     * Reads from an open stream, which it closes before it returns. If the read or the close
     * fails, everything read is closed and the exception passed on.
     *
     * @param input the bytes of the file; closed on every exit
     * @param file the name of the file in diagnostics and in the result
     * @param budget the budget of the read
     * @param sink takes the diagnostics
     * @return the result, which the caller closes
     * @throws IOException if the file cannot be read, or the stream cannot be closed
     */
    static ModelFile readCtm(InputStream input, String file, Budget budget, DiagnosticSink sink) throws IOException {
        ModelFile result = null;
        boolean handedOver = false;
        try {
            try (input) {
                FileReading.Models read = FileReading.models(input, file, budget, sink);
                boolean made = false;
                try {
                    beforeConstruction();
                    result = new ModelFile(file, read.parsed(), read.declarations(), read.storage(), read.sha256());
                    made = true;
                } finally {
                    if (!made) {
                        read.close();
                    }
                }
            }
            handedOver = true;
            return result;
        } finally {
            if (!handedOver && result != null) {
                result.close();
            }
        }
    }
}
