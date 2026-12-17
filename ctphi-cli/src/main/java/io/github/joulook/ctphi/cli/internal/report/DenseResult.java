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

import java.util.List;

/**
 * The dense-time result of a completed check.
 *
 * @param status the dense-time result
 * @param text for {@link Status#NONE}, the result actually obtained and its semantics, in words;
 *     {@code null} otherwise
 * @param basis for a dense verdict, the guarantees it rests on, allowed in
 *     {@link Guarantee.Place#DENSE_BASIS}, each once; empty otherwise
 */
public record DenseResult(Status status, String text, List<Guarantee> basis) {

    /** The result of a check that did not ask for dense time. */
    public static final DenseResult NOT_REQUESTED = new DenseResult(Status.NOT_REQUESTED, null, List.of());

    /** The dense-time results. */
    public enum Status {
        /** The property holds in dense time. */
        HOLDS,
        /** The property fails in dense time. */
        FAILS,
        /** Dense time was asked for, but no dense verdict was obtained. */
        NONE,
        /** Dense time was not asked for. */
        NOT_REQUESTED
    }

    /**
     * Checks the components and copies the list.
     *
     * @param status the dense-time result
     * @param text for {@link Status#NONE}, the result actually obtained and its semantics, in
     *     words; {@code null} otherwise
     * @param basis for a dense verdict, the guarantees it rests on, allowed in {@link
     *     Guarantee.Place#DENSE_BASIS}, each once; empty otherwise
     * @throws NullPointerException if {@code status}, {@code basis} or a guarantee is null
     * @throws IllegalArgumentException if {@code text} is not given exactly for {@link Status#NONE},
     *     the basis is not given exactly for a dense verdict, a guarantee is not a dense basis, or a
     *     guarantee repeats
     */
    public DenseResult {
        Args.nonNull(status, "status");
        basis = Args.copy(basis, "basis");
        if ((text != null) != (status == Status.NONE)) {
            throw new IllegalArgumentException("a text is given when there is no dense verdict, and only then");
        }
        boolean verdict = status == Status.HOLDS || status == Status.FAILS;
        if (basis.isEmpty() == verdict) {
            throw new IllegalArgumentException("a basis is given for a dense verdict, and only for it");
        }
        for (Guarantee guarantee : basis) {
            if (!guarantee.allowedIn(Guarantee.Place.DENSE_BASIS)) {
                throw new IllegalArgumentException(guarantee.id() + " is not a dense-time basis");
            }
        }
        Args.distinct(basis, "the dense-time basis");
    }
}
