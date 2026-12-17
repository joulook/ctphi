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

package io.github.joulook.ctphi.cli.internal.report;

import io.github.joulook.ctphi.core.api.LimitExceeded;

/**
 * The record of a selected check whose evaluation never started, because a resource limit or an
 * interrupt ended the run first. It states no verdict.
 *
 * @param id the check id
 * @param status why the check was not evaluated
 * @param limit the kind of limit for {@link OperationalStatus#LIMIT}; {@code null} for
 *     {@link OperationalStatus#INTERRUPTED}
 */
public record UnevaluatedCheck(String id, OperationalStatus status, LimitExceeded.Kind limit) implements CheckRecord {

    /**
     * Checks the components.
     *
     * @param id the check id
     * @param status why the check was not evaluated
     * @param limit the kind of limit for {@link OperationalStatus#LIMIT}; {@code null} for {@link
     *     OperationalStatus#INTERRUPTED}
     * @throws NullPointerException if {@code id} or {@code status} is null
     * @throws IllegalArgumentException if {@code limit} is null for a limit or given for an interrupt
     */
    public UnevaluatedCheck {
        Args.nonNull(id, "id");
        Args.nonNull(status, "status");
        requireLimitKind(status, limit);
    }

    /**
     * Checks that a limit kind is given exactly for {@link OperationalStatus#LIMIT}.
     *
     * @param status the status
     * @param limit the kind, or null
     * @throws IllegalArgumentException if not
     */
    static void requireLimitKind(OperationalStatus status, LimitExceeded.Kind limit) {
        if ((limit != null) != (status == OperationalStatus.LIMIT)) {
            throw new IllegalArgumentException("a limit kind is given for a limit and only for it");
        }
    }
}
