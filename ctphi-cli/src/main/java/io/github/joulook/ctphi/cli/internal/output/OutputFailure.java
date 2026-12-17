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

import java.io.IOException;

/**
 * An output I/O failure whose message says, for standard error, what failed and what the run
 * therefore did not publish.
 */
public final class OutputFailure extends IOException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message the message for standard error, without the program name
     * @param cause the failure of the file system, or null
     */
    public OutputFailure(String message, IOException cause) {
        super(message, cause);
    }
}
