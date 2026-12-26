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
 * Reads component files ({@code .tg}): each describes one timed automaton of a network in a subset
 * of the input language of Kronos.
 */
public final class TgReader {

    private static final String SUFFIX = ".tg";

    private TgReader() {
    }

    /**
     * Reads one file as {@link #readTg(Path, String, Budget, DiagnosticSink)} does, naming it by the
     * string form of its path.
     *
     * @param path the file; its string form names it in diagnostics
     * @param budget the budget of the read
     * @param sink takes the diagnostics
     * @return the result, which the caller closes
     * @throws NullPointerException if {@code path}, {@code budget} or {@code sink} is null
     * @throws IllegalArgumentException if the string form of {@code path} has more than
     *     {@link ModelReader#MAX_FILE_LABEL} characters; nothing is opened or read then
     * @throws IOException if the file cannot be opened or read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep a
     *     diagnostic
     */
    public static ComponentFile readTg(Path path, Budget budget, DiagnosticSink sink) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        return readTg(path, path.toString(), budget, sink);
    }

    /**
     * Reads one component file to its end and applies the static checks that need this file only.
     *
     * <p>Each diagnostic goes to the sink when it becomes final: one of reading at once, one of the
     * static checks when the parsing reaches the end of the file. An encoding error, a syntax error,
     * a number with more than 1000 digits or a mark of a file that Kronos generated ends the
     * parsing; the static checks found until then are dropped, and the result has no names and no
     * automaton. The reader keeps no diagnostic.
     *
     * <p>The names, the automaton and the diagnostics not yet given are accounted with the budget as
     * they are read, so a limit ends the read with an exception, after which nothing read stays
     * accounted. No state is claimed: a location is no state of a graph. The work is counted on
     * meters of the budget.
     *
     * @param path the file
     * @param file the name of the file in diagnostics and in the result: the path as given on the
     *     command line; at most {@link ModelReader#MAX_FILE_LABEL} characters. The part after its
     *     last {@code /}, without {@code .tg}, names the component
     * @param budget the budget of the read
     * @param sink takes the diagnostics
     * @return the result, which the caller closes
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if {@code file} has more than
     *     {@link ModelReader#MAX_FILE_LABEL} characters; nothing is opened or read then
     * @throws IOException if the file cannot be opened or read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep a
     *     diagnostic
     */
    public static ComponentFile readTg(Path path, String file, Budget budget, DiagnosticSink sink)
            throws IOException {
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
        ModelReader.checkLabel(file);
        return readTg(Files.newInputStream(path), file, budget, sink);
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
    static ComponentFile readTg(InputStream input, String file, Budget budget, DiagnosticSink sink)
            throws IOException {
        ComponentFile result = null;
        boolean handedOver = false;
        try {
            try (input) {
                String component = componentName(file);
                FileReading.Component read = FileReading.component(input, file, component, budget, sink);
                boolean made = false;
                try {
                    ModelReader.beforeConstruction();
                    result = new ComponentFile(read);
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

    private static String componentName(String file) {
        String name = file.substring(file.lastIndexOf('/') + 1);
        return name.endsWith(SUFFIX) ? name.substring(0, name.length() - SUFFIX.length()) : name;
    }
}
