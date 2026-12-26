#!/usr/bin/env python3
"""Does a change leave us with fewer checks than before? Reads the difference between two commits, runs nothing.

    python3 tools/fewer_checks.py [BASE] [HEAD]      default: origin/master or origin/main (where the branch left it) and HEAD

It points at: a test file that is gone, fewer tests or fewer comparisons in one, a test switched off, a comparison that is always
true, a workflow that no longer minds a failure, and names added to a list of things not to check. It can't tell a good reason from
a bad one: it only makes sure somebody says the reason. A pull request does that with a line "Fewer checks: why".
Exit code 0 = nothing found, 3 = something to explain. The idea is from Lumi Verify (MIT); the code is our own."""
import re, subprocess, sys

TEST = re.compile(r"(^|/)(src/test|tests?)/|Test\.java$|_test\.(c|py)$|(^|/)Mobile(\w*Tour\w*)\.cs$")
SKIPLIST = re.compile(r"needs-game\.txt$")
OFF = re.compile(r"@(Ignore|Disabled)\b|\bassume(True|False|That|NotNull)\s*\(")
CASE = re.compile(r"@(Parameterized)?Test\b")
COMPARE = re.compile(r"\b(assert\w*|fail)\s*\(|CHECK FAIL|\bSay\(\s*\w+.*,|\bcheck\s*[:=]\s*\(\)\s*=>")
ALWAYS = re.compile(r"assertTrue\s*\((\"[^\"]*\"\s*,\s*)?true\s*\)|assertFalse\s*\((\"[^\"]*\"\s*,\s*)?false\s*\)|\bassert\s*\(\s*(1|true)\s*\)")
MIND = re.compile(r"continue-on-error:\s*true|ignoreFailures\s*=?\s*true|abortOnError\s*=?\s*false|-x\s+test|if:\s*(\$\{\{\s*)?false")
BUILD = re.compile(r"^\.github/workflows/|(^|/)build\.gradle(\.kts)?$")
COMMENT = re.compile(r"^\s*(//|\*|/\*|#(?!\s*(define|include|if)))")

def git(*a): return subprocess.run(["git", *a], capture_output=True, text=True, errors="replace")

def changes(base, head):
    """[(status, old path, new path, [lines gone], [(number, line that is new)])]"""
    files, cur = [], None
    out = git("diff", "-M", "--unified=0", "--no-color", "--no-ext-diff", base, head)
    if out.returncode: sys.exit(f"fewer_checks: {out.stderr.strip()}")
    body = False
    for l in out.stdout.split("\n"):
        if l.startswith("diff --git "):
            m = re.match(r"diff --git a/(.*) b/(.*)$", l); cur = ["M", m[1] if m else "", m[2] if m else "", [], []]; files.append(cur); body = False
        elif not cur: continue
        elif l.startswith("@@"): n = int(re.search(r"\+(\d+)", l)[1]); body = True
        elif not body:
            if l.startswith("deleted file"): cur[0] = "D"
            elif l.startswith("new file"): cur[0] = "A"
        elif l.startswith("-"): cur[3].append(l[1:])
        elif l.startswith("+"): cur[4].append((n, l[1:])); n += 1
    return files

def look(files):
    files = [f for f in files if not f[2].endswith("fewer_checks_test.py")]  # its made-up changes look like the real thing
    found = []; say = lambda path, line, what: found.append((path, line, what))
    code = lambda ls: [x for x in ls if not COMMENT.match(x[1] if isinstance(x, tuple) else x)]
    hits = lambda rx, ls: [x for x in code(ls) if rx.search(x[1] if isinstance(x, tuple) else x)]
    # comparisons and tests that moved from one test file to another are still there: what the others won counts against what one lost
    spare = {rx: max(0, sum(len(hits(rx, f[4])) - len(hits(rx, f[3])) for f in files if TEST.search(f[2]) and f[0] != "D" and len(hits(rx, f[4])) > len(hits(rx, f[3])) and hits(rx, f[3]) == [])) for rx in (CASE, COMPARE)}
    for st, old, new, gone, came in files:
        if BUILD.search(new) and st == "M":  # a new workflow has nothing to compare with
            was = [x.strip() for x in hits(MIND, gone)]
            for n, x in hits(MIND, came):
                if x.strip() not in was: say(new, n, f"a failure no longer counts here: {x.strip()[:90]}")
            if len([x for x in gone if re.search(r"gradlew.*test|_test\b", x)]) > len([x for _, x in came if re.search(r"gradlew.*test|_test\b", x)]): say(new, 1, "a step that ran tests is gone")
        if SKIPLIST.search(new) and st != "D":
            more = [x for _, x in came if x.strip() and not x.startswith("#")]
            if len(more) > len([x for x in gone if x.strip() and not x.startswith("#")]): say(new, came[0][0], f"more is left out of the check: {', '.join(more)[:90]}")
        if not TEST.search(old) or st == "A": 
            if st == "A" and TEST.search(new):
                for n, x in hits(ALWAYS, came): say(new, n, f"always true: {x.strip()[:90]}")
            continue
        n0 = came[0][0] if came else 1
        if st == "D":
            if hits(CASE, gone) or hits(COMPARE, gone): say(old, 0, f"test file deleted ({len(hits(CASE, gone))} tests, {len(hits(COMPARE, gone))} comparisons)")
            continue
        for rx, what in ((CASE, "tests"), (COMPARE, "comparisons")):
            a, b = hits(rx, gone), hits(rx, came)
            less = len(a) - len(b)
            if less <= 0: continue
            if spare[rx] >= less: spare[rx] -= less; continue
            say(new, n0, f"{less} fewer {what}, for example: {next((x for x in a if x.strip() not in [y.strip() for _, y in came]), a[0]).strip()[:90]}")
        if len(hits(OFF, came)) > len(hits(OFF, gone)): say(new, hits(OFF, came)[0][0], f"a test is switched off: {hits(OFF, came)[0][1].strip()[:90]}")
        for n, x in hits(ALWAYS, came): say(new, n, f"always true: {x.strip()[:90]}")
    return found

def main():
    a = sys.argv[1:]; head = a[1] if len(a) > 1 else "HEAD"
    base = a[0] if a else next((r for r in ("origin/master", "origin/main") if git("rev-parse", "-q", "--verify", r).returncode == 0), None)
    if not base: sys.exit("fewer_checks: no origin/master or origin/main here, name the commit to compare with")
    if len(a) < 2: base = git("merge-base", base, head).stdout.strip() or base
    found = look(changes(base, head))
    for path, line, what in found: print(f"{path}{':%d' % line if line else ''}: {what}")
    if not found: print("no fewer checks than before")
    sys.exit(3 if found else 0)

if __name__ == "__main__": main()
