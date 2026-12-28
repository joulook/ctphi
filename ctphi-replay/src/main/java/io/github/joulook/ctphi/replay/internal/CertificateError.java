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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Position;

/** The fault that ends the parsing of a certificate file. */
final class CertificateError extends Exception {

    private static final long serialVersionUID = 1L;

    /** The code of the diagnostic. */
    private final String code;
    /** The line of the fault. */
    private final long line;
    /** The column of the fault. */
    private final long column;

    /**
     * Creates the fault, without a stack trace.
     *
     * @param code the code of the diagnostic
     * @param line the line, from 1
     * @param column the column, from 1
     * @param message the message
     */
    CertificateError(String code, long line, long column, String message) {
        super(message, null, false, false);
        this.code = code;
        this.line = line;
        this.column = column;
    }

    /**
     * Returns the code of the diagnostic.
     *
     * @return the code
     */
    String code() {
        return code;
    }

    /**
     * Returns the place of the fault.
     *
     * @return the place
     */
    Position position() {
        return new Position(line, column);
    }
}
