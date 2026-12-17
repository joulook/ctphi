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
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** The file operations of the default file system, through {@link Files} and {@link FileChannel}. */
final class SystemFileOps implements FileOps {

    /** A file open for writing through a channel. */
    private static final class ChannelFile implements WritableFile {

        private final FileChannel channel;

        ChannelFile(FileChannel channel) {
            this.channel = channel;
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            ByteBuffer buffer = ByteBuffer.wrap(bytes, offset, length);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
        }

        @Override
        public void force() throws IOException {
            channel.force(true);
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }

    /** Moves a file with the given options, as {@link Files#move} does. */
    @FunctionalInterface
    interface Mover {

        /**
         * Moves {@code source} to {@code target}.
         *
         * @param source the file to move
         * @param target its new name
         * @param options how to move it
         * @throws IOException if the move fails
         */
        void move(Path source, Path target, CopyOption... options) throws IOException;
    }

    private final Mover mover;

    /** Creates the operations of {@link FileOps#SYSTEM}, which move through {@link Files#move}. */
    SystemFileOps() {
        this(Files::move);
    }

    /**
     * Creates the operations with another way to move a file, by which a test sees the options.
     *
     * @param mover how files are moved
     * @throws NullPointerException if {@code mover} is null
     */
    SystemFileOps(Mover mover) {
        if (mover == null) {
            throw new NullPointerException("mover");
        }
        this.mover = mover;
    }

    @Override
    public WritableFile createNew(Path path) throws IOException {
        return new ChannelFile(FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
    }

    @Override
    public void delete(Path path) throws IOException {
        Files.delete(path);
    }

    @Override
    public void moveAtomically(Path source, Path target) throws IOException {
        mover.move(source, target, StandardCopyOption.ATOMIC_MOVE);
    }
}
