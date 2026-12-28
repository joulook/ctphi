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

package io.github.joulook.ctphi.frontend.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests the arguments of the writer of composed graphs and what it does with its stream, on a network made by hand. */
class ComposedModelWriterTest {

    private final Budget budget = Budget.unlimited();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private NetworkDeclaration declaration;
    private Network network;
    private ComposedGraph graph;

    @BeforeEach
    void compose() {
        // The first edge of A leads from l to m; the location l of B has the same name.
        declaration = HandMadeNetworks.network(budget,
                HandMadeNetworks.chain(budget, "A", List.of("a"), List.of("p"), "l", "m"),
                HandMadeNetworks.chain(budget, "B", List.of(), List.of(), "l"));
        network = declaration.network();
        graph = NetworkComposer.compose(network, budget);
    }

    @AfterEach
    void close() {
        graph.close();
        declaration.close();
        assertEquals(0, budget.accountedMemory());
    }

    private void refused(Class<? extends RuntimeException> expected, ComposedGraph composed, Network names, String name,
            List<String> header) {
        Budget own = Budget.unlimited();
        assertThrows(expected, () -> ComposedModelWriter.write(composed, names, name, header, out, own));
        assertEquals(0, own.accountedMemory());
        assertEquals(0, out.size());
    }

    @Test
    void argumentsAreCheckedBeforeTheFirstByte() {
        refused(NullPointerException.class, null, network, "N", List.of());
        refused(NullPointerException.class, graph, null, "N", List.of());
        refused(NullPointerException.class, graph, network, null, List.of());
        refused(NullPointerException.class, graph, network, "N", null);
        refused(NullPointerException.class, graph, network, "N", Arrays.asList("// a", null));
        assertThrows(NullPointerException.class,
                () -> ComposedModelWriter.write(graph, network, "N", List.of(), null, budget));
        assertThrows(NullPointerException.class,
                () -> ComposedModelWriter.write(graph, network, "N", List.of(), out, null));
        for (String name : List.of("", "1a", "a b", "a@1", "\u00e9")) {
            refused(IllegalArgumentException.class, graph, network, name, List.of());
        }
        for (String line : List.of("// a\n", "// a\rb", "// \t", "// \u00e9", "// \u007f")) {
            refused(IllegalArgumentException.class, graph, network, "N", List.of("// good", line));
        }
    }

    @Test
    void theCheckOfTheHeaderIsCounted() {
        long[] polls = {0};
        // The first poll is that of a new meter; the second one comes before the bad character is reached.
        Budget late = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 1, () -> ++polls[0]);
        assertThrows(LimitExceeded.class, () -> ComposedModelWriter.write(graph, network, "N",
                List.of("// " + "a".repeat(2000) + "\n"), out, late));
        assertEquals(0, out.size());
    }

    @Test
    void aNetworkWithOtherNumbersOfAutomataOrClocksIsRefused() {
        try (NetworkDeclaration other = HandMadeNetworks.network(budget,
                HandMadeNetworks.chain(budget, "A", List.of(), List.of(), "l"))) {
            refused(IllegalArgumentException.class, graph, other.network(), "N", List.of());
        }
    }

    @Test
    void aClosedGraphOrNetworkIsRefused() {
        graph.close();
        refused(IllegalStateException.class, graph, network, "N", List.of());
        ComposedGraph open = NetworkComposer.compose(network, budget);
        declaration.close();
        refused(IllegalStateException.class, open, network, "N", List.of());
        open.close();
    }

    @Test
    void theTextOfASmallGraph() throws IOException {
        long before = budget.accountedMemory();
        boolean[] touched = {false};
        ComposedModelWriter.write(graph, network, "M", List.of("// first ~", "// second"), new OutputStream() {
            @Override
            public void write(int b) {
                throw new AssertionError("single bytes");
            }

            @Override
            public void write(byte[] bytes, int offset, int length) {
                out.write(bytes, offset, length);
            }

            @Override
            public void flush() {
                touched[0] = true;
            }

            @Override
            public void close() {
                touched[0] = true;
            }
        }, budget);
        String[] lines = out.toString(StandardCharsets.US_ASCII).split("\n", -1);
        assertEquals(List.of("// first ~", "// second"), List.of(lines).subList(0, 2));
        assertEquals(List.of(
                "dtg M {",
                "  events a;",
                "  props l, m, p;",
                "  state q0 {l, p};",
                "  state q1 {a, l, m};",
                "  state q2 {l, m};",
                "  edge q0 -> q0 [1,1];",
                "  edge q0 -> q1 [0,0]; // A:1",
                "  edge q1 -> q2 [1,1];",
                "  edge q2 -> q2 [1,1];",
                "  init q0;",
                "}",
                ""), List.of(lines).subList(6, lines.length));
        assertFalse(touched[0], "the stream is neither flushed nor closed");
        assertEquals(before, budget.accountedMemory());
        assertFalse(graph.isClosed() || network.isClosed());
    }

    @Test
    void theBuffersAreReservedWhileWritingAndGivenBackWhenTheStreamFails() {
        long before = budget.accountedMemory();
        long[] during = {0};
        IOException failure = new IOException("full");
        assertEquals(failure, assertThrows(IOException.class,
                () -> ComposedModelWriter.write(graph, network, "N", List.of(), new OutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        during[0] = budget.accountedMemory();
                        throw failure;
                    }
                }, budget)));
        // Arrays of 8,192 bytes and of 1,024 characters, each with a header of 16 bytes.
        assertEquals(10_272, during[0] - before);
        assertEquals(before, budget.accountedMemory());

        Budget small = new Budget(Budget.NO_LIMIT, 10_271, Budget.NO_LIMIT, () -> 0);
        LimitExceeded stop = assertThrows(LimitExceeded.class,
                () -> ComposedModelWriter.write(graph, network, "N", List.of(), out, small));
        assertTrue(stop.kind() == LimitExceeded.Kind.MEMORY && small.accountedMemory() == 0 && out.size() == 0);
    }
}
