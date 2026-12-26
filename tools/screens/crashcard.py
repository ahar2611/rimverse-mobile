#!/usr/bin/env python3
"""One-off: the card after a crash of the launcher itself, and a page that fails without closing the app.

--steps, ";" between them: <what>:<lang>:<up|wide>:<font>:<size>:<density>
what: crash   Android makes the app crash, it is opened again, the card is closed, no second card
      native  the same with a crash in native code
      mods, mods-list, settings, colonies, store, storage   this page fails once
"""
import os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import modspage
from check import PKG

KEPT = "files/launcher-crash.txt"


class Card(modspage.Page):

    def has(self, *what):
        said = [w[0] for w in self.words()]
        return all(any(x in t for t in said) for x in what), said

    def one(self, n, step):
        what, lang, way, font, size, density = step.split(":")
        tag = "%d-%s-%s-%s-%s" % (n, what, lang, way, font)
        self.sh("wm density " + density)
        self.a.size = size
        self.spots = {}
        self.look(tag, lang, way, font)
        self.new_phone()
        self.stand_in()
        self.prefs(pd_beta_welcome_shown=True, pd_share_device_results=False, pd_played_mods_told=True, pd_data_ask=False)
        self.start(wait=9)
        self.back_home()
        self.start(wait=3)
        if what in ("crash", "native"):
            self.tap("pd_nav_mods")
            time.sleep(4)
            pid = self.pid()
            self.sh("am crash " + PKG if what == "crash" else "kill -SEGV " + pid, check=False)
            time.sleep(6)
            self.fact("%s: pid %s, then %s; kept: %s; %s" % (tag, pid, self.pid(), self.app("head -n 1 " + KEPT, check=False), self.ended()))
            self.shot(tag + "-0after")
            self.sh("input keyevent KEYCODE_HOME")
            time.sleep(1)
            self.start(wait=9)
            self.shot(tag + "-1card")
            self.fact("%s: sheets %s, words %s" % (tag, self.sheets(), [w[0][:60] for w in self.words()][:12]))
            self.sh("input keyevent KEYCODE_BACK")
            time.sleep(4)
            self.shot(tag + "-2closed")
            self.stop()
            self.start(wait=8)
            self.fact("%s: opened again, sheets %s; file left: %s" % (tag, self.sheets(), self.app("ls " + KEPT, check=False) or "none"))
            self.shot(tag + "-3again")
        else:
            page = what.split("-")[0]
            pid = self.pid()
            self.app("cat > files/pretend-fail", stdin=what.encode())
            self.tap("pd_nav_" + page)
            time.sleep(5)
            self.shot(tag + "-0card")
            self.fact("%s: same app %s, sheets %s, words %s" % (tag, pid == self.pid(), self.sheets(), [w[0][:60] for w in self.words()][:12]))
            self.sh("input keyevent KEYCODE_BACK")
            time.sleep(3)
            self.shot(tag + "-1page")
            there = self.words()
            self.fact("%s: words behind it %s" % (tag, [w[0][:60] for w in there][:12]))
            # "Try again" is the only button above the bottom bar: the one after the page's one line.
            if there:
                self.sh("input tap %d %d" % there[1][1:])
            time.sleep(5)
            self.shot(tag + "-2again")
            self.fact("%s: after Try again %s" % (tag, [w[0][:40] for w in self.words()][:8]))
            self.stop()
            self.start(wait=8)
            self.fact("%s: opened again, sheets %s; file: %s" % (tag, self.sheets(), self.app("ls " + KEPT, check=False) or "none"))
        # The report itself can't leave this phone: what it tried is in the log.
        self.crashes(tag)


if __name__ == "__main__":
    modspage.main(Card)
