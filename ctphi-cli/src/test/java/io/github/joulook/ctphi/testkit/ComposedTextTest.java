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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.api.ComposedModelWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the text written from a composed graph, against files written by hand from the description of the
 * format, and the memory and work of the writing. That each graph is read back unchanged is checked with
 * the tests of the graphs.
 */
class ComposedTextTest {

    private static final int BLOCK = 8192;
    /** The most characters between two polls: 1,023 not yet counted to a poll, and a piece of 1,024. */
    private static final int BETWEEN_POLLS = 2047;

    /** Keeps the length of each block written, and the number of polls before it. */
    private static final class Blocks extends OutputStream {

        private final List<Integer> lengths = new ArrayList<>();
        private final List<Long> pollsBefore = new ArrayList<>();
        private long polls;

        /** Returns a budget whose polls are counted here. */
        Budget budget() {
            return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
                polls++;
                return 0;
            });
        }

        @Override
        public void write(int b) {
            throw new AssertionError("single bytes");
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            lengths.add(length);
            pollsBefore.add(polls);
        }

        /** Checks that all blocks but the last are full and that enough polls lie between them. */
        long checked() {
            long size = 0;
            for (int i = 0; i < lengths.size(); i++) {
                assertTrue(lengths.get(i) == BLOCK || i == lengths.size() - 1 && lengths.get(i) > 0, "block " + i);
                if (i > 0 && lengths.get(i) == BLOCK) {
                    assertTrue(pollsBefore.get(i) - pollsBefore.get(i - 1) >= BLOCK / BETWEEN_POLLS - 1, "block " + i);
                }
                size += lengths.get(i);
            }
            assertTrue(polls >= size / (BETWEEN_POLLS + 1), polls + " polls for " + size + " bytes");
            return size;
        }
    }

    private static String chain(int length) {
        return "network N { events ; clocks x; automaton A { location l; location dead inv x <= " + length
                + "; init l; } }";
    }

    private static void writes(String expected, Composed.Input input, String name) throws IOException {
        String text = ComposedFiles.expected(expected);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Budget budget = Budget.unlimited();
        try (input; ComposedGraph composed = input.compose(budget)) {
            ComposedModelWriter.write(composed, input.network(), name, ComposedFiles.header(text), out, budget);
        }
        assertEquals(text, out.toString(StandardCharsets.ISO_8859_1));
        assertEquals(0, budget.accountedMemory());
    }

    private static void writes(String expected, String network) throws IOException {
        writes(expected, Composed.read(network, Budget.unlimited()), "N");
    }

    @Test
    void networksOfOneModelFile() throws IOException {
        writes("handshake", Composed.HANDSHAKE);
        writes("two-origins", Composed.TWO_ORIGINS);
        writes("invalid-start", Composed.INVALID_START);
        writes("no-successor", Composed.NO_SUCCESSOR);
        writes("handshake-and-edge", Composed.HANDSHAKE_AND_EDGE);
        writes("keywords", Composed.KEYWORDS);
    }

    @Test
    void networksOfComponentFiles(@TempDir Path directory) throws IOException {
        Path a = Files.writeString(directory.resolve("A.tg"), Composed.TWO_COMPONENTS.get(0));
        Path b = Files.writeString(directory.resolve("B.tg"), Composed.TWO_COMPONENTS.get(1));
        writes("two-components", Composed.read(List.of(a, b), Budget.unlimited()), "system");
        writes("METRO", Composed.read(Composed.METRO_FILES, Budget.unlimited()), "system");
    }

    @Test
    void aGraphLongerThanManyBlocksIsReadBack() {
        try (Composed.Input input = Composed.read(chain(1000), Budget.unlimited())) {
            assertTrue(input.dump().contains("states 1002 edges 1002"));
        }
    }

    @Test
    void namesOfAMillionCharactersAreReadBack(@TempDir Path directory) throws IOException {
        int length = 1_000_000;
        List<String> names = new ArrayList<>();
        for (String letter : List.of("n", "e", "x", "A", "l", "m")) {
            names.add(letter.repeat(length));
        }
        String text = "network %s { events %s; clocks %s; automaton %s { location %s inv %3$s <= 1; location %s;"
                + " init %5$s; edge %5$s -> %6$s guard %3$s >= 1 emit {%2$s}; } }";
        Path component = Files.writeString(directory.resolve("A.tg"), "loc: 0 prop: " + "p".repeat(length)
                + " trans: TRUE => " + "a".repeat(length) + " ; ; goto 0");
        for (Composed.Input input : List.of(Composed.read(text.formatted(names.toArray()), Budget.unlimited()),
                Composed.read(List.of(component), Budget.unlimited()))) {
            input.dump();
            Blocks blocks = new Blocks();
            try (input; ComposedGraph composed = input.compose(Budget.unlimited())) {
                ComposedModelWriter.write(composed, input.network(), names.get(0), List.of(), blocks, blocks.budget());
                assertTrue(blocks.checked() > 5L * length);
                assertEquals(List.of(10_272L), requests(composed, input));
            }
        }
    }

    /** Returns what writing a graph reserves. */
    private static List<Long> requests(ComposedGraph composed, Composed.Input input) throws IOException {
        MemoryFaults recording = MemoryFaults.recording();
        ComposedModelWriter.write(composed, input.network(), "N", List.of(), new Blocks(), recording.budget());
        assertEquals(0, recording.budget().accountedMemory());
        return recording.requests().stream().map(MemoryFaults.Request::bytes).filter(bytes -> bytes > 0).toList();
    }

    @Test
    void theMemoryDoesNotGrowWithTheGraph() throws IOException {
        for (int length : new int[] {1000, 100_000}) {
            try (Composed.Input input = Composed.read(chain(length), Budget.unlimited());
                    ComposedGraph composed = input.compose(Budget.unlimited())) {
                assertEquals(List.of(10_272L), requests(composed, input));
                Blocks blocks = new Blocks();
                ComposedModelWriter.write(composed, input.network(), "N", List.of(), blocks, blocks.budget());
                blocks.checked();
                MemoryFaults faults = MemoryFaults.failingAt(1);
                Blocks none = new Blocks();
                assertThrows(LimitExceeded.class, () -> ComposedModelWriter.write(composed, input.network(), "N",
                        List.of(), none, faults.budget()));
                assertEquals(0, faults.budget().accountedMemory());
                assertEquals(List.of(), none.lengths);
            }
        }
    }

    @Test
    void anEdgeWithAMillionOriginsIsWrittenWithPolls() throws IOException {
        int side = 1000;
        String text = "network N { events ; clocks ; channels c; automaton A { location l; location m; init l;"
                + " edge l -> m sync c!;".repeat(side) + " } automaton B { location u; location v; init u;"
                + " edge u -> v sync c?;".repeat(side) + " } }";
        try (Composed.Input input = Composed.read(text, Budget.unlimited());
                ComposedGraph composed = input.compose(Budget.unlimited())) {
            Blocks blocks = new Blocks();
            ComposedModelWriter.write(composed, input.network(), "N", List.of(), blocks, blocks.budget());
            // Each origin has at least seven characters: A:1+B:1.
            assertTrue(blocks.checked() > 7L * side * side);
            // It counts at least nine units, one for each character, comma and space included.
            assertTrue(blocks.polls >= 8L * side * side / 1024, "polls: " + blocks.polls);
        }
    }

    @Test
    void theWritingStopsAtEveryPoll() throws IOException {
        try (Composed.Input input = Composed.read(chain(1000), Budget.unlimited());
                ComposedGraph composed = input.compose(Budget.unlimited())) {
            Blocks all = new Blocks();
            ComposedModelWriter.write(composed, input.network(), "N", List.of(), all, all.budget());
            for (long k = 0; k < all.polls; k++) {
                long[] polls = {0};
                Budget late = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, k, () -> ++polls[0]);
                LimitExceeded stop = assertThrows(LimitExceeded.class, () -> ComposedModelWriter.write(composed,
                        input.network(), "N", List.of(), new Blocks(), late));
                assertEquals(LimitExceeded.Kind.TIME, stop.kind());
                assertEquals(0, late.accountedMemory());
            }
            Budget interrupted = Budget.unlimited();
            Blocks some = new Blocks();
            assertThrows(Interrupted.class, () -> ComposedModelWriter.write(composed, input.network(), "N", List.of(),
                    new OutputStream() {
                        @Override
                        public void write(int b) {
                            throw new AssertionError("single bytes");
                        }

                        @Override
                        public void write(byte[] bytes, int offset, int length) {
                            some.write(bytes, offset, length);
                            interrupted.interrupt();
                        }
                    }, interrupted));
            assertEquals(1, some.lengths.size());
            assertEquals(0, interrupted.accountedMemory());
        }
    }
}
