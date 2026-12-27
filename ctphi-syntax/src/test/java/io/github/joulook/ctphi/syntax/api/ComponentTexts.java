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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.InvalidDeclaration;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Reads component files given as texts and writes their diagnostics in short forms to compare. */
final class ComponentTexts {

    private static final String SYNTAX_END = " (ctphi reads the Kronos .tg subset of its manual)";

    private ComponentTexts() {
    }

    /** Returns the bytes of a text in which each character up to U+00FF stands for one byte. */
    static byte[] raw(String bytes) {
        return bytes.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** Reads one file, in the budget, with the diagnostics added to {@code found} in the order given. */
    static ComponentFile read(String file, byte[] bytes, Budget budget, List<Diagnostic> found) {
        try {
            return TgReader.readTg(new ByteArrayInputStream(bytes), file, budget, found::add);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Reads one file named {@code file} and, if it was read to its end, makes a network of it alone.
     * Returns the diagnostics in the order of the sink.
     */
    static List<Diagnostic> sink(String file, byte[] bytes) {
        Budget budget = Budget.unlimited();
        List<Diagnostic> found = new ArrayList<>();
        try (ComponentFile read = read(file, bytes, budget, found)) {
            assertEquals(found.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR), read.hasError());
            assertEquals(!read.hasError(), read.automaton().isPresent());
            if (read.parsed()) {
                ModelDeclaration network = NetworkStep.run(List.of(read), "system", budget, found::add);
                assertEquals(found.stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR),
                        network instanceof InvalidDeclaration);
                network.close();
            }
        }
        assertEquals(0, budget.accountedMemory(), "everything is given back");
        return found;
    }

    /** Returns the diagnostics of one file {@code A.tg} in the order of their positions and codes. */
    static List<Diagnostic> sorted(byte[] bytes) {
        List<Diagnostic> found = sink("A.tg", bytes);
        found.sort(Comparator.comparingInt(Diagnostic::line).thenComparingInt(Diagnostic::column)
                .thenComparing(Diagnostic::code));
        return found;
    }

    /** Returns the code and position, and for a syntax error what was found. */
    static String brief(Diagnostic diagnostic) {
        String text = diagnostic.code() + " " + diagnostic.line() + ":" + diagnostic.column();
        String message = diagnostic.message();
        if (diagnostic.code().equals("E-TG-SYNTAX") && message.endsWith(SYNTAX_END)) {
            text += " " + message.substring(message.indexOf(", found ") + 8, message.length() - SYNTAX_END.length());
        }
        return text;
    }

    /** Returns the code, the position and the message. */
    static String whole(Diagnostic diagnostic) {
        return diagnostic.code() + " " + diagnostic.line() + ":" + diagnostic.column() + " " + diagnostic.message();
    }

    /** Checks codes, positions and found texts of one file, a complete list. */
    static void check(String text, String... expected) {
        checkBytes(text.getBytes(StandardCharsets.UTF_8), expected);
    }

    /** Checks codes, positions and found texts of one file given as bytes, a complete list. */
    static void checkBytes(byte[] bytes, String... expected) {
        assertEquals(List.of(expected), sorted(bytes).stream().map(ComponentTexts::brief).toList(),
                () -> show(bytes));
    }

    /** Checks the whole messages of one file, a complete list. */
    static void checkMessages(String text, String... expected) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        assertEquals(List.of(expected), sorted(bytes).stream().map(ComponentTexts::whole).toList(),
                () -> show(bytes));
    }

    private static String show(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        return text.length() <= 200 ? text : text.substring(0, 200) + "... (" + text.length() + " bytes)";
    }
}
