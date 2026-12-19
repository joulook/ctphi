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


package io.github.joulook.ctphi.core.api;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * A deterministic fault plan for tests of memory accounting. It numbers the memory requests of
 * one budget, every call of {@link Budget#reserve} and of {@link Reservation#add} from 1, zero
 * amounts included, and records each with its amount and its site: the class and method that
 * made the call. A failing plan fails exactly the request with a given number, with the
 * {@link LimitExceeded} of kind {@link LimitExceeded.Kind#MEMORY} that a memory limit would throw;
 * a recording plan fails nothing; a summing plan fails nothing and only adds up the requests per
 * site.
 *
 * <p>The budget has no limits. A plan is meant for one computation on one thread; the record is
 * not synchronised.
 */
public final class MemoryFaults {

    /**
     * One memory request.
     *
     * @param number the number of the request, from 1
     * @param site the class and method that made it, as {@code SimpleBinaryName.method}
     * @param bytes the number of bytes requested
     */
    public record Request(long number, String site, long bytes) {
    }

    private static final StackWalker WALKER = StackWalker.getInstance();

    /**
     * The requests made at one site, added up.
     *
     * @param count the number of requests
     * @param bytes the sum of the bytes requested
     */
    public record SiteSum(long count, long bytes) {
    }

    private final long failAt;
    private final List<Request> requests = new ArrayList<>();
    /** The accounted total just before each recorded request, by request number less one. */
    private final List<Long> totals = new ArrayList<>();
    /** For a summing plan, the count and the bytes of the requests per site; null otherwise. */
    private final Map<String, long[]> sums;
    private final Budget budget;
    /** The largest total that a request would reach, see {@link #peak}. */
    private long peak;

    private MemoryFaults(long failAt, boolean summing) {
        this.failAt = failAt;
        this.sums = summing ? new TreeMap<>() : null;
        this.budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT, () -> 0, this::observe);
    }

    private MemoryFaults(long failAt) {
        this(failAt, false);
    }

    /**
     * Returns a plan that fails the request with number {@code number}.
     *
     * @param number the number of the request to fail, from 1
     * @return the plan
     * @throws IllegalArgumentException if {@code number} is less than 1
     */
    public static MemoryFaults failingAt(long number) {
        if (number < 1) {
            throw new IllegalArgumentException("a request number starts at 1: " + number);
        }
        return new MemoryFaults(number);
    }

    /**
     * Returns a plan that fails no request and records every one.
     *
     * @return the plan
     */
    public static MemoryFaults recording() {
        return new MemoryFaults(0);
    }

    /**
     * Returns a plan that fails no request and keeps no record of each one: it only adds up the
     * requests per site, so that it suits a computation of millions of requests.
     *
     * @return the plan
     */
    public static MemoryFaults summing() {
        return new MemoryFaults(0, true);
    }

    /**
     * Returns the requests of a summing plan added up per site, the sites in alphabetical order.
     *
     * @return the sums per site; empty for a plan that is not summing
     */
    public Map<String, SiteSum> sums() {
        Map<String, SiteSum> copy = new LinkedHashMap<>();
        if (sums != null) {
            sums.forEach((site, sum) -> copy.put(site, new SiteSum(sum[0], sum[1])));
        }
        return copy;
    }

    /**
     * Returns the budget whose requests this plan observes.
     *
     * @return the budget
     */
    public Budget budget() {
        return budget;
    }

    /**
     * Returns the largest accounted total of the budget so far that a request would reach,
     * measured at each request before it is accounted. The total grows only at requests, so this is
     * the exact peak of a computation whose requests all succeed.
     *
     * @return the bytes
     */
    public long peak() {
        return peak;
    }

    /**
     * Returns the requests observed so far, in order, the failed one included.
     *
     * @return a copy of the requests
     */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /**
     * Returns the accounted total of the budget just before a recorded request was accounted, so
     * that a test can see what was held at that moment.
     *
     * @param request a request of this plan
     * @return the total in bytes, before the request's own bytes
     * @throws IllegalArgumentException if the request is not one of this plan's
     */
    public long accountedBefore(Request request) {
        int index = (int) (request.number() - 1);
        if (request.number() < 1 || index >= requests.size() || !requests.get(index).equals(request)) {
            throw new IllegalArgumentException("not a request of this plan: " + request);
        }
        return totals.get(index);
    }

    /**
     * Returns the request that this plan failed, if it was reached.
     *
     * @return the failed request, or empty
     */
    public Optional<Request> failed() {
        return failAt >= 1 && requests.size() >= failAt
                ? Optional.of(requests.get((int) (failAt - 1))) : Optional.empty();
    }

    /**
     * Returns the sum of the bytes requested at {@code site} in the first {@code count} requests
     * made there.
     *
     * @param site the site, as in {@link Request#site}
     * @param count the number of requests at that site to add up
     * @return the sum
     * @throws IllegalArgumentException if fewer than {@code count} requests were made at the site
     */
    public long sumAt(String site, int count) {
        long sum = 0;
        int seen = 0;
        for (Request request : requests) {
            if (seen == count) {
                break;
            }
            if (request.site().equals(site)) {
                sum += request.bytes();
                seen++;
            }
        }
        if (seen < count) {
            throw new IllegalArgumentException(site + " made " + seen + " requests, fewer than " + count);
        }
        return sum;
    }

    /**
     * Returns the number of requests made at {@code site}.
     *
     * @param site the site, as in {@link Request#site}
     * @return the number of requests
     */
    public int countAt(String site) {
        int count = 0;
        for (Request request : requests) {
            if (request.site().equals(site)) {
                count++;
            }
        }
        return count;
    }

    private void observe(long bytes) {
        peak = Math.max(peak, budget.accountedMemory() + bytes);
        if (sums != null) {
            long[] sum = sums.computeIfAbsent(site(), site -> new long[2]);
            sum[0]++;
            sum[1] += bytes;
            return;
        }
        long number = requests.size() + 1L;
        requests.add(new Request(number, site(), bytes));
        totals.add(budget.accountedMemory());
        if (number == failAt) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "the request for " + bytes + " more is failed by the fault plan");
        }
    }

    /** Returns the first caller outside the budget, its reservations and this class. */
    private static String site() {
        return WALKER.walk(frames -> frames
                .filter(frame -> !isAccounting(frame.getClassName()))
                .findFirst()
                .map(frame -> {
                    String name = frame.getClassName();
                    return name.substring(name.lastIndexOf('.') + 1) + "." + frame.getMethodName();
                })
                .orElse("?"));
    }

    private static boolean isAccounting(String className) {
        return className.equals(Budget.class.getName()) || className.equals(Reservation.class.getName())
                || className.equals(MemoryFaults.class.getName())
                || className.startsWith(MemoryFaults.class.getName() + "$");
    }
}
