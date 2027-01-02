# Checks on a lab's phones (Firebase Test Lab)

For phones we don't have, above all weaker ones and ones with a Mali graphics chip. Nobody can tap there,
so a run has to play by itself. Real phones: 5 runs a day without billing, at most 45 minutes each (one
phone = one run). Test Lab closes on September 30, 2027.

## Does the launcher open?

A Robo test needs nothing in the app: it taps around by itself and keeps a video, screenshots and the log.

    gcloud firebase test android run --type robo --app Rimverse-Mobile-<version>.apk \
      --device model=<id>,version=<api>,orientation=portrait --timeout 3m --no-auto-google-login

`gcloud firebase test android models list --filter="form=PHYSICAL"` names the phones.

## Does the game run, and how well?

Only in Rimverse Test (`-PtestApp=true`): `TestLoopActivity` answers Test Lab's game loop start. It unpacks
`/data/local/tmp/rimverse-game.zip` into the app, opens the newest save in it, plays 180 seconds (1x, 3x,
3x zoomed out; `TestRun`) and closes the game. Then it starts the game once more with the same save, for 60
seconds: the first start after an install writes files that later ones only read, so the second is what players
mostly see. The result file holds both, each with its memory.log (what the memory
was made of, and what the clean-ups in the background gave back) and its whole Player.log. One line a second goes to the log (tag `RimverseTest`) and into
the result file: frame rate, stutters, speed, memory, swap, free memory, heat.

    gcloud firebase test android run --type game-loop --app Rimverse-Test-<version>.apk \
      --other-files /data/local/tmp/rimverse-game.zip=rimverse-game.zip \
      --directories-to-pull /sdcard/Android/data/com.rimverse.mobile.test/files \
      --device model=<id>,version=<api>,orientation=landscape --timeout 45m

Each start ends with another app over the game (`TestAwayActivity`, 40 seconds, 400 MB in a process of its own) and
20 seconds back in the game: does the phone keep it, and how much memory does it hold meanwhile ("away" and "back" in the
seconds)? If the phone closed it, the result says so under PROBLEM. To compare two settings in one run, put a file
`test-env.txt` at the top of either zip: line 1 is the first start's environment (`RIMVERSE_AWAY_MEMORY=0`), line 2
the second's.

`RIMVERSE_TEST_OPEN=1` in such a line makes that start open the world and Build too, twice each, after the three speeds
and before it leaves (66 seconds more). The seconds are named `world`, `colony`, `build`, `world 2`, `colony 2`, `build 2`;
how long a first opening holds the game is in the logcat (`RimDroid/clrhooks`: `hitch: ... longest N ms`, one line for each second with a long frame).

`RIMVERSE_TEST_PHONE=quick` (or `full`) makes a start the same as "Test my phone" in the normal app: the small test colony instead of the
package's own, and lines about the picture, the graphics driver's errors and each frame's work. The seconds in `test-play.txt` don't count then.
`RIMVERSE_TEST_COVER=0` beside it leaves out the picture that covers the game, `RIMVERSE_TEST_STOP=20` taps its Stop button after 20 seconds in the colony.

`RIMVERSE_TEST_FAR=1` makes a start play at 3x and zoomed all the way out from its first second in the colony.

`RIMVERSE_TEST_MENU=1` opens no save: the start stays in the main menu for its seconds (the part is called `menu`) and closes, without
another app over it. Starts that open a save go past the menu's planet and stars, whose shaders some graphics drivers break on.
With `RIMVERSE_TEST_PICTURE=1` it keeps one picture, `menu`.

`RIMVERSE_TEST_SIZE=85` draws the game at 85 percent of the screen (72 without the word) and `RIMVERSE_TEST_PRESET=smooth`
plays on that preset (`battery`, `balanced`, `smooth`; the phone's own without the word), each for that start only.
`RIMVERSE_TEST_SLIDES=60` lets a finger slide over the map for the last 60 seconds of a start, at 1x and half zoomed in, every other second:
quick and slow slides, flicks and a rest of 0.9 s, with a place every 8 ms as a phone tells it. The part is called `slides`; the log says
`slide N: ...` before each. For stutters and stops that only a moving finger brings out.

`RIMVERSE_TEST_PICTURE=1` keeps the game's picture as it is drawn, before the phone stretches it: `picture-1-1-map.png` (check, start,
what) at the beginning, `far` zoomed all the way out, and `build` with that panel open if the start has `RIMVERSE_TEST_OPEN=1` too.

`RIMVERSE_SAMPLES=NAME:130` notes for the start's first 130 seconds, a hundred times a second, where every thread of the game is
(`src/testapp/cpp/startwatch.c`), and leaves `samples-NAME.zip` in the pulled folder: which code a start spends its time in on that
phone, and what the thread the player waits for waits for. The start has to play on until then (`test-play.txt`), and it takes a little
longer than others, so don't compare its time.

Every 20 seconds a line `# warmth:` says how warm the battery is and how near Android is to slowing the phone down.

`lab-result.txt` in the pulled folder is the same result file: Test Lab's own stays empty when Android dropped
the launcher's process while the game ran, which phones with 4 GB do.

