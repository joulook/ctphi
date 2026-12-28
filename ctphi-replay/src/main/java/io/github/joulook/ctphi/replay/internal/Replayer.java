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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.Optional;

/** Replays a certificate: first its path, then the conditions of its witness kind. */
public final class Replayer {

    private Replayer() {
    }

    /**
     * Replays a certificate. Everything reserved is given back before the method returns or throws.
     *
     * @param model the model
     * @param constraint the constraint of the check
     * @param certificate the certificate
     * @param budget the budget of the replay
     * @return the reason for which the certificate is rejected, or empty if it is confirmed
     * @throws IllegalArgumentException if the constraint is not one event distance or one clause, or
     *     uses a name that the model does not declare
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached
     */
    public static Optional<String> replay(DtgDeclaration model, PropertyTerm constraint, Certificate certificate,
            Budget budget) {
        Reservation storage = budget.reserve(0);
        try {
            Budget.Meter meter = budget.meter();
            WitnessConditions conditions = new WitnessConditions(model, constraint, certificate, storage, meter);
            PathReplay path = new PathReplay(model, conditions.firstEvent(), conditions.secondEvent(), certificate,
                    storage, meter);
            String refused = path.check();
            if (refused != null) {
                return Optional.of(refused);
            }
            return Optional.ofNullable(conditions.check(path)).map(Reason::text);
        } finally {
            storage.close();
        }
    }
}
