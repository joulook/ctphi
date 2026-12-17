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

import java.io.IOException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests the file operations of the default file system. */
class SystemFileOpsTest {

    /**
     * The move replaces an existing target in one step, as a rename does; a plain move, which is not
     * atomic, would refuse an existing target.
     */
    @Test
    void moveReplacesAnExistingTargetInOneStep(@TempDir Path dir) throws IOException {
        Path source = dir.resolve(".r.json.tmp");
        FileOps.WritableFile file = FileOps.SYSTEM.createNew(source);
        byte[] report = "new report\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        file.write(report, 0, report.length);
        file.force();
        file.close();
        Path target = Files.writeString(dir.resolve("r.json"), "old report\n");
        FileOps.SYSTEM.moveAtomically(source, target);
        assertEquals("new report\n", Files.readString(target));
        assertFalse(Files.exists(source));
    }

    /** The move asks for an atomic move and for nothing else, such as a replacement by copying. */
    @Test
    void moveAsksForAnAtomicMoveOnly(@TempDir Path dir) throws IOException {
        List<List<CopyOption>> calls = new ArrayList<>();
        Path source = dir.resolve(".r.json.tmp");
        Path target = dir.resolve("r.json");
        new SystemFileOps((from, to, options) -> {
            assertEquals(List.of(source, target), List.of(from, to));
            calls.add(List.of(options));
        }).moveAtomically(source, target);
        assertEquals(List.of(List.of(StandardCopyOption.ATOMIC_MOVE)), calls);
        assertEquals("mover", assertThrows(NullPointerException.class, () -> new SystemFileOps(null)).getMessage());
    }
}
