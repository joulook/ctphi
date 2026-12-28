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

package io.github.joulook.ctphi.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.api.ComposedModelWriter;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** The files written from composed graphs: the expected ones, and the comparison of a file with its graph. */
public final class ComposedFiles {

    private static final Path EXPECTED = Path.of(System.getProperty("ctphi.repository"), "fixtures", "composed");
    /** The first of the lines on how to read a file, which follow the header. */
    private static final String HOW_TO_READ = "// A state's label ";

    private ComposedFiles() {
    }

    /**
     * Returns the text of an expected file, all of them written by hand.
     *
     * @param name its name without the extension
     * @return the text
     */
    public static String expected(String name) {
        try {
            return Files.readString(EXPECTED.resolve(name + ".ctm"), StandardCharsets.US_ASCII);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the header lines of a text. */
    static List<String> header(String text) {
        List<String> lines = text.lines().toList();
        int size = 0;
        while (!lines.get(size).startsWith(HOW_TO_READ)) {
            size++;
        }
        return lines.subList(0, size);
    }

    /** Writes a graph under the name M to a temporary file and checks that it is read back unchanged. */
    static void checkReadingBack(Network network, ComposedGraph composed) {
        try {
            Path file = Files.createTempFile("composed", ".ctm");
            try {
                try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file))) {
                    ComposedModelWriter.write(composed, network, "M", List.of("// a graph"), out, Budget.unlimited());
                }
                checkEqual(file, "M", composed);
            } finally {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Checks that the reader finds no fault in a file and exactly one graph in it, which has the same
     * numbers as a composed graph: events, propositions, states with their labels, edges with their
     * bounds, and the initial state.
     *
     * @param file the file
     * @param name the name of the graph in the file
     * @param composed the composed graph
     */
    public static void checkEqual(Path file, String name, ComposedGraph composed) throws IOException {
        List<Diagnostic> diagnostics = new ArrayList<>();
        try (ModelFile model = ModelReader.readCtm(file, file.toString(), Budget.unlimited(), diagnostics::add)) {
            assertEquals(List.of(), diagnostics);
            assertTrue(model.parsed());
            assertEquals(1, model.declarations().size());
            DtgDeclaration declaration = assertInstanceOf(DtgDeclaration.class, model.declarations().get(0));
            assertEquals(name, declaration.name().text());
            assertEquals(composed.eventCount(), declaration.eventCount());
            Dtg expected = composed.graph();
            Dtg actual = declaration.dtg();
            assertEquals(expected.propositionCount(), actual.propositionCount());
            for (int p = 0; p < expected.propositionCount(); p++) {
                assertEquals(expected.propositionName(p), actual.propositionName(p));
            }
            assertEquals(expected.stateCount(), actual.stateCount());
            assertEquals(expected.edgeCount(), actual.edgeCount());
            assertEquals(0, actual.initialState().getAsInt());
            for (int state = 0; state < expected.stateCount(); state++) {
                assertEquals("q" + state, declaration.stateName(state));
                assertEquals(label(expected, state), label(actual, state));
                assertEquals(expected.edgeStart(state), actual.edgeStart(state));
                assertEquals(expected.edgeEnd(state), actual.edgeEnd(state));
            }
            for (int edge = 0; edge < expected.edgeCount(); edge++) {
                assertEquals(expected.target(edge), actual.target(edge));
                long duration = composed.isTick(edge) ? 1 : 0;
                assertEquals(duration, actual.lowerLong(edge));
                assertFalse(actual.isUpperInfinite(edge));
                assertEquals(duration, actual.upperLong(edge));
            }
            assertEquals(sha256(Files.readAllBytes(file)), model.sha256());
        }
    }

    private static List<Integer> label(Dtg graph, int state) {
        int label = graph.label(state);
        List<Integer> elements = new ArrayList<>();
        for (int i = 0; i < graph.labelSize(label); i++) {
            elements.add(graph.labelElement(label, i));
        }
        return elements;
    }

    /**
     * Returns the digest of some bytes.
     *
     * @param bytes the bytes
     * @return the SHA-256 digest in hexadecimal digits
     */
    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
