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
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Diagnostic.Severity;
import org.junit.jupiter.api.Test;

/** Tests the checks of a diagnostic's components. */
class DiagnosticTest {

    @Test
    void positionsAreOptionalALineNeedsAFileAndAColumnALine() {
        Diagnostic full = new Diagnostic(Severity.WARNING, "W-TG-COUNT", "a.tg", 3, 1, "count");
        assertEquals(3, full.line());
        new Diagnostic(Severity.ERROR, "E-X", "a.tg", 3, 0, "line only");
        new Diagnostic(Severity.ERROR, "E-X", null, 0, 0, "no file");
        assertThrows(IllegalArgumentException.class, () -> new Diagnostic(Severity.ERROR, "E-X", "a", 0, 1, "m"));
        assertThrows(IllegalArgumentException.class, () -> new Diagnostic(Severity.ERROR, "E-X", "a", -1, 0, "m"));
        assertThrows(IllegalArgumentException.class, () -> new Diagnostic(Severity.ERROR, "E-X", "a", 1, -1, "m"));
        assertThrows(IllegalArgumentException.class, () -> new Diagnostic(Severity.ERROR, "E-X", null, 1, 0, "m"));
    }

    @Test
    void codesFollowTheirSyntax() {
        new Diagnostic(Severity.ERROR, "E-TG-SYNC-ALONE", null, 0, 0, "m");
        new Diagnostic(Severity.WARNING, "W-I", null, 0, 0, "m");
        for (String bad : new String[] {"", "E", "E-", "X-TG", "E-tg", "E--TG", "E-TG-", "E-TG\n"}) {
            assertThrows(IllegalArgumentException.class, () -> new Diagnostic(Severity.ERROR, bad, null, 0, 0, "m"),
                    bad);
        }
    }

    @Test
    void nullComponentsAreRefusedByNameInParameterOrder() {
        assertEquals("severity",
                assertThrows(NullPointerException.class, () -> new Diagnostic(null, null, null, 0, 0, null))
                        .getMessage());
        assertEquals("code",
                assertThrows(NullPointerException.class, () -> new Diagnostic(Severity.ERROR, null, null, 0, 0, null))
                        .getMessage());
        assertEquals("message",
                assertThrows(NullPointerException.class, () -> new Diagnostic(Severity.ERROR, "E-X", null, 0, 0, null))
                        .getMessage());
    }
}
