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

import io.github.joulook.ctphi.core.api.Ext;
import java.math.BigInteger;
import java.util.List;

/**
 * What a check was compiled into: its jobs, and for each event pair its lag bound and budget.
 *
 * @param jobs the jobs, in order of evaluation; their ids are distinct
 * @param pairs the event pairs, in order of first use
 */
public record Compiled(List<Job> jobs, List<Pair> pairs) {

    /**
     * One job of a check.
     *
     * @param job the job id, unique within the check
     * @param description what the job decides and how, in words
     */
    public record Job(String job, String description) {

        /**
         * Checks the components.
         *
         * @param job the job id, unique within the check
         * @param description what the job decides and how, in words
         * @throws NullPointerException if {@code job} or {@code description} is null
         */
        public Job {
            Args.nonNull(job, "job");
            Args.nonNull(description, "description");
        }
    }

    /**
     * The lag bound and budget of one event pair.
     *
     * @param first the first event
     * @param second the second event
     * @param lagBound the lag bound: a natural number, or {@link Ext#POS_INF} when no finite bound
     *     exists
     * @param budget the budget given in the property, or {@code null} when none is given
     * @param budgetSufficient whether the budget suffices; {@code null} exactly when {@code budget}
     *     is null
     */
    public record Pair(String first, String second, Ext lagBound, BigInteger budget, Boolean budgetSufficient) {

        /**
         * Checks the components.
         *
         * @param first the first event
         * @param second the second event
         * @param lagBound the lag bound: a natural number, or {@link Ext#POS_INF} when no finite
         *     bound exists
         * @param budget the budget given in the property, or {@code null} when none is given
         * @param budgetSufficient whether the budget suffices; {@code null} exactly when {@code
         *     budget} is null
         * @throws NullPointerException if {@code first}, {@code second} or {@code lagBound} is null
         * @throws IllegalArgumentException if {@code lagBound} is negative or negative infinity, the
         *     budget is negative, or {@code budgetSufficient} is null exactly when {@code budget} is not
         */
        public Pair {
            Args.nonNull(first, "first");
            Args.nonNull(second, "second");
            Args.nonNull(lagBound, "lagBound");
            if (lagBound.isNegInf() || lagBound.signum() < 0) {
                throw new IllegalArgumentException("a lag bound is a natural number or infinite");
            }
            if (budget != null && budget.signum() < 0) {
                throw new IllegalArgumentException("a budget is a natural number");
            }
            if ((budget == null) != (budgetSufficient == null)) {
                throw new IllegalArgumentException("sufficiency is stated exactly when a budget is given");
            }
        }
    }

    /**
     * Checks the components and copies the lists.
     *
     * @param jobs the jobs, in order of evaluation; their ids are distinct
     * @param pairs the event pairs, in order of first use
     * @throws NullPointerException if a list or an element is null
     * @throws IllegalArgumentException if two jobs have the same id
     */
    public Compiled {
        jobs = Args.copy(jobs, "jobs");
        pairs = Args.copy(pairs, "pairs");
        if (jobs.stream().map(Job::job).distinct().count() != jobs.size()) {
            throw new IllegalArgumentException("two jobs with the same id");
        }
    }
}
