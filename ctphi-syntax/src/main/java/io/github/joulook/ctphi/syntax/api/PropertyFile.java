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

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.List;

/**
 * What the reading of one property file gives: its checks in file order. Its diagnostics went to
 * the sink of the read.
 *
 * <p>If the file has a syntax error, a number with more than 1000 digits or an encoding error, it
 * was not parsed and has no check. Otherwise it has every check of the file, each with its syntax
 * tree and whether it has an error of its own.
 *
 * <p>The result holds the accounted memory of its checks and of their list; its holder closes it,
 * which closes the checks.
 */
public final class PropertyFile implements Accounted {

    private final String file;
    private final boolean parsed;
    private final List<CheckDeclaration> checks;
    private final Reservation storage;
    private final String sha256;

    /**
     * Creates the result, which takes over the checks and the reservation.
     *
     * @param file the path of the file, as given on the command line
     * @param parsed whether the file was parsed without a syntax, number or encoding error
     * @param checks the checks, in file order
     * @param storage the reservation that accounts the result and the list of checks
     * @param sha256 the digest of all bytes of the file
     */
    PropertyFile(String file, boolean parsed, List<CheckDeclaration> checks, Reservation storage,
            String sha256) {
        this.sha256 = sha256;
        this.file = file;
        this.parsed = parsed;
        this.checks = checks;
        this.storage = storage;
    }

    /**
     * Returns the path of the file, as given on the command line.
     *
     * @return the path
     */
    public String file() {
        return file;
    }

    /**
     * Tells whether the file was parsed without a syntax, number or encoding error.
     *
     * @return whether it was parsed
     */
    public boolean parsed() {
        return parsed;
    }

    /**
     * Returns the checks, in file order, a name declared twice included.
     *
     * @return the checks, empty if the file was not parsed
     */
    public List<CheckDeclaration> checks() {
        return checks;
    }

    /**
     * Returns the SHA-256 digest of all bytes of the file, which the reader read to the end also
     * when the parsing ended early.
     *
     * @return 64 lower-case hexadecimal digits
     */
    public String sha256() {
        return sha256;
    }

    @Override
    public long accountedBytes() {
        long bytes = storage.accountedBytes();
        for (CheckDeclaration check : checks) {
            bytes += check.accountedBytes();
        }
        return bytes;
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    /** Closes the checks and gives back the accounting of the result and their list. */
    @Override
    public void close() {
        for (CheckDeclaration check : checks) {
            check.close();
        }
        storage.close();
    }
}
