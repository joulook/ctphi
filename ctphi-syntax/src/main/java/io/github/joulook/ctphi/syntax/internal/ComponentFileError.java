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

import io.github.joulook.ctphi.core.api.Position;

/** The error that ends the reading of a component file, with its code, position and message. */
final class ComponentFileError extends Exception {

    private static final long serialVersionUID = 1L;

    private final String code;
    private final transient Position position;

    /**
     * Creates the error, without a stack trace: it reports a fault of the input.
     *
     * @param code the code of the diagnostic
     * @param position where the fault is
     * @param message the message of the diagnostic
     */
    ComponentFileError(String code, Position position, String message) {
        super(message, null, false, false);
        this.code = code;
        this.position = position;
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
     * Returns where the fault is.
     *
     * @return the position
     */
    Position position() {
        return position;
    }
}
