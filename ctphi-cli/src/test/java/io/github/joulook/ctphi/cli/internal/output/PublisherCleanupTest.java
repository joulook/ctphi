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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the cleanup when the temporary file was created and returned, and the step that makes the
 * publisher then fails: the returned file is closed before it is deleted, each once, the
 * destination stays as it was, and the failure is kept as the cause.
 */
class PublisherCleanupTest {

    @TempDir
    Path dir;

    /** File operations of the default file system that record each call and may fail a close or a deletion. */
    private static final class RecordingFiles implements FileOps {

        private final boolean failClose;
        private final boolean failDelete;
        private final List<String> calls = new ArrayList<>();

        RecordingFiles(boolean failClose, boolean failDelete) {
            this.failClose = failClose;
            this.failDelete = failDelete;
        }

        @Override
        public WritableFile createNew(Path path) throws IOException {
            calls.add("create " + path.getFileName());
            WritableFile file = SYSTEM.createNew(path);
            return new WritableFile() {
                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    file.write(bytes, offset, length);
                }

                @Override
                public void force() throws IOException {
                    file.force();
                }

                @Override
                public void close() throws IOException {
                    calls.add("close " + path.getFileName());
                    file.close();
                    if (failClose) {
                        throw new IOException("injected: close failed");
                    }
                }
            };
        }

        @Override
        public void delete(Path path) throws IOException {
            calls.add("delete " + path.getFileName());
            if (failDelete) {
                throw new AccessDeniedException(path.toString(), null, "injected: deletion refused");
            }
            SYSTEM.delete(path);
        }

        @Override
        public void moveAtomically(Path source, Path target) throws IOException {
            calls.add("move " + source.getFileName());
            SYSTEM.moveAtomically(source, target);
        }
    }

    /** The failure of the step after the creation. */
    private static final class AssemblyFailure extends RuntimeException {

        private static final long serialVersionUID = 1L;

        AssemblyFailure() {
            super("injected: the publisher could not be made");
        }
    }

    private Publisher.UnconfirmedCreation prepareFailingAfterCreation(Path output, RecordingFiles files,
            AssemblyFailure failure) {
        return assertThrows(Publisher.UnconfirmedCreation.class, () -> Publisher.prepare(output, files,
                (ops, destination, temporary, file) -> {
                    throw failure;
                }));
    }

    private List<Path> list() throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.sorted().toList();
        }
    }

    @Test
    void returnedFileIsClosedThenDeleted() throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        RecordingFiles files = new RecordingFiles(false, false);
        AssemblyFailure failure = new AssemblyFailure();
        Publisher.UnconfirmedCreation thrown = prepareFailingAfterCreation(output, files, failure);
        assertSame(failure, thrown.getCause());
        assertEquals(List.of(), thrown.cleanup());
        String name = files.calls.get(0).substring("create ".length());
        assertEquals(List.of("create " + name, "close " + name, "delete " + name), files.calls);
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(output), list());
    }

    @Test
    void failedCloseIsReportedAndTheDeletionStillMade() throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        RecordingFiles files = new RecordingFiles(true, false);
        AssemblyFailure failure = new AssemblyFailure();
        Publisher.UnconfirmedCreation thrown = prepareFailingAfterCreation(output, files, failure);
        assertSame(failure, thrown.getCause());
        String name = files.calls.get(0).substring("create ".length());
        assertEquals(List.of("create " + name, "close " + name, "delete " + name), files.calls);
        assertEquals(List.of("cleanup failed: cannot close the temporary file '" + dir.resolve(name)
                + "': 'injected: close failed'"), thrown.cleanup());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(output), list());
    }

    @Test
    void failedDeletionNamesTheFileLeft() throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        RecordingFiles files = new RecordingFiles(false, true);
        AssemblyFailure failure = new AssemblyFailure();
        Publisher.UnconfirmedCreation thrown = prepareFailingAfterCreation(output, files, failure);
        assertSame(failure, thrown.getCause());
        String name = files.calls.get(0).substring("create ".length());
        assertEquals(List.of("create " + name, "close " + name, "delete " + name), files.calls);
        assertEquals(List.of("cleanup failed: left '" + dir.resolve(name) + "'"), thrown.cleanup());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(dir.resolve(name), output), list());
    }

    @Test
    void failedCloseAndDeletionAreBothReportedInOrder() throws IOException {
        Path output = Files.writeString(dir.resolve("r.json"), "an old report");
        RecordingFiles files = new RecordingFiles(true, true);
        AssemblyFailure failure = new AssemblyFailure();
        Publisher.UnconfirmedCreation thrown = prepareFailingAfterCreation(output, files, failure);
        assertSame(failure, thrown.getCause());
        String name = files.calls.get(0).substring("create ".length());
        assertEquals(List.of("create " + name, "close " + name, "delete " + name), files.calls);
        assertEquals(List.of("cleanup failed: cannot close the temporary file '" + dir.resolve(name)
                + "': 'injected: close failed'", "cleanup failed: left '" + dir.resolve(name) + "'"),
                thrown.cleanup());
        assertEquals("an old report", Files.readString(output));
        assertEquals(List.of(dir.resolve(name), output), list());
    }

    @Test
    void preparationRefusesNullArgumentsByName() {
        Path output = dir.resolve("r.json");
        Publisher.Assembly assembly = (ops, destination, temporary, file) -> {
            throw new AssemblyFailure();
        };
        assertEquals("destination", assertThrows(NullPointerException.class,
                () -> Publisher.prepare(null, FileOps.SYSTEM, assembly)).getMessage());
        assertEquals("files", assertThrows(NullPointerException.class,
                () -> Publisher.prepare(output, null, assembly)).getMessage());
        assertEquals("assembly", assertThrows(NullPointerException.class,
                () -> Publisher.prepare(output, FileOps.SYSTEM, null)).getMessage());
    }
}
