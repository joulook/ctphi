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
 * The labeling back end: decides Boolean combinations of clauses by labeling a bounded unfolding
 * of the graph, with a three-valued verdict, and falls back to the observer back end where it
 * does not apply.
 */
module io.github.joulook.ctphi.lbl {
    requires io.github.joulook.ctphi.core;
    requires io.github.joulook.ctphi.graph;
    requires io.github.joulook.ctphi.obs;

    // The package io.github.joulook.ctphi.lbl.api is exported once it contains types;
    // internal packages are never exported.
}
