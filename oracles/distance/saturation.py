# Copyright 2026 The ctphi Authors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Reachability of a control in a pushdown system, by backward saturation.

A configuration is a control and a stack, a sequence of symbols with the top first. A rule
(control, top, next, word) takes a configuration with this control and this top to the control next
and puts word, at most two symbols, in the place of the top. A configuration with an empty stack has
no step.

The configurations from which a target control is reached are those that a finite automaton accepts.
Its states are the controls and one state ANY; it reads the stack from the top, starting in the
control. At first it accepts exactly the configurations whose control is the target, with any stack.
Then, as long as something changes: for each rule, if the automaton can read word from next and
arrive in a state s, it gets the transition from control to s that reads top. This adds exactly the
configurations with a step to one that is accepted already, and it ends, since the states and the
symbols are finitely many.
"""

ANY = ("any stack",)


class PushdownSystem:
    """A pushdown system: its rules, indexed by what reading their words begins with."""

    def __init__(self, symbols, rules):
        self.symbols = tuple(symbols)
        self.rules = list(rules)
        self._pops = []        # (control, top, next)
        self._by_first = {}    # (next, first symbol of word) -> [(control, top, rest of word)]
        for control, top, following, word in self.rules:
            if len(word) > 2:
                raise ValueError("a rule may write at most two symbols")
            if word:
                self._by_first.setdefault((following, word[0]), []).append((control, top, word[1:]))
            else:
                self._pops.append((control, top, following))

    def reaching(self, target):
        """The automaton of the configurations from which the control target is reached."""
        todo = [(control, top, following) for control, top, following in self._pops]
        for symbol in self.symbols:
            todo += [(target, symbol, ANY), (ANY, symbol, ANY)]
        arrows = {}     # (state, symbol) -> the states it leads to
        waiting = {}    # (state, symbol) -> {(control, top)}: rules whose word is read up to this symbol
        while todo:
            state, symbol, arrival = todo.pop()
            known = arrows.setdefault((state, symbol), set())
            if arrival in known:
                continue
            known.add(arrival)
            for control, top, rest in self._by_first.get((state, symbol), ()):
                if not rest:
                    todo.append((control, top, arrival))
                else:
                    waiting.setdefault((arrival, rest[0]), set()).add((control, top))
                    for last in arrows.get((arrival, rest[0]), ()):
                        todo.append((control, top, last))
            for control, top in waiting.get((state, symbol), ()):
                todo.append((control, top, arrival))
        return Automaton(arrows, {target, ANY})


class Automaton:
    """A finite automaton that reads stacks."""

    def __init__(self, arrows, accepting):
        self.arrows = arrows
        self.accepting = accepting

    def accepts(self, control, stack):
        """Whether the configuration with this control and this stack is accepted."""
        states = {control}
        for symbol in stack:
            states = {arrival for state in states for arrival in self.arrows.get((state, symbol), ())}
        return not states.isdisjoint(self.accepting)
