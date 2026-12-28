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

package io.github.joulook.ctphi.cli.internal.output;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.util.function.Consumer;

/**
 * The accounted results that a part of a run holds until its end, and the one way they are closed.
 *
 * <p>{@link #closeAll} closes every result, the last one held first, each in a {@code try} of its
 * own, so that a closing that fails leaves none of the others open; the reservation of the lists is
 * closed last, in every case. It returns the first failure and throws nothing.
 *
 * <p>What the caller does with that failure: apart from an {@link Error}, closing fails only when
 * more bytes are given back than are accounted. The accounts by which a memory limit was judged are
 * then wrong, so the failure is an internal error and takes the place of a limit, an interrupt or a
 * rejection by which the run was ending; an earlier internal error stays.
 *
 * <p>Used by the run's main thread only.
 */
final class HeldResults {

    /**
     * A test hook, null in a run: called with each object just after its {@code close} has returned,
     * inside the {@code try} of that object, so that what it throws stands for a failure of that
     * closing after the bytes were given back.
     */
    static volatile Consumer<Accounted> closingHook;

    /** The slots of the list of results, and of the other lists across the files of a run. */
    private final Reservation lists;
    private final GrowingList<Accounted> held;

    /**
     * Creates an empty list, with a reservation of its own.
     *
     * @param budget the run's budget
     * @throws LimitExceeded if the time limit is reached
     * @throws Interrupted if the run is interrupted
     */
    HeldResults(Budget budget) {
        Budget.Meter meter = budget.meter();
        lists = budget.reserve(0);
        held = new GrowingList<>(lists, meter);
    }

    /**
     * Returns the reservation of the list, in which the caller may account further lists that live
     * as long as the results.
     *
     * @return the reservation, which {@link #closeAll} closes
     */
    Reservation lists() {
        return lists;
    }

    /**
     * Registers a result for closing; if the registration itself fails, the result is closed at
     * once, so that it never lacks an owner.
     *
     * @param result the result
     * @throws LimitExceeded if the list cannot grow
     * @throws Interrupted if the run is interrupted
     */
    void hold(Accounted result) {
        try {
            ReadStep.handOver("result");
            held.add(result);
        } catch (LimitExceeded | Interrupted e) {
            rethrow(close(result));
            throw e;
        } catch (RuntimeException | Error e) {
            close(result);
            throw e;
        }
    }

    /**
     * Closes every result and then the reservation of the lists.
     *
     * @return the first failure, or null if all were closed
     */
    Throwable closeAll() {
        Throwable first = null;
        for (int index = held.size() - 1; index >= 0; index--) {
            Throwable failure = close(held.get(index));
            first = first == null ? failure : first;
        }
        try {
            lists.close();
        } catch (RuntimeException | Error e) {
            first = first == null ? e : first;
        }
        return first;
    }

    /**
     * Closes one object.
     *
     * @param result the object
     * @return the failure, or null if it was closed
     */
    static Throwable close(Accounted result) {
        try {
            result.close();
            Consumer<Accounted> hook = closingHook;
            if (hook != null) {
                hook.accept(result);
            }
            return null;
        } catch (RuntimeException | Error e) {
            return e;
        }
    }

    /**
     * Throws a failure that {@link #closeAll} or {@link #close} returned.
     *
     * @param failure the failure, or null, for which nothing is thrown
     */
    static void rethrow(Throwable failure) {
        if (failure instanceof Error error) {
            throw error;
        }
        if (failure != null) {
            throw (RuntimeException) failure;
        }
    }
}
