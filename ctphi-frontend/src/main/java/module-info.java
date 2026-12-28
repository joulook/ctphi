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
 * The front end: builds the composed graph of a network of timed automata, keeps for each of its
 * edges the edges of the network that it comes from, and writes the graph as a model file.
 */
module io.github.joulook.ctphi.frontend {
    requires transitive io.github.joulook.ctphi.core;

    exports io.github.joulook.ctphi.frontend.api;
}
