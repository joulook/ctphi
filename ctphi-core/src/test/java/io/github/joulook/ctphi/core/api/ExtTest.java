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


package io.github.joulook.ctphi.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.List;
import java.util.function.BinaryOperator;
import org.junit.jupiter.api.Test;

/** Tests exact arithmetic on integers with infinities, and the sum of each convention. */
class ExtTest {

    private static final Ext INF = Ext.POS_INF;
    private static final Ext NEG = Ext.NEG_INF;
    private static final Ext FIVE = Ext.of(5);
    private static final Ext MAX = Ext.of(Long.MAX_VALUE);
    private static final Ext MIN = Ext.of(Long.MIN_VALUE);
    private static final BigInteger TWO_TO_63 = BigInteger.ONE.shiftLeft(63);

    /**
     * Checks one row per pair of kinds of operands, in both orders: finite + finite, finite and
     * +inf, finite and -inf, +inf and +inf, -inf and -inf, +inf and -inf.
     */
    private static void assertTable(BinaryOperator<Ext> sum, Ext finitePlusInf, Ext finitePlusNegInf,
            Ext infPlusNegInf) {
        List<Ext[]> rows = List.of(
                new Ext[] {FIVE, Ext.of(-7), Ext.of(-2)},
                new Ext[] {FIVE, INF, finitePlusInf},
                new Ext[] {FIVE, NEG, finitePlusNegInf},
                new Ext[] {INF, INF, INF},
                new Ext[] {NEG, NEG, NEG},
                new Ext[] {INF, NEG, infPlusNegInf});
        for (Ext[] row : rows) {
            assertEquals(row[2], sum.apply(row[0], row[1]), row[0] + " + " + row[1]);
            assertEquals(row[2], sum.apply(row[1], row[0]), row[1] + " + " + row[0]);
        }
        // Finite operands beyond long, with an infinity.
        Ext big = Ext.of(TWO_TO_63);
        assertEquals(finitePlusInf, sum.apply(big, INF));
        assertEquals(finitePlusNegInf, sum.apply(NEG, big));
    }

    @Test
    void minPlusSumMakesPositiveInfinityAbsorbing() {
        assertTable(Ext::minPlusSum, INF, NEG, INF);
    }

    @Test
    void maxPlusSumMakesNegativeInfinityAbsorbing() {
        assertTable(Ext::maxPlusSum, INF, NEG, NEG);
    }

    @Test
    void labelingSumDecidesNoPathBeforeInfinity() {
        assertTable(Ext::labelingSum, INF, NEG, NEG);
    }

    @Test
    void supremumSumMakesNegativeInfinityAbsorbing() {
        assertTable(Ext::supSum, INF, NEG, NEG);
    }

    @Test
    void minAndMaxFollowTheOrderWithInfinitiesAtTheEnds() {
        assertSame(NEG, Ext.min(NEG, MIN));
        assertSame(MIN, Ext.min(INF, MIN));
        assertSame(INF, Ext.max(MAX, INF));
        assertSame(MAX, Ext.max(NEG, MAX));
        assertEquals(FIVE, Ext.min(FIVE, Ext.of(TWO_TO_63)));
        assertEquals(Ext.of(TWO_TO_63.negate().subtract(BigInteger.ONE)),
                Ext.min(MIN, Ext.of(TWO_TO_63.negate().subtract(BigInteger.ONE))));
        assertTrue(NEG.compareTo(Ext.of(TWO_TO_63.negate().shiftLeft(100))) < 0);
        assertTrue(INF.compareTo(Ext.of(TWO_TO_63.shiftLeft(100))) > 0);
        assertEquals(0, INF.compareTo(INF));
        assertEquals(0, NEG.compareTo(NEG));
    }

    @Test
    void sumsAtTheEndsOfLongAreExact() {
        List<BinaryOperator<Ext>> sums = List.of(Ext::minPlusSum, Ext::maxPlusSum, Ext::labelingSum, Ext::supSum);
        for (BinaryOperator<Ext> sum : sums) {
            assertEquals(Ext.of(TWO_TO_63), sum.apply(MAX, Ext.ONE));
            assertEquals(Ext.of(TWO_TO_63.negate().subtract(BigInteger.ONE)), sum.apply(MIN, Ext.of(-1)));
            assertEquals(Ext.of(TWO_TO_63.shiftLeft(1).subtract(BigInteger.TWO)), sum.apply(MAX, MAX));
            assertEquals(Ext.of(TWO_TO_63.negate().shiftLeft(1)), sum.apply(MIN, MIN));
            assertEquals(Ext.of(-1), sum.apply(MAX, MIN));
            // Back into the range of long.
            Ext back = sum.apply(Ext.of(TWO_TO_63), Ext.of(-1));
            assertEquals(MAX, back);
            assertTrue(back.fitsLong());
            assertEquals(Long.MAX_VALUE, back.longValueExact());
        }
    }

