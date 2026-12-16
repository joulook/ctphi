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


package io.github.joulook.ctphi.graph.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Reservation;

/**
 * Forward reachability by breadth-first search. Takes time linear in the number of states and
 * edges.
 */
public final class Reachability {

    private Reachability() {
    }

    /**
     * Returns the bytes that {@link #forward} holds reserved at most: its queue, 4 bytes per state.
     *
     * @param stateCount the number of states
     * @return the number of bytes
     */
    public static long peakBytes(int stateCount) {
        return 4L * stateCount;
    }

    /**
     * Sets in {@code reached} the states reachable from the members of {@code from}, including
     * them. Gives back all bytes it reserves before it returns or throws.
     *
     * @param graph the graph
     * @param from the start states as a bit set
     * @param reached a clear bit set over the states, to fill
     * @param budget the budget that accounts the queue
     * @param meter the meter that counts the work
     */
    public static void forward(Dtg graph, long[] from, long[] reached, Budget budget, Budget.Meter meter) {
        int n = graph.stateCount();
        Reservation queueBytes = budget.reserve(peakBytes(n));
        try {
            int[] queue = new int[n];
            int tail = 0;
            for (int q = 0; q < n; q++) {
                meter.tick();
                if (Tarjan.isSet(from, q)) {
                    reached[q >>> 6] |= 1L << q;
                    queue[tail++] = q;
                }
            }
            for (int head = 0; head < tail; head++) {
                meter.tick();
                int state = queue[head];
                for (int edge = graph.edgeStart(state); edge < graph.edgeEnd(state); edge++) {
                    meter.tick();
                    int target = graph.target(edge);
                    if ((reached[target >>> 6] & (1L << target)) == 0) {
                        reached[target >>> 6] |= 1L << target;
                        queue[tail++] = target;
                    }
                }
            }
        } finally {
            queueBytes.close();
        }
    }
}
