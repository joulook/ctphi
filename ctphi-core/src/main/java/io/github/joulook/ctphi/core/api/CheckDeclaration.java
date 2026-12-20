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

/**
 * A check of a property file, read: its syntax tree, the file that holds it, and whether it has
 * an error of its own found while its file was read and checked. A warning is not an error.
 *
 * <p>The tree is accounted with a reservation that the reader made while it read the check and
 * hands over to the declaration; {@link #close} closes it.
 */
public final class CheckDeclaration implements Accounted {

    private final String file;
    private final Check check;
    private final boolean hasError;
    private final Reservation storage;

    /**
     * Creates the declaration, which takes over the reservation: the caller no longer uses or
     * closes it.
     *
     * @param file the path of the file that holds the check, as given on the command line
     * @param check the syntax tree of the check
     * @param hasError whether the check has an error of its own from the reading of its file
     * @param storage the reservation that accounts the tree
     * @throws NullPointerException if an argument is null
     * @throws IllegalStateException if the reservation is closed
     */
    public CheckDeclaration(String file, Check check, boolean hasError, Reservation storage) {
        PropertyArgs.nonNull(file, "file");
        PropertyArgs.nonNull(check, "check");
        PropertyArgs.nonNull(storage, "storage");
        if (storage.isClosed()) {
            throw new IllegalStateException("the reservation is closed");
        }
        this.file = file;
        this.check = check;
        this.hasError = hasError;
        this.storage = storage;
    }

    /**
     * Returns the path of the file that holds the check, as given on the command line.
     *
     * @return the path
     */
    public String file() {
        return file;
    }

    /**
     * Returns the syntax tree of the check.
     *
     * @return the tree
     */
    public Check check() {
        return check;
    }

    /**
     * Tells whether the check has an error of its own from the reading of its file.
     *
     * @return whether it has one
     */
    public boolean hasError() {
        return hasError;
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    @Override
    public void close() {
        storage.close();
    }
}
