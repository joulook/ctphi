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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.UnavailableDeclaration;
import io.github.joulook.ctphi.syntax.internal.AvailabilityRules;
import java.util.Optional;

/**
 * Whether a build can evaluate a check: the last step of reading, run on checks that are free of
 * errors after the step across all inputs ({@code E-FEATURE-UNAVAILABLE}). The caller chooses the
 * checks: {@code check} judges the selected ones, {@code replay} those for which it replays a
 * certificate.
 *
 * <p>The judgement uses a capability level. Each command has its own: {@link #LEVEL} for {@code check},
 * at which this build evaluates no checks, and {@link #REPLAY_LEVEL} for {@code replay}. Tests can
 * supply other levels to exercise feature refusals.
 */
public final class Availability {

    /** The capability level of this build for {@code check}. */
    public static final int LEVEL = 4;

    /** The capability threshold for checks on a dtg with {@code sd} members and raw clauses. */
    public static final int DTG_CHECKS = AvailabilityRules.DTG_CHECKS;

    /** The capability level of this build for the checks whose certificates {@code replay} replays. */
    public static final int REPLAY_LEVEL = DTG_CHECKS;

    private Availability() {
    }

    /**
     * Returns the refusal of the first feature of a check, by the position of its first token,
     * that a build of the given level does not evaluate.
     *
     * @param check the check, free of errors
     * @param model the model the check resolves to, a declaration this build reads
     * @param level the capability level of the build; {@link #LEVEL} or {@link #REPLAY_LEVEL} for this
     *     build, other levels for tests
     * @param budget counts the work, one unit per option and node of the check, and polls on entry
     * @return the diagnostic, at that token, or empty if the build evaluates every feature
     * @throws NullPointerException if {@code check}, {@code model} or {@code budget} is null
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline of the budget has passed
     * @throws IllegalArgumentException if {@code model} is an unavailable declaration, or
     *     {@code level} is not positive
     */
    public static Optional<Diagnostic> firstUnavailable(CheckDeclaration check, ModelDeclaration model, int level,
            Budget budget) {
        if (check == null) {
            throw new NullPointerException("check");
        }
        if (model == null) {
            throw new NullPointerException("model");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (model instanceof UnavailableDeclaration) {
            throw new IllegalArgumentException("the model is not read by this build");
        }
        if (level <= 0) {
            throw new IllegalArgumentException("not a level: " + level);
        }
        return Optional.ofNullable(AvailabilityRules.firstUnavailable(check.file(), check.check(), model, level,
                budget.meter()));
    }
}
