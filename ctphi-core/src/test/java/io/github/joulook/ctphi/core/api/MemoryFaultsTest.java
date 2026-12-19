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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class MemoryFaultsTest {

    @Test
    void theFixturesShareThePackageOfTheBudgetOnTheClassPath() {
        assertFalse(Budget.class.getModule().isNamed(), "the tests run on the class path");
        assertSame(Budget.class.getClassLoader(), MemoryFaults.class.getClassLoader());
    }

    @Test
    void aRecordingPlanNumbersEveryRequestWithItsSiteAndFailsNone() {
        MemoryFaults plan = MemoryFaults.recording();
        Budget budget = plan.budget();
        Reservation reservation = budget.reserve(0);
        reservation.add(5);
        DtgBuilder builder = new DtgBuilder(budget);
        builder.proposition("p");
        builder.close();
        reservation.close();
        List<MemoryFaults.Request> requests = plan.requests();
        String test = "MemoryFaultsTest.aRecordingPlanNumbersEveryRequestWithItsSiteAndFailsNone";
        assertEquals(new MemoryFaults.Request(1, test, 0), requests.get(0));
        assertEquals(new MemoryFaults.Request(2, test, 5), requests.get(1));
        assertEquals(new MemoryFaults.Request(3, "DtgBuilder.<init>", 0), requests.get(2));
        assertEquals(new MemoryFaults.Request(4, "DtgBuilder.chargeNameMap", 416), requests.get(3));
        assertEquals(0, plan.accountedBefore(requests.get(1)));
        assertEquals(5, plan.accountedBefore(requests.get(2)));
        assertEquals(5, plan.accountedBefore(requests.get(3)));
        assertEquals("DtgBuilder.chargeNameMap", requests.get(5).site());
        assertEquals(88 + Dtg.nameBytes("p"), requests.get(5).bytes());
        assertEquals(2, plan.countAt("DtgBuilder.chargeNameMap"));
        assertEquals(416 + 88 + Dtg.nameBytes("p"), plan.sumAt("DtgBuilder.chargeNameMap", 2));
        assertTrue(plan.failed().isEmpty());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aSummingPlanAddsUpTheRequestsPerSiteAndKeepsNoRecord() {
        MemoryFaults plan = MemoryFaults.summing();
        Budget budget = plan.budget();
        Reservation reservation = budget.reserve(0);
        reservation.add(5);
        DtgBuilder builder = new DtgBuilder(budget);
        builder.proposition("p");
        builder.close();
        reservation.close();
        String test = "MemoryFaultsTest.aSummingPlanAddsUpTheRequestsPerSiteAndKeepsNoRecord";
        Map<String, MemoryFaults.SiteSum> sums = plan.sums();
        assertEquals(new MemoryFaults.SiteSum(2, 5), sums.get(test));
        assertEquals(new MemoryFaults.SiteSum(1, 0), sums.get("DtgBuilder.<init>"));
        assertEquals(new MemoryFaults.SiteSum(2, 416 + 88 + Dtg.nameBytes("p")), sums.get("DtgBuilder.chargeNameMap"));
        assertEquals(List.copyOf(new TreeSet<>(sums.keySet())), List.copyOf(sums.keySet()), "in alphabetical order");
        assertEquals(List.of(), plan.requests());
        assertTrue(plan.failed().isEmpty());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aFailingPlanFailsExactlyThatRequestAndAccountsNothingForIt() {
        for (int k = 1; k <= 4; k++) {
            MemoryFaults plan = MemoryFaults.failingAt(k);
            Budget budget = plan.budget();
            List<Reservation> made = new ArrayList<>();
            int failAt = k;
            LimitExceeded e = assertThrows(LimitExceeded.class, () -> {
                for (int i = 1; i <= failAt; i++) {
                    made.add(budget.reserve(7));
                }
            }, () -> "the request " + failAt + " passed");
            assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
            assertEquals(k, plan.requests().size());
            assertEquals(k, plan.failed().orElseThrow().number());
            assertEquals(7L * (k - 1), budget.accountedMemory());
            made.forEach(Reservation::close);
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void aFailedZeroRequestLeavesTheBudgetUnchanged() {
        MemoryFaults plan = MemoryFaults.failingAt(2);
        Budget budget = plan.budget();
        Reservation held = budget.reserve(10);
        assertThrows(LimitExceeded.class, () -> held.add(0));
        assertEquals(10, budget.accountedMemory());
        MemoryFaults.Request failed = plan.failed().orElseThrow();
        assertEquals(2, failed.number());
        assertEquals(0, failed.bytes());
        assertTrue(failed.site().startsWith("MemoryFaultsTest."), failed.site());
        held.close();
    }

    @Test
    void theConstructorOfTheBuilderFailsCleanlyAtItsAllowance() {
        MemoryFaults plan = MemoryFaults.failingAt(2);
        assertThrows(LimitExceeded.class, () -> new DtgBuilder(plan.budget()));
        assertEquals("DtgBuilder.chargeNameMap", plan.failed().orElseThrow().site());
        assertEquals(0, plan.budget().accountedMemory());
    }
}
