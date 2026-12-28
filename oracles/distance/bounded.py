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

"""Plain searches that check the reference on small random inputs from fixed seeds.

The search over configurations, `reaches`, visits the configurations of a pushdown system from a
start, forwards, up to a height of the stack. For a start of height 1, the height
P * S * (P + 2) + 1 is enough, where P is the number of controls without the target and S the number
of symbols: if the target is reached at all, it is reached without a higher stack. Proof: take a
shortest run to the target and a time t before its last step, when the stack has height H. For each
level i <= H consider the last time up to t at which the height is i; the control p and the top
symbol X at that time; and the control r in which the height first becomes i - 1 after t, or that it
never does. From that time until then the run does not look below level i, so (p, X, r) decides what
is possible there. If two levels i < j had the same triple, the part of the run that belongs to i
could be replaced by the part that belongs to j, moved down, and the run would be shorter. So the
triples of the levels differ; there are P * S * (P + 2) of them, r being one of the P controls, the
target or "never". The last step adds at most 1.
"""

import random

CONTROLS = ("p", "q")
TARGET = "t"
SYMBOLS = ("X", "Y")
ENOUGH = len(CONTROLS) * len(SYMBOLS) * (len(CONTROLS) + 2) + 1


def reaches(rules, control, stack, target, height):
    """Whether a run from the configuration (control, stack) whose stacks have at most height
    symbols reaches the control target. Rules are as in `saturation`."""
    steps = {}
    for source, top, following, word in rules:
        steps.setdefault((source, top), []).append((following, tuple(word)))
    start = (control, tuple(stack))
    seen = {start}
    todo = [start]
    while todo:
        control, stack = todo.pop()
        if control == target:
            return True
        if not stack:
            continue
        for following, word in steps.get((control, stack[0]), ()):
            after = (following, word + stack[1:])
            if len(after[1]) <= height and after not in seen:
                seen.add(after)
                todo.append(after)
    return False


def random_system(seed):
    """At most six rules over two controls besides the target and two symbols."""
    rng = random.Random(seed)
    return [(rng.choice(CONTROLS), rng.choice(SYMBOLS), rng.choice(CONTROLS + CONTROLS + (TARGET,)),
             tuple(rng.choice(SYMBOLS) for _ in range(rng.randrange(3))))
            for _ in range(rng.randint(1, 6))]