    @Test
    void equalValuesAreEqualWhateverTheirForm() {
        Ext fromBig = Ext.of(BigInteger.valueOf(Long.MIN_VALUE));
        assertTrue(fromBig.fitsLong());
        assertEquals(MIN, fromBig);
        assertEquals(MIN.hashCode(), fromBig.hashCode());
        assertEquals(Ext.of(TWO_TO_63), Ext.of(new BigInteger(TWO_TO_63.toString())));
        assertFalse(Ext.of(TWO_TO_63).fitsLong());
        assertFalse(INF.equals(NEG));
        assertFalse(INF.equals(MAX));
        assertTrue(INF.hashCode() != NEG.hashCode());
    }

    @Test
    void conversionsAreCheckedAndNeverWrap() {
        assertEquals(Integer.MAX_VALUE, Ext.of(Integer.MAX_VALUE).intValueExact());
        assertEquals(Integer.MIN_VALUE, Ext.of(Integer.MIN_VALUE).intValueExact());
        assertThrows(ArithmeticException.class, () -> Ext.of(Integer.MAX_VALUE + 1L).intValueExact());
        assertThrows(ArithmeticException.class, () -> Ext.of(Integer.MIN_VALUE - 1L).intValueExact());
        assertThrows(ArithmeticException.class, () -> Ext.of(TWO_TO_63).longValueExact());
        assertThrows(ArithmeticException.class, () -> Ext.of(TWO_TO_63).intValueExact());
        assertThrows(ArithmeticException.class, INF::longValueExact);
        assertThrows(ArithmeticException.class, NEG::intValueExact);
        assertThrows(ArithmeticException.class, INF::bigIntegerValue);
        assertEquals(TWO_TO_63, Ext.of(TWO_TO_63).bigIntegerValue());
        assertEquals(BigInteger.valueOf(Long.MIN_VALUE), MIN.bigIntegerValue());
    }

    @Test
    void signAndTextForm() {
        assertEquals(1, INF.signum());
        assertEquals(-1, NEG.signum());
        assertEquals(0, Ext.ZERO.signum());
        assertEquals(-1, Ext.of(TWO_TO_63.negate().subtract(BigInteger.ONE)).signum());
        assertEquals("inf", INF.toString());
        assertEquals("-inf", NEG.toString());
        assertEquals("9223372036854775808", Ext.of(TWO_TO_63).toString());
        assertEquals("-9223372036854775808", MIN.toString());
        assertTrue(INF.isPosInf() && !INF.isFinite() && !INF.isNegInf());
        assertTrue(NEG.isNegInf() && !NEG.isFinite() && !NEG.isPosInf());
    }

    @Test
    void nullOperandsAreRefusedByName() {
        Ext one = Ext.of(1);
        assertEquals("value", assertThrows(NullPointerException.class, () -> Ext.of((BigInteger) null)).getMessage());
        assertEquals("a", assertThrows(NullPointerException.class, () -> Ext.min(null, one)).getMessage());
        assertEquals("b", assertThrows(NullPointerException.class, () -> Ext.min(one, null)).getMessage());
        assertEquals("a", assertThrows(NullPointerException.class, () -> Ext.max(null, one)).getMessage());
        assertEquals("b", assertThrows(NullPointerException.class, () -> Ext.max(one, null)).getMessage());
        List<BinaryOperator<Ext>> sums = List.of(Ext::minPlusSum, Ext::maxPlusSum, Ext::labelingSum, Ext::supSum);
        for (BinaryOperator<Ext> sum : sums) {
            for (Ext value : List.of(Ext.NEG_INF, one, Ext.POS_INF)) {
                assertEquals("other",
                        assertThrows(NullPointerException.class, () -> sum.apply(value, null)).getMessage());
            }
        }
        assertEquals("other", assertThrows(NullPointerException.class, () -> one.compareTo(null)).getMessage());
        assertFalse(one.equals(null));
    }
}
