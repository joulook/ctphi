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

import java.util.List;

/**
 * A caveat on the reading of a check's result.
 *
 * @param id the caveat; allowed in {@link Guarantee.Place#CAVEAT}
 * @param events the events the caveat concerns, each once: not empty for
 *     {@link Guarantee#DISTINCT_EVENT_TIMESTAMPS_REQUIRED}, which needs distinct timestamps for
 *     them, and empty for every other caveat
 */
public record Caveat(Guarantee id, List<String> events) {

    /**
     * Checks the components and copies the list.
     *
     * @param id the caveat; allowed in {@link Guarantee.Place#CAVEAT}
     * @param events the events the caveat concerns, each once: not empty for {@link
     *     Guarantee#DISTINCT_EVENT_TIMESTAMPS_REQUIRED}, which needs distinct timestamps for them,
     *     and empty for every other caveat
     * @throws NullPointerException if {@code id} or {@code events}, or an event, is null
     * @throws IllegalArgumentException if {@code id} is not a caveat, or {@code events} is empty
     *     although {@code id} needs events, or not empty although it does not, or an event repeats
     */
    public Caveat {
        Args.nonNull(id, "id");
        events = Args.copy(events, "events");
        if (!id.allowedIn(Guarantee.Place.CAVEAT)) {
            throw new IllegalArgumentException(id.id() + " is not a caveat");
        }
        if (events.isEmpty() == (id == Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED)) {
            throw new IllegalArgumentException("events are listed for "
                    + Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED.id() + " and only for it");
        }
        Args.distinct(events, "the events of a caveat");
    }

    /**
     * Checks that no two caveats of a record have the same identifier.
     *
     * @param caveats the caveats of one record
     * @throws IllegalArgumentException if an identifier repeats
     */
    static void requireDistinctIds(List<Caveat> caveats) {
        Args.distinct(caveats.stream().map(Caveat::id).toList(), "the caveats");
    }
}
