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

import io.github.joulook.ctphi.cli.internal.report.Stats;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The measurements of the check or certificate being evaluated, kept so that a record can state
 * them even when the evaluation does not complete. Each new name is accounted in the run's
 * reservation, twice: once for the measurement and once for the copy that a record keeps. Used by
 * the run's main thread only.
 */
public final class Measurements {

    private final Map<String, Long> values = new LinkedHashMap<>();
    private final Reservation reservation;

    /**
     * Creates an empty set of measurements.
     *
     * @param reservation the run's reservation, which accounts the measurements
     */
    Measurements(Reservation reservation) {
        this.reservation = reservation;
    }

    /**
     * Records a measurement, replacing an earlier one of the same name.
     *
     * @param name the name: a lower-case letter followed by letters and digits
     * @param value the value, not negative
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if the name or value is not of that form
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#MEMORY} if a new name would exceed the
     *     memory limit; nothing is then recorded
     */
    public void put(String name, long value) {
        Stats.checkMeasurement(name, value);
        if (!values.containsKey(name)) {
            reservation.add(2 * (RunContext.OBJECT_BYTES + RunContext.text(name)));
        }
        values.put(name, value);
    }

    /**
     * Returns the measurements recorded so far.
     *
     * @return an immutable copy
     */
    Stats snapshot() {
        return new Stats(values);
    }
}
