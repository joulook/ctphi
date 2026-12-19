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

/**
 * Readers for the input languages of ctphi: model files ({@code .ctm}), property files
 * ({@code .ctp}) and Kronos timed-graph component files ({@code .tg}), together with their static
 * checks.
 *
 * <p>The small internal package of the readers' accounting (their estimates, their growing list
 * and the cut of names in messages) is exported to the command-line module alone, for its read
 * step; the command-line module is compiled after this one, so the warning that it is not yet
 * found is suppressed.
 */
@SuppressWarnings("module")
module io.github.joulook.ctphi.syntax {
    requires transitive io.github.joulook.ctphi.core;

    exports io.github.joulook.ctphi.syntax.api;
    exports io.github.joulook.ctphi.syntax.internal.accounting to io.github.joulook.ctphi.cli;
}
