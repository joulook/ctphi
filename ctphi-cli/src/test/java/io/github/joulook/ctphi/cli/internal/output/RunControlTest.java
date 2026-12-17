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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests the flags that order a run's commit step against a signal: each order of the two, and a
 * race between them in which the snapshot and the interrupt flag must agree.
 */
class RunControlTest {

    @Test
    void signalBeforeCommitIsInTheSnapshot() {
        RunControl control = new RunControl(Budget.unlimited());
        control.signal();
        assertTrue(control.budget().isInterrupted());
        assertTrue(control.shutdownInProgress());
        assertTrue(control.enterCommit());
    }

    @Test
    void signalAfterCommitChangesNothing() {
        RunControl control = new RunControl(Budget.unlimited());
        assertFalse(control.enterCommit());
        control.signal();
        assertFalse(control.budget().isInterrupted());
        assertTrue(control.shutdownInProgress());
    }

    @Test
    void commitIsEnteredOnce() {
        RunControl control = new RunControl(Budget.unlimited());
        control.enterCommit();
        assertThrows(IllegalStateException.class, control::enterCommit);
    }

    @Test
    @Timeout(10)
    void completionReleasesTheWaiter() throws InterruptedException {
        RunControl control = new RunControl(Budget.unlimited());
        CountDownLatch released = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try {
                control.awaitCompletion();
                released.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        waiter.start();
        assertFalse(released.await(50, TimeUnit.MILLISECONDS));
        control.complete();
        assertTrue(released.await(5, TimeUnit.SECONDS));
        waiter.join();
    }

    /**
     * A signal arrives while the commit step is being entered, after the snapshot was read: it
     * waits for the entry to finish, then finds the step entered and leaves the flag clear. Without
     * the lock on either side, the signal would set the flag after a snapshot that said
     * "not interrupted".
     */
    @RepeatedTest(50)
    @Timeout(10)
    void signalDuringCommitEntryWaitsAndChangesNothing() throws InterruptedException {
        Budget budget = Budget.unlimited();
        Thread[] signaller = new Thread[1];
        boolean[] finishedInside = new boolean[1];
        RunControl[] control = new RunControl[1];
        control[0] = new RunControl(budget, () -> {
            CountDownLatch started = new CountDownLatch(1);
            signaller[0] = new Thread(() -> {
                started.countDown();
                control[0].signal();
            });
            signaller[0].start();
            try {
                started.await();
                signaller[0].join(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            finishedInside[0] = !signaller[0].isAlive();
        });
        boolean snapshot = control[0].enterCommit();
        signaller[0].join();
        assertFalse(finishedInside[0], "the signal waits for the commit entry");
        assertFalse(snapshot);
        assertFalse(budget.isInterrupted());
        assertTrue(control[0].shutdownInProgress());
    }

    /**
     * The commit entry takes the snapshot of the flag before it marks the commit step as entered:
     * a signal at the hook between the two, given on the committing thread itself, still sets the
     * flag, and the snapshot taken before it says "not interrupted". The lock keeps every other
     * thread out of this window.
     */
    @Test
    void commitEntryTakesTheSnapshotBeforeTheMark() {
        Budget budget = Budget.unlimited();
        RunControl[] control = new RunControl[1];
        control[0] = new RunControl(budget, () -> control[0].signal());
        assertFalse(control[0].enterCommit());
        assertTrue(budget.isInterrupted());
        control[0].signal();
        assertTrue(control[0].shutdownInProgress());
    }

    /**
     * A signal races the entry to the commit step. Whichever wins, the snapshot equals the interrupt
     * flag once both are done: a signal that came first is in the snapshot, and one that came later
     * left the flag clear. Without the lock, a signal could set the flag after the snapshot was read
     * as false, and the two would disagree.
     */
    @RepeatedTest(50)
    @Timeout(10)
    void snapshotAndFlagAgreeUnderARace() throws InterruptedException {
        for (int round = 0; round < 200; round++) {
            RunControl control = new RunControl(Budget.unlimited());
            CountDownLatch start = new CountDownLatch(1);
            Thread signaller = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                control.signal();
            });
            signaller.start();
            start.countDown();
            boolean snapshot = control.enterCommit();
            signaller.join();
            assertEquals(snapshot, control.budget().isInterrupted(), "round " + round);
            assertTrue(control.shutdownInProgress());
        }
    }
}
