# Launcher screens, checked in the cloud

After every green build of a pull request or of `master`, GitHub's servers open the launcher on
Android emulators, walk through its screens and photograph them. No PC and no phone needed.
Files: `.github/workflows/launcher-screens.yml`, `tools/screens/`, and `TextFitAudit` in the app.

## What you see

A commit status called **Launcher screens**. Its text says what was found, its link leads to the run
with the report; the pictures are the run's artifact `launcher-screens-...` (30 days).

- **Red**: the app crashed or stopped responding, or a screen didn't open or stayed empty. Don't merge.
- **Green**: every screen opened. Read the text anyway: it counts texts that are cut off now and
  weren't on master, and screens that look different (`changed-*.jpg`, master left, the change right).
- **Green with "NOT CHECKED" or "NOT FULLY CHECKED"**: the check itself broke. It says nothing about
  the launcher. Run it again by hand.

The status comes some minutes after the build. The run itself always ends green, because GitHub sends
an email for every red run. Changes that don't touch the launcher aren't walked through.

GitHub gives us 20 machines at once for everything, so the walks share five emulators, and only the newest build
of a branch is looked at. An older one says "A newer build is checked instead". On master the newest build
covers every change since the last commit that was checked.

## What is looked at

- A big phone and a small one, both with Android 15, and one with Android 11, the oldest the app runs on. The Android 13
  emulator on these servers can't run the launcher (it has no translation for phone apps), so Android 13 still needs the PC.
- First start, beta welcome, Home, Colonies, Mods, Store, Settings, Storage, Thrumbo, Report,
  our own Workshop (the list, its filters, a mod's page, what Add asks), Steam's page behind "Open on Steam",
  Add a game copy, the card after a crash. Upright and wide. Wide only: the picture while the game starts,
  with each of its steps (a made-up start, the game itself never runs here).
- On pages with Steam's words in them only texts of ours count as cut off.
- The walk waits until the emulator reaches Steam. If Steam doesn't answer, the status says so; it isn't a problem of ours.
- English, German and Japanese, the last two with 1.3x text, and every language whose texts changed. English also with
  0.8x text, the smallest some phones offer: beta 7 closed there.
- One more walk presses buttons (`tools/screens/actions.py`): presets, the tip for Balanced, clearing storage, What's new, icon
  shortcuts, a shared mod list, a save's mods, the website link, the card after a crash, the phone test's sheets, the widget, and pages at
  the largest text. A button check that fails is said and stays green.

Not looked at: the lower part of sheets, the game itself, touch feel, speed, animations (they are off, so that pictures can be
compared), and anything behind a Steam or GOG sign-in.

## Rules

- This repository is public, and so are the pictures. The game folder is made up by
  `tools/screens/standin.py`. No RimWorld file, real mod list, sign-in or key may be added.
- The emulator can reach Steam's servers for news and the Workshop and nothing else. So a check never counts as
  a phone that opened the app and never sends a report. The check stops if it can reach our bot or site.
- Forks' pull requests are not run.
- Screens that offer Steam's sign-in are photographed offline, so no sign-in code is ever in a picture.
- The Steam sign-in shows three pages: the form, "Is this safe?" and the page with the code (offline, so it says that
  Steam can't be reached). Its later steps have no walk; `TextFitAudit` opens them with `--es ask CODE` (Steam Guard) and
  `--es ask APPROVE` (a yes in the Steam app), without an account. `--es ask SIGNED` goes on as if the sign-in had worked,
  up to the question about mobile data; nothing is downloaded, because there is no account.

## By hand

Actions > Launcher screens > Run workflow, with the number of a build run. `langs: all` walks through
all 27 languages (each four languages get their own emulator). `only: actions` presses the buttons and nothing else, `only: en:up:1.0`
is one walk; these set no status.
