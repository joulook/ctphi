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

/**
 * The record of one selected check in a {@code check} report, in one of three forms: completed,
 * started but incomplete, or not evaluated.
 */
public sealed interface CheckRecord permits CompletedCheck, StartedCheck, UnevaluatedCheck {

    /**
     * Returns the id of the check in the property file.
     *
     * @return the check id
     */
    String id();
}
