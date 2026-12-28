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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Reservation;
import java.math.BigInteger;

/**
 * Exact arithmetic on natural numbers whose results are accounted: the bytes of a result are
 * reserved, and its work counted, before it is computed. Whoever drops a result gives its bytes back
 * to the reservation.
 *
 * <p>The work of a sum or difference of {@code w} words of 32 bits is {@code 1 + w/64} units, that of
 * a product of {@code v} and {@code w} words, one of them with at most {@value #PIECE_WORDS},
 * {@code 1 + v*w/64}. If both factors are longer, the second is cut into pieces of
 * {@value #PIECE_WORDS} words, and the work of each piece is counted before it is multiplied. The longest
 * single operation is thus one sum, or one such piece with its addition; the meter checks the limits
 * between them whenever enough units have come together.
 *
 * @param storage the reservation that takes the bytes
 * @param meter counts the work
 */
record Arithmetic(Reservation storage, Budget.Meter meter) {

    /**
     * The words of a piece of a factor. {@link BigInteger#multiply} takes time proportional to both
     * lengths if one factor has fewer than 80 words. For longer factors it uses methods that are meant
     * for factors of about the same length, and that are many times slower if one is much longer.
     *
     * <p>The pieces are shorter than that bound because the JVM uses its fast multiplication only after
     * some thousands of calls. In a fresh JVM, 16 words were the fastest of the lengths measured.
     */
    static final int PIECE_WORDS = 16;

    private static final int PIECE_BITS = 32 * PIECE_WORDS;
    private static final BigInteger PIECE_MASK = BigInteger.ONE.shiftLeft(PIECE_BITS).subtract(BigInteger.ONE);

    /**
     * Returns the sum of two numbers.
     *
     * @param a a natural number
     * @param b a natural number
     * @return the sum
     */
    BigInteger sum(BigInteger a, BigInteger b) {
        reserve(Math.max(a.bitLength(), b.bitLength()) + 1L);
        return a.add(b);
    }

    /**
     * Returns the difference of two numbers.
     *
     * @param a a natural number
     * @param b a natural number that is at most {@code a}
     * @return the difference
     */
    BigInteger difference(BigInteger a, BigInteger b) {
        reserve(a.bitLength());
        return a.subtract(b);
    }

    /**
     * Returns the product of two numbers. If it is made piece by piece, twice the bytes of the result
     * are reserved besides until it is done: for the sum so far and for the product of a piece.
     *
     * @param a a natural number
     * @param b a natural number; if one factor is much longer than the other, the shorter one
     * @return the product
     */
    BigInteger product(BigInteger a, BigInteger b) {
        long bytes = Sizes.number((long) a.bitLength() + b.bitLength());
        storage.add(bytes);
        long words = Sizes.words(a.bitLength());
        if (words <= PIECE_WORDS || b.bitLength() <= PIECE_BITS) {
            meter.add(1 + words * Sizes.words(b.bitLength()) / 64);
            return a.multiply(b);
        }
        storage.add(2 * bytes);
        BigInteger product = BigInteger.ZERO;
        for (int from = (b.bitLength() - 1) / PIECE_BITS * PIECE_BITS; from >= 0; from -= PIECE_BITS) {
            meter.add(1 + words * PIECE_WORDS / 64);
            // Two statements, so that no more than three long numbers exist at any time.
            product = product.shiftLeft(PIECE_BITS);
            product = product.add(a.multiply(b.shiftRight(from).and(PIECE_MASK)));
        }
        storage.remove(2 * bytes);
        return product;
    }

    private void reserve(long bits) {
        storage.add(Sizes.number(bits));
        meter.add(1 + Sizes.words(bits) / 64);
    }
}
