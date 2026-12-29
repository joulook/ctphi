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

package io.github.joulook.ctphi.cli.internal;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Runs of the command {@code compose} inside this JVM, for tests in other packages. */
public final class ComposeRuns {

    private ComposeRuns() {
    }

    /**
     * Runs {@code compose}.
     *
     * @param arguments the arguments after the name of the command
     * @return the exit code as a text, then the lines of standard error
     * @throws IllegalStateException if anything was written to standard output
     */
    public static List<String> run(List<String> arguments) {
        List<String> all = new ArrayList<>(List.of("compose"));
        all.addAll(arguments);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        int code = Main.run(all.toArray(String[]::new), outStream, out,
                new PrintStream(err, true, StandardCharsets.UTF_8));
        if (out.size() > 0) {
            throw new IllegalStateException("text on standard output");
        }
        List<String> lines = new ArrayList<>(List.of(Integer.toString(code)));
        lines.addAll(err.toString(StandardCharsets.UTF_8).lines().toList());
        return lines;
    }
}
