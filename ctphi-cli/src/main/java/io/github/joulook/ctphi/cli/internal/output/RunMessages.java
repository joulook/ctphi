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

import io.github.joulook.ctphi.cli.internal.Diagnostics;
import java.io.IOException;
import java.io.PrintStream;

/** The lines that a run writes on standard error. */
final class RunMessages {

    private RunMessages() {
    }

    /**
     * Writes one line, which begins with the name of the program.
     *
     * @param err the stream
     * @param text the text of the line, without a line end
     */
    static void line(PrintStream err, String text) {
        err.print("ctphi: " + text + "\n");
        err.flush();
    }

    /**
     * Describes a failure: an output failure by its own message, an I/O error, whose message may name
     * a file and so is never shortened, or another failure.
     *
     * @param failure the failure
     * @param toFile whether the output is a file, not standard output
     * @return the description
     */
    static String cause(Throwable failure, boolean toFile) {
        if (failure instanceof OutputFailure) {
            return Diagnostics.messageOf(failure);
        }
        if (failure instanceof IOException) {
            return "I/O error" + (toFile ? "" : " on standard output") + ": "
                    + Diagnostics.describe(failure);
        }
        return "internal error: " + failure.getClass().getName() + ": "
                + Diagnostics.quote(Diagnostics.messageOf(failure));
    }
}
