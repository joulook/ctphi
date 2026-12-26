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

import io.github.joulook.ctphi.core.api.Position;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Tests that the longest message about a component file is as long as the parts it is made of allow. */
class TgMessageLengthTest {

    @Test
    void theLongestMessageNamesFiveLocationsOfAThousandDigits() {
        String component = new String(Character.toChars(0x1F600)).repeat(33);
        String[] locations = new String[Messages.LIST_LIMIT];
        Arrays.fill(locations, "9".repeat(1000));
        Position last = new Position(Long.MAX_VALUE, Long.MAX_VALUE);
        // 32 characters of two units each and the dots, five numbers with their separators, the fixed
        // texts, the number of the others, and the position when it fits no int.
        assertEquals(5237, last.error(TgMessages.INIT, "f", TgMessages.severalInitial(component, locations,
                Long.MAX_VALUE)).message().length());
        assertEquals(5219, last.error(TgMessages.INIT, "f", TgMessages.severalInitial(component, locations, 1))
                .message().length());
    }
}
