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

import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interval;
import java.math.BigInteger;

/**
 * The amounts of time that a constraint allows between two occurrences in a fixed order. Both bounds
 * are allowed amounts themselves. If the lower bound exceeds the upper one, no amount is allowed.
 *
 * @param lower the lower bound, at least 0
 * @param upper the upper bound, or positive infinity
 */
record Window(Ext lower, Ext upper) {

    /**
     * Returns the times allowed from a source to a target that comes with it or later.
     *
     * @param lower the lower bound of the distance
     * @param upper the upper bound of the distance
     * @return the window
     */
    static Window sourceFirst(Ext lower, Ext upper) {
        return new Window(Ext.max(lower, Ext.ZERO), upper);
    }

    /**
     * Returns the times allowed from a target to a source that comes with it or later; the distance is
     * then the negative of the time.
     *
     * @param lower the lower bound of the distance
     * @param upper the upper bound of the distance
     * @return the window
     */
    static Window targetFirst(Ext lower, Ext upper) {
        return new Window(Ext.max(negative(upper), Ext.ZERO), negative(lower));
    }

    /**
     * Tells whether the window allows no time at all.
     *
     * @return whether it is empty
     */
    boolean isEmpty() {
        return lower.compareTo(upper) > 0;
    }

    /**
     * Tells whether a time is allowed.
     *
     * @param time the time
     * @return whether it is in the window
     */
    boolean contains(Ext time) {
        return !isBelow(time) && !isAbove(time);
    }

    /**
     * Tells whether a time is less than every allowed one, for a window that is not empty.
     *
     * @param time the time
     * @return whether it is below the lower bound
     */
    boolean isBelow(Ext time) {
        return time.compareTo(lower) < 0;
    }

    /**
     * Tells whether a time is more than every allowed one, for a window that is not empty.
     *
     * @param time the time
     * @return whether it is above the upper bound
     */
    boolean isAbove(Ext time) {
        return time.compareTo(upper) > 0;
    }

    /**
     * Tells whether an interval as written in a clause contains a time.
     *
     * @param interval the interval
     * @param time the time
     * @return whether it contains it
     */
    static boolean contains(Interval interval, Ext time) {
        if (!(interval instanceof Interval.Bounded bounded)) {
            return false;
        }
        int toLower = time.compareTo(bounded.lower().value());
        int toUpper = time.compareTo(bounded.upper().value());
        return (toLower > 0 || toLower == 0 && bounded.lowerClosed())
                && (toUpper < 0 || toUpper == 0 && bounded.upperClosed());
    }

    private static Ext negative(Ext value) {
        if (value.isFinite()) {
            BigInteger number = value.bigIntegerValue();
            return Ext.of(number.negate());
        }
        return value.isPosInf() ? Ext.NEG_INF : Ext.POS_INF;
    }
}
