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
 * The resource limit or interrupt that ended a run's running phase outside every check or replay:
 * while the inputs were read, while the model was built, at the start of a check or replay, between
 * two, or after the last. A limit or interrupt inside a check or replay is stated by that check's
 * or replay's record instead: a states or memory limit ends only that one and the run goes on; a
 * time limit or an interrupt ends the run, and the records after it state its status and limit.
 *
 * @param status {@link OperationalStatus#LIMIT} or {@link OperationalStatus#INTERRUPTED}
 * @param limit the kind of limit for {@link OperationalStatus#LIMIT}; {@code null} for
 *     {@link OperationalStatus#INTERRUPTED}
 */
public record RunStop(OperationalStatus status, LimitExceeded.Kind limit) {

    /**
     * Checks the components.
     *
     * @param status {@link OperationalStatus#LIMIT} or {@link OperationalStatus#INTERRUPTED}
     * @param limit the kind of limit for {@link OperationalStatus#LIMIT}; {@code null} for {@link
     *     OperationalStatus#INTERRUPTED}
     * @throws NullPointerException if {@code status} is null
     * @throws IllegalArgumentException if {@code limit} is null for a limit or given for an interrupt
     */
    public RunStop {
        Args.nonNull(status, "status");
        UnevaluatedCheck.requireLimitKind(status, limit);
    }
}
