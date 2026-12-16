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

"""Smoke tests: the interpreter is recent enough and behaves as the oracles rely on."""

import json
import sys
import unittest


class EnvironmentTest(unittest.TestCase):

    def test_interpreter_is_python_3_13_or_later(self):
        self.assertGreaterEqual(sys.version_info[:2], (3, 13), sys.version)

    def test_json_integers_are_exact_beyond_64_bits(self):
        text = '{"bound": 123456789012345678901234567890}'
        value = json.loads(text)["bound"]
        self.assertIsInstance(value, int)
        self.assertEqual(value, 123456789012345678901234567890)
        self.assertEqual(json.dumps({"bound": value}), text)


if __name__ == "__main__":
    unittest.main()
