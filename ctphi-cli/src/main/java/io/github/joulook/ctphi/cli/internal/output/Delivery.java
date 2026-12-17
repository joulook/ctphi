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
import java.io.OutputStream;
import java.util.List;

/** Where a report's bytes go: a published file, or standard output. */
interface Delivery {

    /**
     * Returns the stream onto which the report is written.
     *
     * @return the stream
     */
    OutputStream stream();

    /**
     * Completes the delivery after the last byte was written: for a file, forces, closes and
     * publishes it; for standard output, flushes it.
     *
     * @throws IOException if that fails
     */
    void complete() throws IOException;

    /**
     * Withdraws what can be withdrawn, each step once, continuing after a failed step. A step fails
     * by any exception or error; the failure is reported in the result, never thrown.
     *
     * @return a message for each failed step, naming each file that was left, without the program
     *     name; empty if every step succeeded
     */
    List<String> abort();

    /**
     * Returns whether this delivery publishes a file, rather than writing to standard output.
     *
     * @return {@code true} for a file
     */
    boolean isFile();
}
