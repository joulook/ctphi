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

import io.github.joulook.ctphi.cli.internal.Diagnostics;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Publishes one output file atomically: the bytes go to a temporary file in the destination's
 * directory, which is then forced, closed and moved onto the destination in one atomic step. A
 * reader of the destination sees either no file or the complete file. Visibility is what the move
 * gives; nothing is promised about durability after an operating-system crash, and the directory
 * is not forced.
 *
 * <p>The temporary file is named {@code .<name>.ctphi-<pid>-<random>.tmp} after the first
 * {@value #NAME_CODE_POINTS} code points of the destination's name, the process id and 16 random
 * hexadecimal digits, so that its name stays short whatever the destination's length; it is
 * created only if no file of that name exists. If one exists, as a file left by an earlier run
 * may, new random digits are drawn, for at most {@value #ATTEMPTS} names in all. A run owns its
 * destination and its temporary file for its whole duration; concurrent runs on one destination are
 * not supported.
 *
 * <p>A publisher is used once, by one thread: {@link #prepare}, which creates the temporary file,
 * then {@link #removeExisting()}, then writes to {@link #stream()}, then either {@link #complete()}
 * or {@link #abort()}; {@link #abort()} may follow any step after {@link #prepare}. A creation
 * that the file system reports as failed creates nothing and leaves an existing destination
 * unchanged. A creation that fails otherwise, by an exception or error thrown while the file may
 * already exist, also leaves the destination unchanged: the file of the candidate name is then
 * closed, if the creation returned it, and deleted, or named as left when it cannot be deleted,
 * before the failure is reported. A failed
 * removal leaves the existing destination in place, and the abort deletes the temporary file.
 */
public final class Publisher implements Delivery {

    /** The number of temporary names tried before the preparation fails. */
    static final int ATTEMPTS = 8;

    /** The number of code points of the destination's name that the temporary name keeps at most. */
    static final int NAME_CODE_POINTS = 32;

    private final FileOps files;
    private final Path destination;
    private final Path temporary;
    private final FileOps.WritableFile file;
    private boolean closed;
    private boolean moved;

    private Publisher(FileOps files, Path destination, Path temporary, FileOps.WritableFile file) {
        this.files = files;
        this.destination = destination;
        this.temporary = temporary;
        this.file = file;
    }

    /**
     * Prepares the publication of {@code destination} by creating the temporary file next to it. The
     * caller has checked that the destination is not a directory.
     *
     * @param destination the file to publish
     * @param files the file operations
     * @return the publisher, with its temporary file open
     * @throws NullPointerException if {@code destination} or {@code files} is null
     * @throws OutputFailure if the file system reports that the temporary file cannot be created;
     *     nothing was then created, and the destination is unchanged
     * @throws UnconfirmedCreation if the creation fails by any other exception or error, or the
     *     publisher cannot be made after it; the file of the candidate name was then closed, if the
     *     creation returned it, and deleted, unless the exception lists it as left, and the
     *     destination is unchanged
     */
    public static Publisher prepare(Path destination, FileOps files) throws OutputFailure {
        return prepare(destination, files, Publisher::new);
    }

    /**
     * The step after the creation of the temporary file: makes the publisher that owns it. The
     * production step is the constructor; a test may give a step that fails, to reach the cleanup
     * of a file the creation returned.
     */
    @FunctionalInterface
    interface Assembly {

        /**
         * Makes the publisher.
         *
         * @param files the file operations
         * @param destination the absolute destination
         * @param temporary the absolute temporary file
         * @param file the open temporary file
         * @return the publisher
         */
        Publisher assemble(FileOps files, Path destination, Path temporary, FileOps.WritableFile file);
    }

    /**
     * Does what {@link #prepare(Path, FileOps)} does, with {@code assembly} as the step after the
     * creation of the temporary file.
     *
     * @param destination the file to publish
     * @param files the file operations
     * @param assembly the step that makes the publisher
     * @return the publisher, with its temporary file open
     * @throws NullPointerException if an argument is null
     * @throws OutputFailure as for {@link #prepare(Path, FileOps)}
     * @throws UnconfirmedCreation as for {@link #prepare(Path, FileOps)}, also when
     *     {@code assembly} fails
     */
    static Publisher prepare(Path destination, FileOps files, Assembly assembly) throws OutputFailure {
        if (destination == null) {
            throw new NullPointerException("destination");
        }
        if (files == null) {
            throw new NullPointerException("files");
        }
        if (assembly == null) {
            throw new NullPointerException("assembly");
        }
        Path absolute = destination.toAbsolutePath();
        String name = absolute.getFileName().toString();
        if (name.codePointCount(0, name.length()) > NAME_CODE_POINTS) {
            name = name.substring(0, name.offsetByCodePoints(0, NAME_CODE_POINTS));
        }
        String prefix = "." + name + ".ctphi-" + ProcessHandle.current().pid() + "-";
        for (int attempt = 1; ; attempt++) {
            Path temporary = absolute.resolveSibling(prefix
                    + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong()) + ".tmp");
            FileOps.WritableFile created = null;
            try {
                created = files.createNew(temporary);
                return assembly.assemble(files, absolute, temporary, created);
            } catch (FileAlreadyExistsException e) {
                if (attempt == ATTEMPTS) {
                    throw new OutputFailure("I/O error: cannot create a temporary file next to " + quote(destination)
                            + ": " + ATTEMPTS + " names were taken", e);
                }
            } catch (IOException e) {
                throw new OutputFailure("I/O error: cannot create the temporary file " + quote(temporary) + ": "
                        + detail(e), e);
            } catch (Throwable e) {
                List<String> cleanup = new ArrayList<>();
                if (created != null) {
                    try {
                        created.close();
                    } catch (Throwable closeFailure) {
                        cleanup.add("cleanup failed: cannot close the temporary file " + quote(temporary) + ": "
                                + Diagnostics.quotePath(Diagnostics.reasonOf(closeFailure)));
                    }
                }
                try {
                    files.delete(temporary);
                } catch (NoSuchFileException gone) {
                    // Nothing was created.
                } catch (Throwable left) {
                    cleanup.add("cleanup failed: left " + quote(temporary));
                }
                throw new UnconfirmedCreation(e, cleanup);
            }
        }
    }

    /**
     * A creation of the temporary file that failed by an exception or error other than an I/O
     * failure, after which the file of the candidate name was closed, if the creation returned it,
     * and deleted, if it could be.
     */
    public static final class UnconfirmedCreation extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /** The cleanup messages; not kept when the exception is serialized. */
        private final transient List<String> cleanup;

        private UnconfirmedCreation(Throwable failure, List<String> cleanup) {
            super("the creation of the temporary file failed", failure, false, false);
            this.cleanup = List.copyOf(cleanup);
        }

        /**
         * Returns the message for each failed cleanup step.
         *
         * @return {@code cleanup failed: cannot close the temporary file '<path>': '<detail>'} when
         *     a file the creation returned could not be closed, then {@code cleanup failed: left
         *     '<path>'} when the file of the candidate name could not be deleted
         */
        public List<String> cleanup() {
            return cleanup;
        }
    }

    /**
     * Removes the file at the destination, if there is one, so that no earlier report remains
     * while this run writes its own. Called once, after {@link #prepare}.
     *
     * @throws OutputFailure if the file cannot be removed; it then stays, and the caller aborts
     */
    public void removeExisting() throws OutputFailure {
        try {
            files.delete(destination);
        } catch (NoSuchFileException e) {
            // Nothing to remove.
        } catch (IOException e) {
            throw new OutputFailure("I/O error: cannot remove the existing output file " + quote(destination)
                    + ", which is not this run's: " + detail(e), e);
        }
    }

    /**
     * Returns the temporary file.
     *
     * @return its absolute path
     */
    public Path temporary() {
        return temporary;
    }

    @Override
    public OutputStream stream() {
        return new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                file.write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                file.write(bytes, offset, length);
            }
        };
    }

    /**
     * Forces and closes the temporary file, then moves it onto the destination atomically.
     *
     * @throws IOException if a step fails; nothing is then published
     */
    @Override
    public void complete() throws IOException {
        file.force();
        closed = true;
        file.close();
        files.moveAtomically(temporary, destination);
        moved = true;
    }

    /**
     * Closes and deletes the temporary file unless it was published, each step once; a failed close
     * does not prevent the deletion. A step fails by any exception or error, and the failure is
     * reported, never thrown. Both steps are made before any message is composed, and the detail
     * of a failure is its reason, read through {@link Diagnostics#reasonOf}, so that a failure whose
     * message cannot be read neither skips the deletion nor hides the file that was left.
     *
     * @return a message for each failed step: {@code cleanup failed: cannot close the temporary file
     *     '<path>': '<detail>'} for a failed close, and {@code cleanup failed: left '<path>'} when the
     *     file could not be deleted
     */
    @Override
    public List<String> abort() {
        List<String> failures = new ArrayList<>();
        if (moved) {
            return failures;
        }
        Throwable closeFailure = null;
        if (!closed) {
            closed = true;
            try {
                file.close();
            } catch (Throwable e) {
                closeFailure = e;
            }
        }
        boolean left = false;
        try {
            files.delete(temporary);
        } catch (NoSuchFileException e) {
            // Already gone.
        } catch (Throwable e) {
            left = true;
        }
        if (closeFailure != null) {
            failures.add("cleanup failed: cannot close the temporary file " + quote(temporary) + ": "
                    + Diagnostics.quotePath(Diagnostics.reasonOf(closeFailure)));
        }
        if (left) {
            failures.add("cleanup failed: left " + quote(temporary));
        }
        return failures;
    }

    @Override
    public boolean isFile() {
        return true;
    }

    private static String quote(Path path) {
        return Diagnostics.quotePath(path.toString());
    }

    /** The reason of a failure about a file this class already names, quoted. */
    private static String detail(IOException e) {
        return Diagnostics.quotePath(Diagnostics.reasonOf(e));
    }
}
