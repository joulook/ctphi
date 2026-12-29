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

/** Runs of the command {@code replay} inside this JVM, for tests in other packages. */
public final class ReplayRuns {

    private ReplayRuns() {
    }

    /**
     * Runs {@code replay} with its report on standard output.
     *
     * @param arguments the arguments after the name of the command
     * @return the exit code as a text, then the lines of the report
     * @throws IllegalStateException if anything was written to standard error or to the stream of the
     *     help text
     */
    public static List<String> run(List<String> arguments) {
        List<String> all = new ArrayList<>(List.of("replay"));
        all.addAll(arguments);
        ByteArrayOutputStream report = new ByteArrayOutputStream();
        ByteArrayOutputStream other = new ByteArrayOutputStream();
        PrintStream text = new PrintStream(other, true, StandardCharsets.UTF_8);
        int code = Main.run(all.toArray(String[]::new), text, report, text);
        if (other.size() > 0) {
            throw new IllegalStateException(other.toString(StandardCharsets.UTF_8));
        }
        List<String> lines = new ArrayList<>(List.of(Integer.toString(code)));
        lines.addAll(report.toString(StandardCharsets.UTF_8).lines().toList());
        return lines;
    }
}
