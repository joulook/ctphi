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

package io.github.joulook.ctphi.replay.api;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.replay.internal.Replayer;
import java.util.Optional;

/**
 * The independent checker. It decides whether a certificate shows a run of a model that violates the
 * constraint of a check, from the definitions of the constraints only. The page
 * {@code docs/schema/ctphi-certificate-1.md} lists the conditions, their order and the reasons.
 */
public final class Replay {

    private Replay() {
    }

    /**
     * Replays a certificate. That the certificate was made for this model and this check is not
     * compared here; see {@link CertificateStep}.
     *
     * <p>The path of the certificate is never expanded, so a repetition costs no more than three
     * multiplications by its exponent, for its duration and its two counts. Repetitions nested in each
     * other can make numbers whose size grows with the length of the file, and every node or part that
     * uses such a node makes more of them; they are accounted with the budget before they are made.
     *
     * @param model the model; it stays with the caller
     * @param check the check, whose formula is one event distance {@code sd} or one raw clause. The
     *     property file that it comes from must stay open until the method returns; a closed one is not
     *     noticed here, since a check does not know its file
     * @param certificate the certificate, which was parsed; it stays with the caller
     * @param budget the budget of the replay; nothing stays accounted when the method returns or
     *     throws
     * @return empty if the certificate is confirmed; otherwise the first reason to reject it
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if the formula of the check is something else, or uses a name
     *     that the model does not declare
     * @throws IllegalStateException if the model or the certificate is closed, or the certificate file
     *     was not parsed
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if a limit of the budget is reached
     */
    public static Optional<String> replay(DtgDeclaration model, Check check, CertificateFile certificate,
            Budget budget) {
        if (model == null) {
            throw new NullPointerException("model");
        }
        if (check == null) {
            throw new NullPointerException("check");
        }
        if (certificate == null) {
            throw new NullPointerException("certificate");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (model.isClosed()) {
            throw new IllegalStateException("the model is closed");
        }
        if (certificate.isClosed()) {
            throw new IllegalStateException("the certificate is closed");
        }
        BooleanFormula<PropertyTerm> formula = check.formula();
        if (formula.size() != 1) {
            throw new IllegalArgumentException("a certificate is for one event distance or one clause, not for a "
                    + "combination");
        }
        return Replayer.replay(model, formula.atom(formula.root()), certificate.certificate(), budget);
    }
}
