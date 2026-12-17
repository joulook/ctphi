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

import java.io.IOException;
import java.nio.file.Path;

/**
 * The file operations by which output is published. {@link #SYSTEM} uses the default file system;
 * tests substitute operations that fail at chosen points.
 */
public interface FileOps {

    /** The operations of the default file system. */
    FileOps SYSTEM = new SystemFileOps();

    /** A file open for writing. */
    interface WritableFile {

        /**
         * Writes {@code length} bytes of {@code bytes} from {@code offset}.
         *
         * @param bytes the bytes
         * @param offset the first byte
         * @param length the number of bytes
         * @throws IOException if the write fails
         */
        void write(byte[] bytes, int offset, int length) throws IOException;

        /**
         * Forces the written bytes to the storage device.
         *
         * @throws IOException if that fails
         */
        void force() throws IOException;

        /**
         * Closes the file; a second call has no effect.
         *
         * @throws IOException if closing fails
         */
        void close() throws IOException;
    }

    /**
     * Creates and opens a new file; fails if a file of that name exists.
     *
     * @param path the file
     * @return the open file
     * @throws IOException if the file exists or cannot be created
     */
    WritableFile createNew(Path path) throws IOException;

    /**
     * Deletes a file.
     *
     * @param path the file
     * @throws IOException if the file cannot be deleted
     */
    void delete(Path path) throws IOException;

    /**
     * Moves a file to {@code target} in one atomic step, replacing a file there.
     *
     * @param source the file
     * @param target the new name, in the same directory
     * @throws IOException if the move fails or cannot be atomic
     */
    void moveAtomically(Path source, Path target) throws IOException;
}
