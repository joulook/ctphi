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

package io.github.joulook.ctphi.replay.internal;

/**
 * The reasons for which a certificate is rejected, in the order in which the page
 * {@code docs/schema/ctphi-certificate-1.md} lists them. The texts are public. In the reasons about
 * a node or a part, {@code <n>} and {@code <i>} stand for its number.
 */
public enum Reason {

    /** The model has no state with the name of the start state. */
    START_UNKNOWN("the start state is not a state of the model"),
    /** The start state is not initial. */
    START_NOT_INITIAL("the start state is not the initial state of the model"),
    /** The model has no state with the name of the source of a step. */
    SOURCE_UNKNOWN("node <n>: the source is not a state of the model"),
    /** The source of a step has fewer edges. */
    EDGE_UNKNOWN("node <n>: the source has no edge with this number"),
    /** The edge does not allow the duration of a step. */
    DURATION("node <n>: a step's duration is outside its edge's interval"),
    /** Two nodes in sequence do not fit. */
    SEQUENCE("node <n>: the second node does not start where the first ends"),
    /** A repeated node is not a cycle. */
    REPETITION("node <n>: the repeated node does not end where it starts"),
    /** A part does not fit to the path before it. */
    PART("part <i>: it does not start where the path has arrived"),
    /** The loop is not a cycle. */
    LOOP_OPEN("the loop does not end where it starts"),
    /** The loop has duration 0. */
    LOOP_WITHOUT_TIME("the loop takes no time"),
    /** The witness kind is one for other constraints. */
    WITNESS_KIND("the witness kind does not belong to the constraint of the check"),
    /** The kind is decided at the trigger, and the two positions differ. */
    DECIDED_NOT_TRIGGER("for this witness kind the decided position must be the trigger position"),
    /** One of the two events is missing at the trigger. */
    NOT_BOTH_EVENTS("the two events do not both occur at the trigger position"),
    /** The two occurrences at the trigger do not match. */
    DIFFERENT_NUMBERS("the two occurrences at the trigger position have different numbers"),
    /** Distance 0 is allowed. */
    SAME_TIME_ALLOWED("the bounds allow the two occurrences at the same time"),
    /** The event whose match is looked for is missing at the trigger. */
    NO_EVENT_AT_TRIGGER("the event of the witness does not occur at the trigger position"),
    /** The matching occurrence is at the trigger or before it. */
    MATCH_NOT_AFTER("the matching occurrence is not after the trigger position"),
    /** The bounds do not exclude the order of the two occurrences. */
    ORDER_ALLOWED("the bounds allow the two occurrences in this order"),
    /** The bounds exclude the order of the two occurrences altogether. */
    ORDER_EXCLUDED("the bounds allow no distance in this order; another witness kind says that"),
    /** The matching occurrence is elsewhere. */
    NOT_THE_MATCH("the decided position is not the matching occurrence"),
    /** The elapsed time is no violation. */
    TIME_ALLOWED("the time from the trigger position to the decided position does not violate the bounds"),
    /** The matching occurrence has come already. */
    MATCH_BEFORE_DECIDED("the matching occurrence comes before the decided position is reached"),
    /** The event claimed to be missing can still come. */
    STILL_OCCURS("the event still occurs after the decided position"),
    /** The trigger condition is false. */
    TRIGGER_FALSE("the trigger condition does not hold at the trigger position"),
    /** The skip condition is true. */
    SKIP_TRUE("the skip condition holds at the trigger position"),
    /** The condition of a {@code clauseI} is true. */
    CONDITION_TRUE("the condition of the clause holds at the trigger position"),
    /** A target is there or can come. */
    TARGET_PENDING("a target is present or pending at the trigger position"),
    /** The matching occurrence is not at the trigger. */
    MATCH_NOT_AT_TRIGGER("the matching occurrence is not at the trigger position"),
    /** The matching occurrence at the trigger is allowed. */
    MATCH_AT_TRIGGER_ALLOWED("the occurrence at the trigger position does not violate the clause"),
    /** There is no matching occurrence after the trigger to wait for. */
    NOTHING_PENDING("no matching occurrence is pending at the trigger position"),
    /** The left condition is true. */
    LEFT_TRUE("the left condition holds at the decided position"),
    /** The target condition is true. */
    TARGET_TRUE("the target condition holds at the decided position");

    private final String text;

    Reason(String text) {
        this.text = text;
    }

    /**
     * Returns the text, with {@code <n>} or {@code <i>} in the place of a number.
     *
     * @return the text
     */
    public String text() {
        return text;
    }

    /**
     * Returns the text of a reason about a node or a part.
     *
     * @param number the number of the node or part, from 1
     * @return the text with the number
     */
    String text(int number) {
        return text.replaceFirst("<[ni]>", Integer.toString(number));
    }
}