After the first upload the file can be named by its `gs://` path in the results bucket instead of being sent
again. `model=MediumPhone.arm,version=34` is a virtual phone (10 free runs a day): good for trying the check
itself, but it draws without a graphics chip (0.5 frames a second), so its speed says nothing.

Other mods or another save don't need the game sent again: a second, small file goes over it after unpacking,
`--other-files` with `/data/local/tmp/rimverse-extra.zip=<file>` added after a comma. It is laid out like the big
one: `Mods/<folder>/...`, `unity3d/.../Config/ModsConfig.xml` with the list of mods, `unity3d/.../Saves/<name>.rws`.
The newest save by its date in the zip is the one that opens. Its `<meta>` has to name the same
mods in the same order, otherwise the game asks about them and nobody is there to answer. The phone's log (tag `RimverseTest`) names
the folders in Mods.

`test-play.txt` beside it says how many seconds each start plays, one number a line (180 and 60 without it). As many lines, as many
starts of its own, up to six: one for a check that only wants the first start's memory and time, five for comparing later starts in turns
with other words in each line of `test-env.txt`. No start begins in the run's last 5 of 43 minutes.

## The rest of the time

Test Lab counts runs, not minutes, so after the last check's own starts the run goes on with more of them while they fit (`TestPlan`).
What these are says `test-more.txt` at the top of any zip, the most important first, one start a line: its seconds and its words.

    60 RIMVERSE_TEST_OPEN=1
    60 RIMVERSE_TEST_FAR=1

Without the file it goes on with the world and Build, far out, a sliding finger and the `smooth` preset, with an empty one it
stops after its own starts. Each needs 5 minutes of the 43 left, and as much more as it plays longer than one. Not more than
twelve starts in one check. Give every run `--timeout 45m`, with one check too.

## After a crash

A start whose game went away before the end is done again in the same run, one change at a time: with the same settings, then with
lower graphics (`RIMVERSE_TEST_PRESET=battery RIMVERSE_TEST_SIZE=50`), then with less memory instead
(`RIMVERSE_TEST_PICTURES=smallest`, left out on phones that have the smallest pictures anyway). It stops at the first one that goes
through, and the result says so near its top: `CRASHES: start 1 crashed before the colony, again with the same settings, not with
lower graphics`. One crash a check is looked into, and only in time that the checks after it don't need. The first start is done
again as if the mods were new (`RIMVERSE_TEST_FRESH=1`). One start that goes through is a hint, not proof.

`RIMVERSE_TEST_CRASH=20` closes the game after 20 seconds unless the graphics are lowered: for trying this on a virtual phone.

Under that line stands the list of starts: `OWN` the check's own, `MORE` from `test-more.txt`, `SAME`, `GRAPHICS` and `MEMORY` after a
crash, each with how it ended: `OK`, `CRASH` before the colony (or in the menu), `LATE` in it, `NEVER` = no colony in 12 minutes, or none
3 minutes after the game said its start was over: then a mod's own window waits in the menu. Every start of that package would meet it, so
the check ends there and the next one begins. Such a package needs the mod's setting that says its news were read.

For a video that shows its own numbers put a file `test-hud.txt` at the top of any zip: `fps` is the counter
players can switch on, `full` the whole performance bar (over the colonists at the top). Leave it out for measuring.

## Up to three checks in one run

A check takes 10 to 13 of the 45 minutes, and Test Lab counts runs, not minutes. So one run can do three: put more
extra zips next to the first, `/data/local/tmp/rimverse-extra-2.zip` and `rimverse-extra-3.zip`, and give the run
`--timeout 45m`. Each check has its two starts and begins like a new install: the app's files, caches and settings from
before the first check come back (`FreshApp`), everything the check before added to the game's folder goes, files of the game it
changed are unpacked again (the others stay, which saves up to half a minute), and the phone rests 45 seconds, or up to 4
minutes while it says it is hot. A number that is missing below the highest one is a check of the game alone. All
checks use the same app and the same phone.

The results are `lab-result.txt`, `lab-result-2.txt` and `lab-result-3.txt`; in the log each begins at `Check N of M`.
A check that may not fit into the time left doesn't begin, and the log says so (`PROBLEM: no time left for check N`).
Android's own memory of files read before is still there in the second check, so compare a first start's loading time
only with others in the same place.

The speeds are picked with a finger on Mobile UI's right rail, as a player does: a tap, then a slide past the
last one (it lands on 3x whatever the size of the buttons, but needs a few frames a second). The game's keys 1
to 3 do nothing there. Look at the video to see that 3x is lit before trusting the 3x numbers.

The zip holds what "Game files" in [emulator-game-tests.md](emulator-game-tests.md) lists, with
`unity3d/Ludeon Studios/RimWorld by Ludeon Studios/` (Config and one save in Saves) at its top level. The game
is not ours to pass on: the zip stays private and is deleted after the runs.

The same start on a phone or emulator at hand:

    adb push rimverse-game.zip /data/local/tmp/
    adb shell am start -a com.google.intent.action.TEST_LOOP -t application/javascript \
      -n com.rimverse.mobile.test/com.rimdroid.premium.TestLoopActivity
    adb logcat -s RimverseTest
