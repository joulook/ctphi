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
 * The command-line interface of ctphi: argument handling, the exit codes of the {@code ctphi}
 * command, and the report writers. It is the only module that may depend on every other ctphi
 * module.
 */
module io.github.joulook.ctphi.cli {
    requires io.github.joulook.ctphi.core;
    requires io.github.joulook.ctphi.syntax;
    requires io.github.joulook.ctphi.frontend;
    requires io.github.joulook.ctphi.compile;
    requires io.github.joulook.ctphi.graph;
    requires io.github.joulook.ctphi.obs;
    requires io.github.joulook.ctphi.lbl;
    requires io.github.joulook.ctphi.span;
    requires io.github.joulook.ctphi.causal;
    requires io.github.joulook.ctphi.combine;
    requires io.github.joulook.ctphi.evidence;
    requires io.github.joulook.ctphi.replay;

    // The package io.github.joulook.ctphi.cli.api is exported once it contains types;
    // internal packages are never exported.
}
