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

package io.github.joulook.ctphi.replay.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.Reservation;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** Tests of the product that is made piece by piece: its value, its bytes and its polls. */
class ArithmeticTest {

    /** The bits of a piece. */
    private static final int PIECE = 16 * 32;

    /** Compares a product with the one of the Java library, and checks what stays accounted. */
    private static void check(BigInteger a, BigInteger b) {
        Budget budget = Budget.unlimited();
        try (Reservation storage = budget.reserve(0)) {
            BigInteger product = new Arithmetic(storage, budget.meter()).product(a, b);
            // Not in the message, which would be long.
            if (!product.equals(a.multiply(b))) {
                throw new AssertionError("wrong product of " + a.bitLength() + " and " + b.bitLength() + " bits");
            }
            assertEquals(Sizes.number((long) a.bitLength() + b.bitLength()), storage.accountedBytes());
        }
    }

    @Test
    void aProductIsThatOfTheLibraryForExtremeFactors() {
        List<BigInteger> factors = new ArrayList<>(List.of(BigInteger.ZERO));
        for (int bits : new int[] {1, 31, 32, 33, 64, PIECE - 32, PIECE - 1, PIECE, PIECE + 1, PIECE + 32, 80 * 32,
            2 * PIECE - 1, 2 * PIECE, 2 * PIECE + 1, 3 * PIECE, 3 * PIECE + 1, 20_000}) {
            BigInteger power = BigInteger.ONE.shiftLeft(bits - 1);
            // The smallest and the largest number of this length, and one with only its ends set.
            factors.add(power);
            factors.add(power.shiftLeft(1).subtract(BigInteger.ONE));
            factors.add(power.setBit(0));
        }
        BigInteger ten = BigInteger.TEN;
        factors.add(ten.pow(1000));
        factors.add(ten.pow(1001).subtract(BigInteger.ONE));
        // A piece of zeros between two others.
        factors.add(BigInteger.ONE.shiftLeft(PIECE).subtract(BigInteger.ONE).shiftLeft(2 * PIECE).add(BigInteger.TWO));
        for (BigInteger a : factors) {
            for (BigInteger b : factors) {
                check(a, b);
            }
        }
    }

    @Test
    void aProductIsThatOfTheLibraryForRandomFactors() {
        Random random = new Random(20261228);
        for (int run = 0; run < 20_000; run++) {
            // The second factor has up to the 3326 bits of a number of 1001 digits; every tenth has more.
            check(new BigInteger(random.nextInt(run % 100 == 0 ? 200_000 : 10_000), random),
                    new BigInteger(random.nextInt(run % 10 == 0 ? 9_000 : 3_327), random));
        }
    }

    @Test
    void theNumbersHeldBetweenThePiecesAreAccounted() {
        BigInteger longer = BigInteger.ONE.shiftLeft(PIECE);
        BigInteger shorter = BigInteger.ONE.shiftLeft(PIECE - 1);
        // 1,026 bits are 33 words: 40, and 16 + 132 rounded up to 152.
        assertEquals(List.of(0L, 192L, 384L), requests(longer, longer));
        // One factor has a single piece: 1,025 bits.
        assertEquals(List.of(0L, 192L), requests(longer, shorter));
        assertEquals(List.of(0L, 192L), requests(shorter, longer));
    }

    private static List<Long> requests(BigInteger a, BigInteger b) {
        MemoryFaults plan = MemoryFaults.recording();
        try (Reservation storage = plan.budget().reserve(0)) {
            new Arithmetic(storage, plan.budget().meter()).product(a, b);
        }
        return plan.requests().stream().map(MemoryFaults.Request::bytes).toList();
    }

    @Test
    void theLimitsAreCheckedBeforeEachPiece() {
        // A piece of a number of 4,096 words counts 1 + 1,024 units, so each one reaches a poll.
        BigInteger a = BigInteger.ONE.shiftLeft(32 * 4096 - 1);
        BigInteger two = BigInteger.ONE.shiftLeft(PIECE);
        BigInteger five = BigInteger.ONE.shiftLeft(4 * PIECE);
        assertEquals(1 + 2, polls(a, two, Long.MAX_VALUE));
        assertEquals(1 + 5, polls(a, five, Long.MAX_VALUE));
        // The first poll is that of the meter; the deadline passes before the n-th one.
        for (long n = 2; n <= 6; n++) {
            long acting = n;
            assertEquals(LimitExceeded.Kind.TIME,
                    assertThrows(LimitExceeded.class, () -> polls(a, five, acting)).kind());
        }
        // Counted in units, not in pieces: 1 + 511 and 1 + 511 make one poll, 1 + 510 and 1 + 510 none.
        assertEquals(1 + 1, polls(BigInteger.ONE.shiftLeft(32 * 4 * 511 - 1), two, Long.MAX_VALUE));
        assertEquals(1, polls(BigInteger.ONE.shiftLeft(32 * 4 * 510 - 1), two, Long.MAX_VALUE));
    }

    /** Returns the number of polls of a product; from the {@code acting}-th on, the deadline has passed. */
    private static long polls(BigInteger a, BigInteger b, long acting) {
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0,
                () -> readings.incrementAndGet() >= acting ? 1 : 0);
        try (Reservation storage = budget.reserve(0)) {
            new Arithmetic(storage, budget.meter()).product(a, b);
        }
        return readings.get();
    }
}
