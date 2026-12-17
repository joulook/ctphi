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

import io.github.joulook.ctphi.core.api.Budget;
import java.util.concurrent.CountDownLatch;

/**
 * The flags that order a run against an interrupt from outside the process.
 *
 * <p>A run is interrupted if and only if an interrupt was signalled before the main thread entered
 * the commit step. The interrupt flag is the one of the run's {@link Budget}, which the budget's
 * polls test. Entry to the commit step and the signal's update of the flags exclude each other
 * through one private lock, so that exactly one of them comes first.
 *
 * <p>Threads: {@link #signal} and {@link #awaitCompletion} may be called from any thread; every
 * other method only by the run's main thread.
 */
public final class RunControl {

    private final Object commitLock = new Object();
    private final Budget budget;
    private final CountDownLatch completionLatch = new CountDownLatch(1);
    /** Runs inside the commit step's critical section, between the snapshot and the mark; for tests. */
    private final Runnable insideCommitEntry;
    private boolean enteredCommit;
    private volatile boolean shutdownInProgress;

    /**
     * Creates the flags of a run that uses {@code budget}.
     *
     * @param budget the run's budget, whose interrupt flag is the run's
     * @throws NullPointerException if {@code budget} is null
     */
    public RunControl(Budget budget) {
        this(budget, () -> { });
    }

    /**
     * Creates the flags of a run that uses {@code budget}, running {@code insideCommitEntry} in the
     * commit step's critical section after the snapshot is read and before the step is marked as
     * entered, so that a test can place a signal there.
     *
     * @param budget the run's budget, whose interrupt flag is the run's
     * @param insideCommitEntry the action
     * @throws NullPointerException if {@code budget} or {@code insideCommitEntry} is null
     */
    RunControl(Budget budget, Runnable insideCommitEntry) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (insideCommitEntry == null) {
            throw new NullPointerException("insideCommitEntry");
        }
        this.budget = budget;
        this.insideCommitEntry = insideCommitEntry;
    }

    /**
     * Returns the run's budget.
     *
     * @return the budget
     */
    public Budget budget() {
        return budget;
    }

    /**
     * Enters the commit step: under the lock, reads the interrupt flag into the snapshot and marks
     * the commit step as entered. Called once per run.
     *
     * @return the snapshot: whether the run was interrupted
     * @throws IllegalStateException if the commit step was already entered
     */
    public boolean enterCommit() {
        synchronized (commitLock) {
            if (enteredCommit) {
                throw new IllegalStateException("the commit step is entered once");
            }
            boolean snapshot = budget.isInterrupted();
            insideCommitEntry.run();
            enteredCommit = true;
            return snapshot;
        }
    }

    /**
     * Records an interrupt from outside the process, as a handler of interrupts does each time:
     * under the lock, marks shutdown as in progress and, if the commit step was not yet entered,
     * sets the interrupt flag. A signal after entry to the commit step changes no report.
     */
    public void signal() {
        synchronized (commitLock) {
            shutdownInProgress = true;
            if (!enteredCommit) {
                budget.interrupt();
            }
        }
    }

    /**
     * Returns whether shutdown is in progress, in which case the entry point must not exit the JVM
     * itself.
     *
     * @return {@code true} once {@link #signal} was called
     */
    public boolean shutdownInProgress() {
        return shutdownInProgress;
    }

    /** Marks the run's output as fixed: called once, in the entry point's {@code finally} block. */
    public void complete() {
        completionLatch.countDown();
    }

    /**
     * Waits until the run's output is fixed, as a handler of interrupts does after {@link #signal}.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public void awaitCompletion() throws InterruptedException {
        completionLatch.await();
    }
}
