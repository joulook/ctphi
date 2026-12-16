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
 * The independent checker: replays certificates against the original model and property. It is
 * written from the definitions only, and depends on the core types, the readers and the front
 * end, never on a checking back end.
 */
module io.github.joulook.ctphi.replay {
    requires io.github.joulook.ctphi.core;
    requires io.github.joulook.ctphi.syntax;
    requires io.github.joulook.ctphi.frontend;

    // The package io.github.joulook.ctphi.replay.api is exported once it contains types;
    // internal packages are never exported.
}
