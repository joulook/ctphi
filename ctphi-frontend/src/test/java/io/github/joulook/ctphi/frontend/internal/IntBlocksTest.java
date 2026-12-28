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

package io.github.joulook.ctphi.frontend.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the storage in blocks: what it holds and what it accounts. */
class IntBlocksTest {

    private static final int[] LENGTHS = {0, 1, 16, 17, 16_384, 16_385};

    private final Budget budget = Budget.unlimited();
    private final Budget.Meter meter = budget.meter();

    private IntBlocks numbers(Reservation storage, int length) {
        IntBlocks blocks = new IntBlocks(storage);
        for (int i = 0; i < length; i++) {
            blocks.add(~i, meter);
        }
        assertEquals(length, blocks.length());
        return blocks;
    }

    private static void check(IntBlocks blocks, int length) {
        for (int i = 0; i < length; i++) {
            assertEquals(~i, blocks.get(i));
        }
    }

    @Test
    void numbersAreReadAndReplacedAcrossBlocks() {
        try (Reservation storage = budget.reserve(0)) {
            IntBlocks blocks = numbers(storage, 40_000);
            check(blocks, 40_000);
            int[] positions = {0, 15, 16, 16_383, 16_384, 32_767, 32_768, 39_999};
            for (int position : positions) {
                blocks.set(position, position + 7);
            }
            for (int position : positions) {
                assertEquals(position + 7, blocks.get(position));
            }
            assertEquals(~17, blocks.get(17));
            assertEquals(~16_385, blocks.get(16_385));
            blocks.fill(20_000, 5, meter);
            assertEquals(60_000, blocks.length());
            assertEquals(5, blocks.get(40_000));
            assertEquals(5, blocks.get(59_999));
        }
    }

    @Test
    void aGrowingSequenceAccountsItsSlotsAndDirectory() {
        long[] expected = {0, 80 + 80, 80 + 80, 144 + 80, 65_552 + 80, 2 * 65_552 + 80};
        for (int i = 0; i < LENGTHS.length; i++) {
            try (Reservation storage = budget.reserve(0)) {
                numbers(storage, LENGTHS[i]);
                assertEquals(expected[i], storage.accountedBytes(), "length " + LENGTHS[i]);
            }
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aCutSequenceAccountsItsLength() {
        long[] expected = {0, 48, 104, 112, 65_576, 65_608};
        for (int i = 0; i < LENGTHS.length; i++) {
            try (Reservation storage = budget.reserve(0)) {
                IntBlocks blocks = numbers(storage, LENGTHS[i]);
                blocks.cut(meter);
                assertEquals(expected[i], storage.accountedBytes(), "length " + LENGTHS[i]);
                check(blocks, LENGTHS[i]);
            }
        }
    }

    @Test
    void anArrayIsReservedBeforeItIsMadeAndBesideTheOneItReplaces() {
        try (Reservation storage = budget.reserve(0)) {
            List<String> made = new ArrayList<>();
            Construction.hook = what -> made.add(what + " " + storage.accountedBytes());
            numbers(storage, 17).cut(meter);
            // The directory of 8 with 80 bytes; the block of 16 with 80, then of 32 with 144, then of 17 with 88; the
            // directory of 1 with 24.
            assertEquals(List.of("directory 80", "block 160", "block " + (160 + 144), "block " + (80 + 144 + 88),
                    "directory " + (80 + 88 + 24)), made);
        } finally {
            Construction.hook = null;
        }
    }

    @Test
    void aRefusedArrayIsNotMade() {
        for (long limit : new long[] {79, 159, 303}) {
            Budget small = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, () -> 0);
            List<String> made = new ArrayList<>();
            try (Reservation storage = small.reserve(0)) {
                Construction.hook = made::add;
                assertThrows(LimitExceeded.class, () -> numbers(storage, 17));
            } finally {
                Construction.hook = null;
            }
            assertEquals(List.of("directory", "block", "block").subList(0, limit < 80 ? 0 : limit < 160 ? 1 : 2), made);
        }
    }

    @Test
    void theDirectoryGrows() {
        try (Reservation storage = budget.reserve(0)) {
            IntBlocks blocks = numbers(storage, 9 * 16_384);
            assertEquals(9 * 65_552 + 16 + 16 * 8, storage.accountedBytes());
            blocks.cut(meter);
            assertEquals(9 * 65_552 + 16 + 9 * 8, storage.accountedBytes());
            check(blocks, 9 * 16_384);
        }
    }
}
