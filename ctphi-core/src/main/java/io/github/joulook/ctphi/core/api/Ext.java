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

import java.math.BigInteger;

/**
 * An integer extended with two infinities: a finite value of any size, {@code +inf} or
 * {@code -inf}. Instances are immutable; two instances are equal when they denote the same value.
 *
 * <p>A finite value is held as a {@code long} while it fits one, and as a {@link BigInteger} only
 * when it does not. Every operation checks for overflow of the {@code long} form and continues in
 * {@code BigInteger} instead of wrapping around, so results are always exact.
 *
 * <p>The values are totally ordered, {@code -inf < n < +inf} for every finite {@code n}, and
 * {@link #min} and {@link #max} follow that order. There is no general addition. A sum that
 * involves an infinity is defined differently by the procedures that use this type, so each of
 * them has its own named operation; they agree on every finite sum and differ only in how the
 * infinities combine:
 *
 * <table class="striped">
 *   <caption>Sums with an infinite operand (n finite)</caption>
 *   <thead>
 *     <tr><th>operation</th><th>n + (+inf)</th><th>n + (-inf)</th><th>(+inf) + (-inf)</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><td>{@link #minPlusSum}</td><td>+inf</td><td>-inf</td><td>+inf</td></tr>
 *     <tr><td>{@link #maxPlusSum}</td><td>+inf</td><td>-inf</td><td>-inf</td></tr>
 *     <tr><td>{@link #labelingSum}</td><td>+inf</td><td>-inf</td><td>-inf</td></tr>
 *     <tr><td>{@link #supSum}</td><td>+inf</td><td>-inf</td><td>-inf</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>Each sum is commutative, and the sum of two equal infinities is that infinity.
 */
public final class Ext implements Comparable<Ext> {

    private static final byte NEGATIVE_INFINITY = -1;
    private static final byte FINITE = 0;
    private static final byte POSITIVE_INFINITY = 1;

    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    /** The value {@code -inf}. */
    public static final Ext NEG_INF = new Ext(NEGATIVE_INFINITY, 0, null);

    /** The value {@code +inf}. */
    public static final Ext POS_INF = new Ext(POSITIVE_INFINITY, 0, null);

    /** The finite value 0. */
    public static final Ext ZERO = new Ext(FINITE, 0, null);

    /** The finite value 1. */
    public static final Ext ONE = new Ext(FINITE, 1, null);

    private final byte kind;
    /** The value when finite and {@link #big} is null. */
    private final long small;
    /** The value when finite and outside the range of {@code long}; null otherwise. */
    private final BigInteger big;

    private Ext(byte kind, long small, BigInteger big) {
        this.kind = kind;
        this.small = small;
        this.big = big;
    }

    /**
     * Returns the finite value {@code value}.
     *
     * @param value the value
     * @return the finite value
     */
    public static Ext of(long value) {
        if (value == 0) {
            return ZERO;
        }
        if (value == 1) {
            return ONE;
        }
        return new Ext(FINITE, value, null);
    }

