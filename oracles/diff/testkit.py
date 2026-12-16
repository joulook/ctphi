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

"""Runs the test-only Java adapter, whose location the diffTest build task passes in the environment."""

import os
import subprocess

JAVA = "CTPHI_TESTKIT_JAVA"
CLASSPATH = "CTPHI_TESTKIT_CLASSPATH"
MAIN_CLASS = "io.github.joulook.ctphi.testkit.Testkit"


def available():
    """True if the environment names the adapter, as it does when diffTest runs the tests."""
    return bool(os.environ.get(JAVA)) and bool(os.environ.get(CLASSPATH))


def run_raw(command, text, timeout=600):
    """Runs the adapter's command on text and returns the completed process."""
    return subprocess.run(
        [os.environ[JAVA], "-cp", os.environ[CLASSPATH], MAIN_CLASS, command],
        input=text, capture_output=True, text=True, encoding="utf-8", timeout=timeout, check=False)


def run(command, text, timeout=600):
    """Runs the adapter's command on text and returns its output lines."""
    result = run_raw(command, text, timeout)
    if result.returncode != 0:
        raise AssertionError("the adapter failed with status %d:\n%s" % (result.returncode, result.stderr))
    return result.stdout.splitlines()
