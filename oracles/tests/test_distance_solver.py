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

"""The solver of pushdown systems, on systems worked out by hand and against a plain search."""

import unittest

from distance.bounded import CONTROLS, ENOUGH, SYMBOLS, TARGET, random_system, reaches
from distance.saturation import PushdownSystem

SEEDS = range(500)

PUSH = ("p", "X", "p", ("X", "X"))
POP = ("p", "X", "q", ())
ARRIVE = ("q", "X", "t", ("X",))


def solved(rules, control, stack):
    return PushdownSystem(SYMBOLS, rules).reaching(TARGET).accepts(control, stack)


class SolverTest(unittest.TestCase):

    def check(self, expected, rules, control, stack):
        self.assertEqual(expected, solved(rules, control, stack))
        self.assertEqual(expected, reaches(rules, control, stack, TARGET, ENOUGH))

    def test_one_push_and_one_pop_reach_the_target(self):
        self.check(True, [PUSH, POP, ARRIVE], "p", ("X",))

    def test_without_the_push_the_stack_is_empty_too_early(self):
        self.check(False, [POP, ARRIVE], "p", ("X",))
        self.check(True, [POP, ARRIVE], "p", ("X", "X"))

    def test_without_the_pop_the_target_is_not_reached(self):
        self.check(False, [PUSH, ARRIVE], "p", ("X",))

    def test_the_symbol_below_a_popped_one_matters(self):
        self.check(False, [POP, ARRIVE], "p", ("X", "Y"))
        self.check(True, [("p", "Y", "p", ("X", "X")), POP, ARRIVE], "p", ("Y",))
        self.check(False, [("p", "Y", "p", ("X", "Y")), POP, ARRIVE], "p", ("Y",))

    def test_a_rule_that_keeps_the_height(self):
        self.check(True, [("p", "Y", "q", ("X",)), ARRIVE], "p", ("Y",))
        self.check(False, [("p", "Y", "q", ("X",)), ARRIVE], "p", ("X",))

    def test_the_target_itself_is_reached_with_every_stack(self):
        for stack in ((), ("X",), ("Y", "X")):
            self.check(True, [], TARGET, stack)
            self.check(False, [], "p", stack)

    def test_a_target_reached_by_a_pop(self):
        self.check(True, [("p", "X", "t", ())], "p", ("X",))

    def test_rules_that_write_three_symbols_are_refused(self):
        with self.assertRaises(ValueError):
            PushdownSystem(SYMBOLS, [("p", "X", "p", ("X", "X", "X"))])

    def test_random_systems_agree_with_the_search(self):
        self.assertEqual(17, ENOUGH)
        answers = {True: 0, False: 0}
        for seed in SEEDS:
            rules = random_system(seed)
            automaton = PushdownSystem(SYMBOLS, rules).reaching(TARGET)
            for control in CONTROLS:
                for symbol in SYMBOLS:
                    expected = reaches(rules, control, (symbol,), TARGET, ENOUGH)
                    self.assertEqual(expected, automaton.accepts(control, (symbol,)),
                                     "seed %d, start (%s, %s)" % (seed, control, symbol))
                    answers[expected] += 1
        self.assertGreater(answers[True], 100)
        self.assertGreater(answers[False], 100)


if __name__ == "__main__":
    unittest.main()