    /**
     * Returns the finite value {@code value}.
     *
     * @param value the value
     * @return the finite value
     * @throws NullPointerException if {@code value} is null
     */
    public static Ext of(BigInteger value) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        if (value.bitLength() < Long.SIZE) {
            return of(value.longValue());
        }
        return new Ext(FINITE, 0, value);
    }

    /**
     * Returns whether this value is finite.
     *
     * @return true if this value is neither {@code +inf} nor {@code -inf}
     */
    public boolean isFinite() {
        return kind == FINITE;
    }

    /**
     * Returns whether this value is {@code +inf}.
     *
     * @return true if this value is {@code +inf}
     */
    public boolean isPosInf() {
        return kind == POSITIVE_INFINITY;
    }

    /**
     * Returns whether this value is {@code -inf}.
     *
     * @return true if this value is {@code -inf}
     */
    public boolean isNegInf() {
        return kind == NEGATIVE_INFINITY;
    }

    /**
     * Returns whether this value is finite and fits a {@code long}.
     *
     * @return true if {@link #longValueExact()} succeeds
     */
    public boolean fitsLong() {
        return kind == FINITE && big == null;
    }

    /**
     * Returns the sign of this value: -1, 0 or 1. The sign of {@code -inf} is -1 and that of
     * {@code +inf} is 1.
     *
     * @return the sign
     */
    public int signum() {
        if (kind != FINITE) {
            return kind;
        }
        return big == null ? Long.signum(small) : big.signum();
    }

    /**
     * Returns this value as a {@code long}, checking that it is finite and fits.
     *
     * @return the value
     * @throws ArithmeticException if this value is infinite or outside the range of {@code long}
     */
    public long longValueExact() {
        if (!fitsLong()) {
            throw new ArithmeticException(this + " is not a long value");
        }
        return small;
    }

    /**
     * Returns this value as an {@code int}, checking that it is finite and fits.
     *
     * @return the value
     * @throws ArithmeticException if this value is infinite or outside the range of {@code int}
     */
    public int intValueExact() {
        return Math.toIntExact(longValueExact());
    }

    /**
     * Returns this value as a {@link BigInteger}, checking that it is finite.
     *
     * @return the value
     * @throws ArithmeticException if this value is infinite
     */
    public BigInteger bigIntegerValue() {
        if (kind != FINITE) {
            throw new ArithmeticException(this + " is not finite");
        }
        return big != null ? big : BigInteger.valueOf(small);
    }

    /**
     * Returns the smaller of two values in the order {@code -inf < n < +inf}.
     *
     * @param a a value
     * @param b a value
     * @return the smaller value; {@code a} if they are equal
     * @throws NullPointerException if {@code a} or {@code b} is null
     */
    public static Ext min(Ext a, Ext b) {
        if (a == null) {
            throw new NullPointerException("a");
        }
        if (b == null) {
            throw new NullPointerException("b");
        }
        return b.compareTo(a) < 0 ? b : a;
    }

    /**
     * Returns the larger of two values in the order {@code -inf < n < +inf}.
     *
     * @param a a value
     * @param b a value
     * @return the larger value; {@code a} if they are equal
     * @throws NullPointerException if {@code a} or {@code b} is null
     */
    public static Ext max(Ext a, Ext b) {
        if (a == null) {
            throw new NullPointerException("a");
        }
        if (b == null) {
            throw new NullPointerException("b");
        }
        return b.compareTo(a) > 0 ? b : a;
    }

    /**
     * The sum of the min-plus algebra, used with {@link #min}: {@code +inf} is absorbing, so a sum
     * with {@code +inf} is {@code +inf}, even with {@code -inf}. Otherwise a sum with {@code -inf} is
     * {@code -inf}.
     *
     * @param other the other operand
     * @return the sum
     * @throws NullPointerException if {@code other} is null
     */
    public Ext minPlusSum(Ext other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (kind == POSITIVE_INFINITY || other.kind == POSITIVE_INFINITY) {
            return POS_INF;
        }
        if (kind == NEGATIVE_INFINITY || other.kind == NEGATIVE_INFINITY) {
            return NEG_INF;
        }
        return finiteSum(other);
    }

    /**
     * The sum of the max-plus algebra, used with {@link #max}: {@code -inf} is absorbing, so a sum
     * with {@code -inf} is {@code -inf}, even with {@code +inf}. Otherwise a sum with {@code +inf} is
     * {@code +inf}.
     *
     * @param other the other operand
     * @return the sum
     * @throws NullPointerException if {@code other} is null
     */
    public Ext maxPlusSum(Ext other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        return sumWithNegativeInfinityFirst(other);
    }

    /**
     * The sum of path weights in labeling: {@code u + (-inf) = -inf} and {@code u + (+inf) = +inf}.
     * The value {@code -inf} stands for "no path"; it is decided first, so it also absorbs
     * {@code +inf}.
     *
     * @param other the other operand
     * @return the sum
     * @throws NullPointerException if {@code other} is null
     */
    public Ext labelingSum(Ext other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        return sumWithNegativeInfinityFirst(other);
    }

    /**
     * The sum of the supremum computation over a grammar, whose start value is {@code -inf}:
     * {@code -inf} is absorbing in sums, also with {@code +inf}, and otherwise a sum with
     * {@code +inf} is {@code +inf}.
     *
     * @param other the other operand
     * @return the sum
     * @throws NullPointerException if {@code other} is null
     */
    public Ext supSum(Ext other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        return sumWithNegativeInfinityFirst(other);
    }

    private Ext sumWithNegativeInfinityFirst(Ext other) {
        if (kind == NEGATIVE_INFINITY || other.kind == NEGATIVE_INFINITY) {
            return NEG_INF;
        }
        if (kind == POSITIVE_INFINITY || other.kind == POSITIVE_INFINITY) {
            return POS_INF;
        }
        return finiteSum(other);
    }

    /** Returns the exact sum of two finite values. */
    private Ext finiteSum(Ext other) {
        if (big == null && other.big == null) {
            long sum = small + other.small;
            // Overflow if and only if both operands have the sign opposite to the result's.
            if (((small ^ sum) & (other.small ^ sum)) >= 0) {
                return of(sum);
            }
        }
        return of(bigIntegerValue().add(other.bigIntegerValue()));
    }

    /**
     * Compares two values in the order {@code -inf < n < +inf}, finite values by their value.
     *
     * @param other the value to compare with
     * @return a negative number, zero or a positive number as this value is smaller than, equal to
     *     or larger than {@code other}
     * @throws NullPointerException if {@code other} is null
     */
    @Override
    public int compareTo(Ext other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (kind != other.kind) {
            return Integer.compare(kind, other.kind);
        }
        if (kind != FINITE) {
            return 0;
        }
        if (big == null && other.big == null) {
            return Long.compare(small, other.small);
        }
        return bigIntegerValue().compareTo(other.bigIntegerValue());
    }

    /**
     * Returns whether {@code other} is an {@code Ext} with the same value.
     *
     * @param other the object to compare with
     * @return true if both denote the same value
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof Ext ext && compareTo(ext) == 0;
    }

    /**
     * Returns a hash code consistent with {@link #equals}.
     *
     * @return the hash code
     */
    @Override
    public int hashCode() {
        if (kind != FINITE) {
            return kind == POSITIVE_INFINITY ? 0x7f800000 : 0xff800000;
        }
        return big == null ? Long.hashCode(small) : big.hashCode();
    }

    /**
     * Returns {@code inf}, {@code -inf}, or the value in decimal.
     *
     * @return the text form of this value
     */
    @Override
    public String toString() {
        if (kind == POSITIVE_INFINITY) {
            return "inf";
        }
        if (kind == NEGATIVE_INFINITY) {
            return "-inf";
        }
        return big == null ? Long.toString(small) : big.toString();
    }
}
