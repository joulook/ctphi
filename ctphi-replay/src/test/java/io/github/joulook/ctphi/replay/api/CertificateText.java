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
import io.github.joulook.ctphi.core.api.Diagnostic;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The example certificate of the format's description, and changes of it. */
final class CertificateText {

    static final String MODEL_DIGEST = "0123456789abcdef".repeat(4);
    static final String PROPERTY_DIGEST = "fedcba9876543210".repeat(4);

    /** The 18 lines of the example. */
    static final List<String> LINES = List.of(
            "ctphi-certificate-1",
            "tool 0.1.0",
            "model " + MODEL_DIGEST,
            "property " + PROPERTY_DIGEST,
            "check c1",
            "job c1.1",
            "witness target-too-late",
            "start q0",
            "node 1 step q0 1 1",
            "node 2 step q1 1 1",
            "node 3 pow 2 5",
            "part 1",
            "part 3",
            "part 2",
            "trigger 0",
            "decided 2",
            "loop 2",
            "end");

    /** The example as the text of a file. */
    static final String EXAMPLE = text(LINES);

    private CertificateText() {
    }

    /** Ends each line with a line feed. */
    static String text(List<String> lines) {
        return String.join("\n", lines) + "\n";
    }

    /** The example with one line, numbered from 1, replaced. */
    static String with(int line, String replacement) {
        List<String> lines = new ArrayList<>(LINES);
        lines.set(line - 1, replacement);
        return text(lines);
    }

    /** One character is one byte. */
    static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    static CertificateFile read(String text, List<Diagnostic> diagnostics) {
        return read(text, Budget.unlimited(), diagnostics);
    }

    static CertificateFile read(String text, Budget budget, List<Diagnostic> diagnostics) {
        try {
            return CertificateReader.readCtc(new ByteArrayInputStream(bytes(text)), "t.ctc", budget,
                    diagnostics::add);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** The outcome of a read: {@code accepted}, or code, line, column and message. */
    static String outcome(String text) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Budget budget = Budget.unlimited();
        try (CertificateFile file = read(text, budget, diagnostics)) {
            if (file.parsed() != diagnostics.isEmpty() || diagnostics.size() > 1) {
                throw new AssertionError("parsed " + file.parsed() + " with " + diagnostics);
            }
        }
        if (budget.accountedMemory() != 0) {
            throw new AssertionError("bytes stay accounted: " + budget.accountedMemory());
        }
        if (diagnostics.isEmpty()) {
            return "accepted";
        }
        Diagnostic diagnostic = diagnostics.get(0);
        return diagnostic.code() + " " + diagnostic.line() + ":" + diagnostic.column() + " " + diagnostic.message();
    }
}
