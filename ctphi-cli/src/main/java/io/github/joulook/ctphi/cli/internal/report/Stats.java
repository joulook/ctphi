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

package io.github.joulook.ctphi.cli.internal.report;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Measurements of one check, such as sizes and times, by name in insertion order. They are
 * measurements, not results.
 *
 * @param values the measurements: names of a lower-case letter followed by letters and digits,
 *     mapped to non-negative counts
 */
public record Stats(Map<String, Long> values) {

    private static final Pattern NAME = Pattern.compile("[a-z][A-Za-z0-9]*");

    /** No measurement. */
    public static final Stats NONE = new Stats(Map.of());

    /**
     * Checks and copies the measurements, keeping their order.
     *
     * @param values the measurements: names of a lower-case letter followed by letters and digits,
     *     mapped to non-negative counts
     * @throws NullPointerException if {@code values}, a name or a count is null
     * @throws IllegalArgumentException if a name is not of the form above or a count is negative
     */
    public Stats {
        Args.nonNull(values, "values");
        Map<String, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : values.entrySet()) {
            String name = Args.nonNull(entry.getKey(), "values");
            long count = Args.nonNull(entry.getValue(), "values");
            checkMeasurement(name, count);
            copy.put(name, count);
        }
        values = Collections.unmodifiableMap(copy);
    }

    /**
     * Checks one measurement.
     *
     * @param name the name
     * @param count the count
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if the name is not of the form above or the count is negative
     */
    public static void checkMeasurement(String name, long count) {
        Args.nonNull(name, "name");
        if (!NAME.matcher(name).matches() || count < 0) {
            throw new IllegalArgumentException("not a measurement name or count");
        }
    }
}
