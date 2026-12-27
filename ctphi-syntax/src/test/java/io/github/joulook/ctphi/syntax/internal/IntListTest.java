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

package io.github.joulook.ctphi.syntax.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.Reservation;
import org.junit.jupiter.api.Test;

/** Tests what a growing array of numbers accounts. */
class IntListTest {

    @Test
    void anArrayIsAccountedWithItsHeaderAndTheOldOneIsHeldWhileItGrows() {
        MemoryFaults plan = MemoryFaults.summing();
        try (Reservation storage = plan.budget().reserve(0)) {
            IntList list = new IntList(storage, plan.budget().meter());
            assertEquals(0, storage.accountedBytes());
            list.add(7);
            assertEquals(16 + 4 * 8, storage.accountedBytes());
            for (int i = 1; i < 8; i++) {
                list.add(i);
            }
            assertEquals(48, plan.peak());
            list.add(8);
            assertEquals(48 + 80, plan.peak());
            assertEquals(16 + 4 * 16, storage.accountedBytes());
            assertEquals(7, list.get(0));
            assertEquals(8, list.get(8));
        }
    }
}
