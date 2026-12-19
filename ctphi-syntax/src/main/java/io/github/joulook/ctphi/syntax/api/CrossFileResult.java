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
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;

/**
 * What the step across all inputs found for each check of the property file, in file order: the
 * model declaration the check resolves to, and whether an error names the check or a token
 * inside it, from parsing to this step (by each diagnostic's own severity, so a warning does not
 * count).
 *
 * <p>The result holds 144 accounted bytes for its object, its reservation and the headers of its
 * arrays, and 9 per check; its holder closes it. It does not own the
 * declarations it names.
 */
public final class CrossFileResult implements Accounted {

    private final ModelDeclaration[] models;
    private final boolean[] errors;
    private final Reservation storage;

    /**
     * Creates the result, which takes over the arrays and their reservation.
     *
     * @param models per check, its model or null
     * @param errors per check, whether it has an error
     * @param storage the reservation of the arrays
     */
    CrossFileResult(ModelDeclaration[] models, boolean[] errors, Reservation storage) {
        this.models = models;
        this.errors = errors;
        this.storage = storage;
    }

    /**
     * Returns the number of checks.
     *
     * @return the number of checks of the property file
     */
    public int checkCount() {
        return models.length;
    }

    /**
     * Returns the model a check resolves to: the earliest declaration of the name after its
     * {@code on}, or the only model given when it has none.
     *
     * @param check the number of the check, in file order from 0
     * @return the declaration, or null if the check's model does not resolve
     * @throws IndexOutOfBoundsException if there is no such check
     */
    public ModelDeclaration model(int check) {
        return models[check];
    }

    /**
     * Returns whether an error names the check or a token inside it.
     *
     * @param check the number of the check, in file order from 0
     * @return whether the check has an error
     * @throws IndexOutOfBoundsException if there is no such check
     */
    public boolean hasError(int check) {
        return errors[check];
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
