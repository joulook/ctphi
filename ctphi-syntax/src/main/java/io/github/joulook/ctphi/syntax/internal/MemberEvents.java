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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.Name;
import java.util.function.Consumer;

/** The event slots of a member, in the order written. */
final class MemberEvents {

    private MemberEvents() {
    }

    /**
     * Gives the names in the event slots of a member to an action, in the order written, without
     * copying them; for {@code ranks}, none (its items are members of their own).
     *
     * @param member the member
     * @param action the action
     */
    static void forEach(Member member, Consumer<Name> action) {
        if (member instanceof Member.Sd sd) {
            action.accept(sd.first());
            action.accept(sd.second());
        } else if (member instanceof Member.Order order) {
            action.accept(order.first());
            action.accept(order.second());
        } else if (member instanceof Member.StrongSync sync) {
            sync.events().forEach(action);
        } else if (member instanceof Member.Rank rank) {
            action.accept(rank.g());
            action.accept(rank.e());
            action.accept(rank.f());
        } else if (member instanceof Member.Oblig oblig) {
            action.accept(oblig.e());
            action.accept(oblig.f());
        } else if (member instanceof Member.Nn nn) {
            action.accept(nn.e());
            action.accept(nn.f());
        } else if (member instanceof Member.Card card) {
            action.accept(card.g());
            action.accept(card.e());
        } else if (member instanceof Member.ReactionIdx r) {
            action.accept(r.stimulus());
            action.accept(r.response());
        } else if (member instanceof Member.AgeIdx a) {
            action.accept(a.stimulus());
            action.accept(a.response());
        } else if (member instanceof Member.InsyncIdx insync) {
            insync.stimuli().forEach(action);
            action.accept(insync.response());
        } else if (member instanceof Member.Repeat r) {
            action.accept(r.event());
        } else if (member instanceof Member.Arbitrary a) {
            action.accept(a.event());
        } else if (member instanceof Member.Burst b) {
            action.accept(b.event());
        } else if (member instanceof Member.Repetition0 r) {
            action.accept(r.event());
        } else if (member instanceof Member.Sporadic0 s) {
            action.accept(s.event());
        } else if (member instanceof Member.Periodic0 p) {
            action.accept(p.event());
        } else if (member instanceof Member.Pattern p) {
            action.accept(p.event());
        } else if (member instanceof Member.Se se) {
            action.accept(se.event());
        } else if (member instanceof Member.Ec ec) {
            action.accept(ec.stimulus());
            action.accept(ec.response());
        } else if (member instanceof Member.Reaction r) {
            action.accept(r.stimulus());
            action.accept(r.response());
        } else if (member instanceof Member.Age a) {
            action.accept(a.stimulus());
            action.accept(a.response());
        } else if (member instanceof Member.Outsync out) {
            action.accept(out.stimulus());
            out.responses().forEach(action);
        } else if (member instanceof Member.Insync in) {
            in.stimuli().forEach(action);
            action.accept(in.response());
        } else if (member instanceof Member.ReactionLocal r) {
            action.accept(r.stimulus());
            action.accept(r.response());
        }
    }
}
