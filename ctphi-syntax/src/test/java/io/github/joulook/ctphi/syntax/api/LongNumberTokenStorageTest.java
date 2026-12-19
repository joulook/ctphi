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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the token storage that a reader holds while it reads a number of a million digits: the
 * buffer grows by doubling from 64 characters to 1024, holding the old and the new buffer only
 * during a growth (512 and 1024 characters, 3072 accounted bytes, at the last one), and then stays
 * at 1024 characters (2048 bytes) while the remaining digits are counted, until the read ends with
 * nothing accounted.
 *
 * <p>The tokenizer's part of the budget's total is told apart from the rest of the reader's
 * storage at a known checkpoint: the first growth of the number's buffer, made while the buffer
 * holds its first 64 characters (128 bytes) and nothing else of the reader changes, since the
 * number is being scanned.
 */
class LongNumberTokenStorageTest {

    private static final String MILLION = "9".repeat(1_000_000);
    private static final String SITE = "Tokenizer.append";

    @TempDir
    Path directory;

    private interface Read {
        Accounted read(Path path, Budget budget, List<Diagnostic> found) throws IOException;
    }

    private static final Read MODEL = (path, budget, found) -> ModelReader.readCtm(path, budget, found::add);
    private static final Read PROPERTY = (path, budget, found) -> PropertyReader.readCtp(path, budget, found::add);

    private void check(String name, String text, Read read, String code) throws IOException {
        Path path = directory.resolve(name);
        Files.write(path, text.getBytes(StandardCharsets.US_ASCII));

        // The growths of the number's buffer, with what was held at each.
        MemoryFaults recording = MemoryFaults.recording();
        List<Diagnostic> found = new ArrayList<>();
        read.read(path, recording.budget(), found).close();
        assertEquals(1, found.size());
        assertEquals(code, found.get(0).code());
        assertEquals(0, recording.budget().accountedMemory());
        List<MemoryFaults.Request> growths = recording.requests().stream()
                .filter(request -> request.site().equals(SITE)).toList();
        assertEquals(List.of(256L, 512L, 1024L, 2048L), growths.stream().map(MemoryFaults.Request::bytes).toList(),
                "the buffer doubles from 64 to 1024 characters and no further");
        long others = recording.accountedBefore(growths.get(0)) - 128;
        long[] held = {128, 256, 512, 1024};
        for (int i = 0; i < growths.size(); i++) {
            MemoryFaults.Request growth = growths.get(i);
            assertEquals(others + held[i], recording.accountedBefore(growth), "the old buffer is held at growth " + i);
        }
        MemoryFaults.Request last = growths.get(growths.size() - 1);
        assertEquals(others + 3072, recording.accountedBefore(last) + last.bytes(), "both buffers at the last growth");

        // The total at every poll of the budget while the digits are read.
        List<Long> samples = new ArrayList<>();
        Budget[] holder = new Budget[1];
        holder[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            if (holder[0] != null) {
                samples.add(holder[0].accountedMemory());
            }
            return 0;
        });
        found.clear();
        read.read(path, holder[0], found).close();
        assertEquals(0, holder[0].accountedMemory(), "nothing stays after the read");
        long steady = others + 2048;
        int first = samples.indexOf(steady);
        int end = samples.lastIndexOf(steady);
        assertTrue(first >= 0, "a poll sees the full buffer: " + others + " " + samples);
        // Each filling of the 64 KiB input buffer polls: every such poll after the last growth sees the
        // buffer unchanged while the remaining digits are counted.
        assertTrue(end - first + 1 >= MILLION.length() / (64 * 1024) - 1, "polls at the full buffer: "
                + (end - first + 1));
        for (int i = first; i <= end; i++) {
            assertEquals(steady, samples.get(i), "the buffer is unchanged at poll " + i);
        }
        for (long sample : samples) {
            assertTrue(sample <= steady, "no poll sees more than the full buffer: " + sample);
        }
    }

    @Test
    void aModelNumberOfAMillionDigitsHoldsAtMost1024CharactersBetweenGrowths() throws IOException {
        check("m.ctm", "dtg M { events a; state q; edge q -> q [1, " + MILLION + "]; init q; }", MODEL,
                "E-CTM-NUMBER");
    }

    @Test
    void aPropertyNumberOfAMillionDigitsHoldsAtMost1024CharactersBetweenGrowths() throws IOException {
        check("p.ctp", "check C { sd(a,b,0," + MILLION + "); }", PROPERTY, "E-CTP-NUMBER");
    }
}
