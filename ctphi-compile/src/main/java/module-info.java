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
 * The property compiler: turns the checks of a property file into the jobs run by the checking
 * back ends, and into the Boolean structure that combines their results.
 */
module io.github.joulook.ctphi.compile {
    requires io.github.joulook.ctphi.core;

    // The package io.github.joulook.ctphi.compile.api is exported once it contains types;
    // internal packages are never exported.
}
