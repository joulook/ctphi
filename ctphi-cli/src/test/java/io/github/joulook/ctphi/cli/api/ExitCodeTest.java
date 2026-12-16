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

package io.github.joulook.ctphi.cli.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Tests that the exit codes keep their documented numeric values. */
class ExitCodeTest {

    @Test
    void exitCodesHaveTheirDocumentedValuesInOrder() {
        assertEquals(0, ExitCode.SUCCESS.code());
        assertEquals(1, ExitCode.NEGATIVE.code());
        assertEquals(2, ExitCode.NO_VERDICT.code());
        assertEquals(3, ExitCode.RESOURCE_LIMIT.code());
        assertEquals(4, ExitCode.INPUT_REJECTED.code());
        assertEquals(5, ExitCode.USAGE_ERROR.code());
        assertEquals(6, ExitCode.TOOL_ERROR.code());
        ExitCode[] codes = ExitCode.values();
        assertEquals(7, codes.length);
        for (int i = 0; i < codes.length; i++) {
            assertEquals(i, codes[i].code(), codes[i].name());
        }
    }
}
