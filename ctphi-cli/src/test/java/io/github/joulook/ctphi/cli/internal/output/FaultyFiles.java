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
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * File operations of the default file system that fail at chosen points, for tests of the
 * publication's failure paths. A failing write delivers no byte of the failing call. A failure is
 * an {@link IOException}, or, after {@link #asErrors()}, an {@link InternalError}, or, after
 * {@link #asUnreadableErrors()}, an {@link UnreadableError}, whose message cannot be read.
 */
final class FaultyFiles implements FileOps {

    /** The points at which an operation can fail. */
    enum Fault {
        /** Creating the temporary file. */
        CREATE,
        /** Removing the existing destination, after the temporary file was created. */
        DELETE_DESTINATION,
        /** The write that would take the file past {@link #writeLimit} bytes. */
        WRITE,
        /** Forcing the file to storage. */
        FORCE,
        /** Closing the file. */
        CLOSE,
        /** The atomic move. */
        MOVE,
        /** Deleting the temporary file during cleanup. */
        DELETE_TEMPORARY
    }

    private final Set<Fault> faults;
    private final long writeLimit;
    private Runnable beforeForce = () -> { };
    private int collisions;
    private boolean errors;
    private boolean unreadable;
    private boolean errorAfterCreation;
    private final List<Path> creations = new ArrayList<>();

    /**
     * Creates operations failing at {@code faults}.
     *
     * @param writeLimit the bytes written before a {@link Fault#WRITE} failure
     * @param faults the failing points
     */
    FaultyFiles(long writeLimit, Fault... faults) {
        this.writeLimit = writeLimit;
        this.faults = faults.length == 0 ? EnumSet.noneOf(Fault.class) : EnumSet.of(faults[0], faults);
    }

    /** Runs {@code action} just before the file is forced, inside the commit step. */
    FaultyFiles beforeForce(Runnable action) {
        this.beforeForce = action;
        return this;
    }

    /** Makes the first {@code count} creations fail as if a file of that name existed. */
    FaultyFiles collide(int count) {
        this.collisions = count;
        return this;
    }

    /** Makes every injected failure an {@link InternalError} instead of an {@link IOException}. */
    FaultyFiles asErrors() {
        this.errors = true;
        return this;
    }

    /**
     * Makes each creation create the file and then throw an {@link OutOfMemoryError}, as if the
     * error struck after the file system created the file and before the creation returned.
     */
    FaultyFiles errorAfterCreation() {
        this.errorAfterCreation = true;
        return this;
    }

    /** An error whose {@link #getMessage()} itself fails. */
    static final class UnreadableError extends Error {

        private static final long serialVersionUID = 1L;

        @Override
        public String getMessage() {
            throw new IllegalStateException("injected: the message cannot be read");
        }
    }

    /** Makes every injected failure an {@link UnreadableError}. */
    FaultyFiles asUnreadableErrors() {
        this.unreadable = true;
        return this;
    }

    /**
     * Returns {@code failure}, or throws an {@link UnreadableError}, or an {@link InternalError}
     * whose message is the failure's reason without a path, instead.
     */
    private IOException fail(IOException failure) {
        if (unreadable) {
            throw new UnreadableError();
        }
        if (errors) {
            throw new InternalError(failure instanceof FileSystemException named && named.getReason() != null
                    ? named.getReason() : failure.getMessage());
        }
        return failure;
    }

    /** Returns every path whose creation was attempted, in order. */
    List<Path> creations() {
        return creations;
    }

    @Override
    public WritableFile createNew(Path path) throws IOException {
        creations.add(path);
        if (collisions > 0) {
            collisions--;
            throw new FileAlreadyExistsException(path.toString());
        }
        if (faults.contains(Fault.CREATE)) {
            throw fail(new AccessDeniedException(path.toString(), null, "injected: read-only directory"));
        }
        WritableFile file = SYSTEM.createNew(path);
        if (errorAfterCreation) {
            file.close();
            throw new OutOfMemoryError("injected: after the creation");
        }
        return new WritableFile() {
            private long written;

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                if (faults.contains(Fault.WRITE) && written + length > writeLimit) {
                    throw fail(new IOException("injected: no space left on device"));
                }
                written += length;
                file.write(bytes, offset, length);
            }

            @Override
            public void force() throws IOException {
                beforeForce.run();
                if (faults.contains(Fault.FORCE)) {
                    throw fail(new IOException("injected: force failed"));
                }
                file.force();
            }

            @Override
            public void close() throws IOException {
                file.close();
                if (faults.contains(Fault.CLOSE)) {
                    throw fail(new IOException("injected: close failed"));
                }
            }
        };
    }

    @Override
    public void delete(Path path) throws IOException {
        Fault fault = creations.contains(path) ? Fault.DELETE_TEMPORARY : Fault.DELETE_DESTINATION;
        if (faults.contains(fault)) {
            throw fail(new AccessDeniedException(path.toString(), null, "injected: deletion refused"));
        }
        SYSTEM.delete(path);
    }

    @Override
    public void moveAtomically(Path source, Path target) throws IOException {
        if (faults.contains(Fault.MOVE)) {
            throw fail(new AtomicMoveNotSupportedException(source.toString(), target.toString(), "injected"));
        }
        SYSTEM.moveAtomically(source, target);
    }
}
