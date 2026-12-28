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

package io.github.joulook.ctphi.replay.api;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.replay.internal.CertificateParser;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads certificate files ({@code .ctc}). The page {@code docs/schema/ctphi-certificate-1.md}
 * describes the format.
 */
public final class CertificateReader {

    /** The most digits of a duration or an exponent in a certificate. */
    public static final int MAX_DIGITS = CertificateParser.MAX_DIGITS;

    /** The accounted bytes of the object of a result, with its reservation and its digest. */
    static final long RESULT_BYTES = 280;

    private CertificateReader() {
    }

    /**
     * Reads one certificate file to its end.
     *
     * <p>A file has at most one diagnostic, which goes to the sink when it is found; it ends the
     * parsing, and the rest of the file is read for its digest. The reader compares nothing with
     * other files.
     *
     * <p>What is kept is accounted with the budget before it is made, so a limit ends the read with
     * an exception, after which nothing read stays accounted. The work is counted on a meter of the
     * budget.
     *
     * @param path the file
     * @param file the name of the file in the diagnostic and in the result: the path as given on the
     *     command line; at most {@link ModelReader#MAX_FILE_LABEL} characters
     * @param budget the budget of the read
     * @param sink takes the diagnostic
     * @return the result, which the caller closes
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if {@code file} has more than
     *     {@link ModelReader#MAX_FILE_LABEL} characters; nothing is opened or read then
     * @throws IOException if the file cannot be opened or read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep the
     *     diagnostic
     */
    public static CertificateFile readCtc(Path path, String file, Budget budget, DiagnosticSink sink)
            throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        checkArguments(file, budget, sink);
        return readAndClose(Files.newInputStream(path), file, budget, sink);
    }

    /**
     * Reads a certificate from an open stream to its end, as
     * {@link #readCtc(Path, String, Budget, DiagnosticSink)} reads a file.
     *
     * @param input the bytes of the certificate; the caller closes it
     * @param file the name of the certificate in the diagnostic and in the result; at most
     *     {@link ModelReader#MAX_FILE_LABEL} characters
     * @param budget the budget of the read
     * @param sink takes the diagnostic
     * @return the result, which the caller closes
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if {@code file} has more than
     *     {@link ModelReader#MAX_FILE_LABEL} characters; nothing is read then
     * @throws IOException if the stream cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep the
     *     diagnostic
     */
    public static CertificateFile readCtc(InputStream input, String file, Budget budget, DiagnosticSink sink)
            throws IOException {
        if (input == null) {
            throw new NullPointerException("input");
        }
        checkArguments(file, budget, sink);
        Reservation storage = budget.reserve(RESULT_BYTES);
        boolean handedOver = false;
        try {
            CertificateParser.Result read = CertificateParser.read(input, file, budget, sink, storage);
            CertificateFile result = new CertificateFile(file, read.certificate(), storage, read.sha256());
            handedOver = true;
            return result;
        } finally {
            if (!handedOver) {
                storage.close();
            }
        }
    }

    /**
     * Reads from an open stream, which it closes before it returns. If the read or the close fails,
     * nothing read stays accounted and the exception is passed on.
     *
     * @param input the bytes of the file; closed on every exit
     * @param file the name of the file in the diagnostic and in the result
     * @param budget the budget of the read
     * @param sink takes the diagnostic
     * @return the result, which the caller closes
     * @throws IOException if the file cannot be read, or the stream cannot be closed
     */
    static CertificateFile readAndClose(InputStream input, String file, Budget budget, DiagnosticSink sink)
            throws IOException {
        CertificateFile result = null;
        boolean handedOver = false;
        try {
            try (input) {
                result = readCtc(input, file, budget, sink);
            }
            handedOver = true;
            return result;
        } finally {
            if (!handedOver && result != null) {
                result.close();
            }
        }
    }

    private static void checkArguments(String file, Budget budget, DiagnosticSink sink) {
        if (file == null) {
            throw new NullPointerException("file");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        if (file.length() > ModelReader.MAX_FILE_LABEL) {
            throw new IllegalArgumentException("the file label has " + file.length()
                    + " characters; at most " + ModelReader.MAX_FILE_LABEL + " are allowed");
        }
    }
}
