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
package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Reads model files from streams, for the reader of the public interface of the
 * module. Not part of that interface.
 */
public final class FileReading {

    /** The accounted bytes of the object of a result, with its reservation and its digest. */
    static final long RESULT_BYTES = Estimates.RESULT;


    private FileReading() {
    }

    /**
     * What the reading of one model file gives.
     *
     * @param parsed whether the parsing reached the end of the file
     * @param declarations the declarations in file order; empty if the file was not parsed
     * @param storage the reservation of the result object and the list of declarations
     * @param sha256 the digest of all bytes of the file, 64 lower-case hexadecimal digits
     */
    public record Models(boolean parsed, List<ModelDeclaration> declarations, Reservation storage, String sha256) {

        /** Closes the declarations and the reservation, for a caller that cannot hand them over. */
        public void close() {
            closeAll(declarations, storage);
        }
    }

    /**
     * Reads one model file to its end, with the static checks that need this file only. The
     * diagnostics go to the sink as they become final. If a limit or an error ends the read,
     * everything made so far is closed before the exception leaves.
     *
     * @param input the bytes of the file; the caller closes it
     * @param file the path of the file, as given on the command line
     * @param budget the budget of the read
     * @param sink takes the diagnostics
     * @return the result, whose declarations and reservation the caller closes
     * @throws IOException if the file cannot be read
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached, or the sink cannot keep a
     *     diagnostic
     */
    public static Models models(InputStream input, String file, Budget budget, DiagnosticSink sink)
            throws IOException {
        Reservation storage = budget.reserve(RESULT_BYTES);
        List<ModelDeclaration> declarations = List.of();
        boolean handedOver = false;
        try {
            DigestInputStream digesting = digesting(input);
            boolean parsed;
            String sha256;
            try (CtmParser parser = new CtmParser(digesting, file, budget, sink)) {
                parsed = parser.parse();
                sha256 = finish(digesting);
                if (parsed) {
                    declarations = parser.takeDeclarations(storage);
                }
            }
            Models result = new Models(parsed, declarations, storage, sha256);
            handedOver = true;
            return result;
        } finally {
            if (!handedOver) {
                closeAll(declarations, storage);
            }
        }
    }

    /** Closes each of the results, then the reservation, even if a close throws. */
    private static void closeAll(List<? extends AutoCloseable> results, Reservation storage) {
        try {
            for (AutoCloseable result : results) {
                try {
                    result.close();
                } catch (Exception e) {
                    throw new IllegalStateException("closing a result of the reader cannot fail", e);
                }
            }
        } finally {
            storage.close();
        }
    }

    /** Wraps a stream so that every byte read from it enters a SHA-256 digest. */
    private static DigestInputStream digesting(InputStream input) {
        try {
            return new DigestInputStream(input, MessageDigest.getInstance("SHA-256"));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform provides SHA-256", e);
        }
    }

    /**
     * Returns the digest of all bytes of the file. The parsing reads every file to its end: a
     * parsing that succeeds stops only at the end of the input, and one that fails skips the rest
     * of the input before it returns. So the digest covers the whole file; this is confirmed here
     * by one further read, which must find the end.
     */
    private static String finish(DigestInputStream input) throws IOException {
        if (input.read() >= 0) {
            throw new IllegalStateException("the parsing returned before the end of the input");
        }
        return HexFormat.of().formatHex(input.getMessageDigest().digest());
    }
}
