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
 * The output contract of the commands: the validation of output paths at the start of a run, the
 * atomic publication of output files, the flags that order a run against an external interrupt,
 * and the pipelines that run a report command and {@code compose} from the start to the commit or
 * abort.
 */
package io.github.joulook.ctphi.cli.internal.output;
