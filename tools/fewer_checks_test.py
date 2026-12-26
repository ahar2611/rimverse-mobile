#!/usr/bin/env python3
"""Tries fewer_checks.py on small made-up changes: python3 tools/fewer_checks_test.py"""
import os, subprocess, sys, tempfile
ME = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fewer_checks.py")
A = "app/src/test/java/ATest.java"; B = "app/src/test/java/BTest.java"; W = ".github/workflows/build.yml"
T = "class ATest {\n  @Test public void one() {\n    assertEquals(1, f(1));\n    assertEquals(2, f(2));\n  }\n  @Test public void two() {\n    assertTrue(g());\n  }\n}\n"
BASE = {A: T, W: "steps:\n  - run: ./gradlew testDebugUnitTest\n  - run: echo\n", "tools/cloudcheck/needs-game.txt": "One\n", "app/src/main/java/M.java": "class M { }\n"}
CASES = [  # what changes, what has to be said (None: nothing)
    ({"app/src/main/java/M.java": "class M { int a; }\n"}, None),
    ({A: T.replace("f(2)", "f(3)")}, None),                                         # a comparison reworded
    ({A: T.replace("}\n}\n", "}\n  @Test public void three() { assertTrue(h()); }\n}\n")}, None),
    ({A: None}, "test file deleted (2 tests, 3 comparisons)"),
    ({A: None, B: T.replace("ATest", "BTest")}, None),                              # renamed
    ({A: T.replace("    assertEquals(2, f(2));\n", "")}, "1 fewer comparisons"),
    ({A: T.replace("    assertEquals(2, f(2));\n", "    // assertEquals(2, f(2));\n")}, "1 fewer comparisons"),
    ({A: T.replace("    assertEquals(2, f(2));\n", ""), B: "class BTest {\n  @Test public void x() {\n    assertEquals(2, f(2));\n  }\n}\n"}, None),  # moved
    ({A: T.replace("  @Test public void two", "  @Ignore @Test public void two")}, "a test is switched off"),
    ({A: T.replace("assertTrue(g())", "assertTrue(true)")}, "always true"),
    ({W: BASE[W].replace("  - run: ./gradlew testDebugUnitTest\n", "")}, "a step that ran tests is gone"),
    ({W: BASE[W].replace("  - run: echo\n", "    continue-on-error: true\n  - run: echo\n")}, "a failure no longer counts"),
    ({"tools/cloudcheck/needs-game.txt": "One\nTwo\n"}, "more is left out of the check: Two"),
]
bad = 0
with tempfile.TemporaryDirectory() as d:
    git = lambda *a: subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@t", *a], cwd=d, check=True, capture_output=True, text=True).stdout
    def put(files):
        for p, s in files.items():
            p = os.path.join(d, p); os.makedirs(os.path.dirname(p), exist_ok=True)
            if s is None: os.remove(p)
            else: open(p, "w").write(s)
        git("add", "-A"); git("commit", "-qm", "x")
    git("init", "-q"); put(BASE); base = git("rev-parse", "HEAD").strip()
    for files, want in CASES:
        git("checkout", "-q", "-f", "--detach", base); put(files)
        r = subprocess.run([sys.executable, ME, base, "HEAD"], cwd=d, capture_output=True, text=True)
        ok = (r.returncode == 0 if want is None else r.returncode == 3 and want in r.stdout) and not r.stderr
        bad += not ok; print("ok  " if ok else "FAIL", want or "nothing", "" if ok else "\n     got: " + r.stdout + r.stderr)
sys.exit(bad > 0)
