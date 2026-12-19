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

/**
 * Text that is not in the syntax of the file, at a position. It ends the parsing of the file. It
 * carries no stack trace.
 */
final class SyntaxError extends Exception {

    private static final long serialVersionUID = 1L;

    /** Where the text is. */
    private final transient Position position;

    /**
     * Creates the error.
     *
     * @param position where the text is
     * @param message the message of the diagnostic
     * @throws NullPointerException if an argument is null
     */
    SyntaxError(Position position, String message) {
        super(message, null, false, false);
        if (position == null) {
            throw new NullPointerException("position");
        }
        if (message == null) {
            throw new NullPointerException("message");
        }
        this.position = position;
    }

    /**
     * Returns where the text is.
     *
     * @return the position
     */
    Position position() {
        return position;
    }
}
