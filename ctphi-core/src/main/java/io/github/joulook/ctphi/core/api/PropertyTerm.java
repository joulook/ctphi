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
 * A leaf of the formula of a check: a member of the property classes, or a raw clause. A check
 * combines its leaves with {@code !}, {@code &&} and {@code ||}, which combine the verdicts "every
 * behaviour satisfies the leaf", not the leaves on each run. The position of a leaf is that of its
 * keyword.
 */
public sealed interface PropertyTerm extends Positioned permits Member, Clause {

    /**
     * Returns the keyword that begins the leaf, for example {@code sd} or {@code clauseR}.
     *
     * @return the keyword
     */
    String keyword();
}
