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

package io.github.joulook.ctphi.cli.internal.output;

/**
 * The running phase of a report command: reads and checks the inputs, builds the model and
 * evaluates the selected checks or certificates, recording everything in its {@link RunContext}.
 *
 * <p>A body may end in three ways. It returns normally once it has rejected the inputs, or has
 * built the model and evaluated every selected check or certificate. It throws
 * {@link io.github.joulook.ctphi.core.api.Interrupted} from a poll of the run's budget, or
 * {@link io.github.joulook.ctphi.core.api.LimitExceeded}, which a poll raises for the time limit,
 * a claim of states for the states limit and a reservation of memory for the memory limit. The
 * run then stops, and the
 * report states how and what was and was not done: the check or certificate in progress is started
 * but incomplete, and the remaining ones are not evaluated. A states or memory limit inside the
 * evaluation of one check or certificate is the exception: {@link RunContext} records it for that
 * one and the body goes on. Anything else the body throws is an internal error: the run publishes
 * no report.
 */
@FunctionalInterface
public interface RunBody {

    /**
     * Runs the running phase.
     *
     * @param context where the body records its results; also gives the run's budget
     */
    void run(RunContext context);
}
