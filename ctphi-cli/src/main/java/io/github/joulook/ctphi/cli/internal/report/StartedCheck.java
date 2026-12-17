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
import java.util.List;

/**
 * The record of a selected check whose evaluation started but did not complete. It states the
 * semantics and caveats the check was evaluated under and the measurements made so far, but no
 * verdict, no clause value and no certificate.
 *
 * @param id the check id
 * @param status why the evaluation did not complete
 * @param limit the kind of limit for {@link OperationalStatus#LIMIT}; {@code null} for
 *     {@link OperationalStatus#INTERRUPTED}
 * @param semantics the semantics of the check
 * @param caveats the caveats of the check, each identifier once
 * @param stats the measurements made before the evaluation ended
 */
public record StartedCheck(String id, OperationalStatus status, LimitExceeded.Kind limit, Semantics semantics,
        List<Caveat> caveats, Stats stats) implements CheckRecord {

    /**
     * Checks the components and copies the list.
     *
     * @param id the check id
     * @param status why the evaluation did not complete
     * @param limit the kind of limit for {@link OperationalStatus#LIMIT}; {@code null} for {@link
     *     OperationalStatus#INTERRUPTED}
     * @param semantics the semantics of the check
     * @param caveats the caveats of the check, each identifier once
     * @param stats the measurements made before the evaluation ended
     * @throws NullPointerException if {@code id}, {@code status}, {@code semantics},
     *     {@code caveats}, a caveat or {@code stats} is null
     * @throws IllegalArgumentException if {@code limit} is null for a limit or given for an
     *     interrupt, or a caveat identifier repeats
     */
    public StartedCheck {
        Args.nonNull(id, "id");
        Args.nonNull(status, "status");
        Args.nonNull(semantics, "semantics");
        caveats = Args.copy(caveats, "caveats");
        Args.nonNull(stats, "stats");
        UnevaluatedCheck.requireLimitKind(status, limit);
        Caveat.requireDistinctIds(caveats);
    }
}
