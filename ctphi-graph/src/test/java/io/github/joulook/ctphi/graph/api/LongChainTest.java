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


package io.github.joulook.ctphi.graph.api;

import static io.github.joulook.ctphi.graph.api.TestGraphs.set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Runs the graph algorithms on a chain much longer than the depth at which a recursive depth-first
 * search overflows the default thread stack. The recursion depth is measured in the same JVM by a
 * deliberately recursive search, and both run in new threads, which get the default stack size.
 */
class LongChainTest {

    private static final int LENGTH = 1_000_000;

    /** The deepest call of the recursive search so far. */
    private static int probeDepth;

    /** Visits the states reachable from {@code state} by recursion, one call per state. */
    private static void recursiveSearch(Dtg graph, boolean[] visited, int state, int depth) {
        probeDepth = Math.max(probeDepth, depth);
        visited[state] = true;
        for (int edge = graph.edgeStart(state); edge < graph.edgeEnd(state); edge++) {
            if (!visited[graph.target(edge)]) {
                recursiveSearch(graph, visited, graph.target(edge), depth + 1);
            }
        }
    }

    /** Runs {@code task} in a new thread with the default stack size and returns what it threw. */
    private static Throwable inNewThread(Runnable task) throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        thread.start();
        thread.join();
        return thrown.get();
    }

    /** Returns the chain 0 -> 1 -> ... -> n-1 with [0,0] edges, closed by n-1 -[1,1]-> 0 if asked. */
    private static Dtg chain(int n, boolean closed) {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < n; q++) {
            builder.addState();
        }
        for (int q = 0; q + 1 < n; q++) {
            builder.addEdge(q, q + 1, 0, 0);
        }
        if (closed) {
            builder.addEdge(n - 1, 0, 1, 1);
        }
        builder.setInitialState(0);
        return builder.build();
    }

    @Test
    void theAlgorithmsHandleAChainBeyondTheRecursionLimit() throws InterruptedException {
        Dtg open = chain(LENGTH, false);
        Throwable overflow = inNewThread(() -> recursiveSearch(open, new boolean[LENGTH], 0, 1));
        assertTrue(overflow instanceof StackOverflowError, "the recursive search did not overflow: " + overflow);
        System.out.println("recursive search overflowed the default thread stack at depth " + probeDepth);
        assertTrue(LENGTH > probeDepth, "the chain is not longer than the recursion limit " + probeDepth);

        Dtg closed = chain(LENGTH, true);
        Throwable failure = inNewThread(() -> {
            Budget budget = Budget.unlimited();
            try (Components openComponents = Graphs.scc(open, budget)) {
                assertEquals(LENGTH, openComponents.count());
                // The search completes the last state of the chain first.
                assertEquals(0, openComponents.component(LENGTH - 1));
                assertEquals(LENGTH - 1, openComponents.component(0));
            }
            assertEquals(0, sizeAndClose(Graphs.div(open, budget)));
            assertEquals(LENGTH, sizeAndClose(Graphs.reach(open, set(LENGTH, 0), budget)));
            try (Components closedComponents = Graphs.scc(closed, budget)) {
                assertEquals(1, closedComponents.count());
            }
            assertEquals(LENGTH, sizeAndClose(Graphs.div(closed, budget)));
            assertEquals(LENGTH, sizeAndClose(Graphs.divIn(closed, set(LENGTH, closedRange(LENGTH)), budget)));
            assertEquals(0, budget.accountedMemory());
        });
        if (failure != null) {
            throw new AssertionError("the iterative algorithms failed on the long chain", failure);
        }
    }

    private static int sizeAndClose(StateSet set) {
        try (set) {
            return set.size();
        }
    }

    private static int[] closedRange(int n) {
        int[] states = new int[n];
        for (int q = 0; q < n; q++) {
            states[q] = q;
        }
        return states;
    }
}
