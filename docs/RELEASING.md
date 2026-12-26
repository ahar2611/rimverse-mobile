# Releasing Rimverse Mobile

One release, start to finish. Players get it three ways, all from the same GitHub release: the
app's update checker, the website's Download button, and the Discord post. So the release is made
once, and everything else reads it.

## Before you start

- Everything for this version is merged into `master`, and the master build is green.
- **Launcher screens** on that commit is green and says it checked (docs/launcher-screens.md).
- The Rimverse Mobile interface (the mod) has a phone-checked tag, `mod-X.Y.Z`, whose
  `About.xml` says the same `modVersion`. Only a phone-checked mod tag ships to players: the release
  build takes the newest `mod-*` tag, never the mod's `main`.
- **Somebody who didn't write it has read what changed** since the last release, with the riskiest
  parts first: saves, leaving and coming back, starting the game, mod and game updates (Lanney,
  Dec 26). They look for what the tests don't cover: the app closed between two steps, storage
  full, no network, two things at once. What they find is fixed or known before the draft is made.
- The last phone pass ran on a release build of this exact version (feature freeze for that pass).

## A branch of its own

`master` doesn't wait for a release. Once everything a version should hold is merged:

1. Make the branch `<prefix>/release-<versionName>` from `master`, e.g. `lanney/release-0.4.0-beta.7`.
   The part after the slash matters: the draft step takes no other branch. The prefix is free.
2. The version and the notes (steps 1 and 2 below) go onto it, with a pull request into `master`.
3. The last checks run on that branch, and so do **Build Rimverse Mobile APK** and **Draft a
   release**: pick the branch under "Use workflow from" in both. Other work goes on into `master`.
4. A fix that this version needs goes into `master` as always, and is cherry-picked onto the branch.
5. After Publish, merge the pull request, so `master` has the version and the notes.

Releasing from `master` itself still works, but then nothing else may be merged between the last
check and the release build.

## Betas first

Each version goes to beta testers before everyone: `0.4.0-beta.1`, `0.4.0-beta.2`, ... and then
`0.4.0`. A beta is a GitHub pre-release: only players with **Get beta updates** on are offered it,
and its Discord post goes to #beta-builds. A beta build always takes beta updates and doesn't
show the switch, so testers get the next beta and then the full release, which counts as newer
than all its betas. On a full release the switch shows again, off, for players who want to keep
testing; players who leave it off never see betas.

**Small and often (Lanney, Dec 23; after beta 5).** A beta goes out every few days with whatever is
ready. A change that isn't checked in time moves to the next beta; the beta doesn't wait for it.
Lanney still picks when each one goes out.

The only pre-release word is `beta`. The app orders pre-release words alphabetically, so a
`-test` or `-rc` tag would rank against the betas; **Draft a release** refuses any other word.

## 1. Set the version

In `app/build.gradle` set `versionName` and `versionCode`. The code always goes up and is never
reused:

| Build | versionName | versionCode |
| --- | --- | --- |
| Betas | `0.4.0-beta.1`, `0.4.0-beta.2`, ... | 401, 402, ... (400 + N) |
| The release | `0.4.0` | the next multiple of 10 above its betas: 410 (420 after a tenth beta) |
| Next betas | `0.4.1-beta.1`, ... | 411, 412, ... |
| Next release | `0.4.1` | 420, and so on |

Commit that on the release's branch.

## 2. Write the release notes

Add `docs/release-notes/<versionName>.md` on the same branch. A beta without its own file uses the
notes of its version (`0.4.0-beta.2` falls back to `0.4.0.md`); give it its own file when it should
say what changed since the last beta. The same text is the GitHub release, the
Discord post and the app's What's new card, so:

**Keep it short (Lanney's rule from beta.3 on).** Players read only what's important; a long list
of small fixes is too much for the release page and the Discord post.

- **New things and fixes go in separate sections** (Lanney, Dec 20). Layout:
  1. One plain sentence.
  2. `## New`: **3 to 5 short bullets**, biggest first. The What's new card shows the first five
     top-level bullets, so new things come before fixes.
  3. `## Fixes`: 5 bullets or fewer, only fixes players notice or reported (a crash, a setting that
     didn't stick, a language that showed boxes). Leave this section out when there are none.
  4. Then only what matters to players: known issues, and how to report a problem.
- Each bullet is a few words on one line (about 6 words, no commas or "and" lists, no explanation
  after a dash). Fixes say what works now ("Language choice stays after a restart"), not what broke.
- Leave out small fixes and polish (text that fits, tidier spacing, one-tap bugs); the commit history
  keeps them.
- Read it as it will look in Discord: if it needs scrolling, cut it.
- Betas never sound like a major update (Lanney, Dec 19: there will be many). Keep the tone low-key,
  for example "A small beta update: ...", and save big words for the full release.
  Only when Lanney says that a beta is a big one does the first sentence say so (beta.5, Dec 23).
- Speed and memory gains may stand in their own `## Faster` section above `## New`, at most 4 bullets,
  with rough percentages (Lanney, Dec 23). Write only what was measured and is in this build, and name
  the phone below the list. The What's new card shows the first five bullets of the whole text.
- Name people as Lanney (and credit others by their public names). End with Ludeon's exact
  disclaimer.
- Don't add the SHA-256 or the mod version: the draft step adds both.

## 3. Build the release

Actions > **Build Rimverse Mobile APK** > Run workflow on the release's branch, with **release**
ticked (leave debuggable off). The run's summary names the mod tag inside, e.g. `mod-0.4.0`. A
release build fails on purpose if there is no `mod-*` tag or its `modVersion` doesn't match. The
builds GitHub makes on every push to `master` are debuggable test builds (for `adb run-as` on our
own phones): never publish one; the draft step refuses them anyway.

## 4. Make the draft

Actions > **Draft a release** > Run workflow on the same branch:

- `run_id`: the number at the end of the build run's address
- `tag`: `v` + versionName, e.g. `v0.4.0-beta.1` or `v0.4.0`. A `-beta.N` tag is made a
  pre-release by itself.
- `title`: empty gives "Rimverse Mobile 0.4.0 beta 1" for a beta and "Rimverse Mobile 0.4.0" for a
  release

It refuses a build that isn't a successful release run of `master` or of this version's own branch,
isn't signed with the Rimverse Mobile key, is debuggable, has the wrong version, or carries the mod's
`main` instead of a tag. It then makes a **draft** with the file `Rimverse-Mobile-<version>.apk`, its
`.sha256`, and the notes plus the mod version and the SHA-256.

### Virus scan, every release (Lanney, Dec 19 and 20)

Before Publish: Actions > **Virus scan test** > Run workflow with `run_id` = the build run, `tag` =
the draft's tag and `variants` = `full:` (one line). It uploads that exact APK to VirusTotal (needs the
`VT_API_KEY` secret) and lists the verdict in the run summary; check the SHA-256 matches the draft's.
One or two small engines sometimes flag sideloaded apps by mistake, so read the report before linking
it. If it's clean, run Actions > **Add virus scan link** with the tag: it adds the report
(`virustotal.com/gui/file/<sha256>`) to the draft's notes, so the app, the website's notes and the
Discord post carry it. Also put it beside the SHA-256 on rimverse.app. If an engine flags it, don't
link it: run Virus scan test with its default variants to find the part it reacts to.

## 5. Publish

Open Releases, read the draft, and press **Publish**. Nothing reaches players before this.
Publishing then:

- posts it to Discord (`discord-release.yml`: #releases and #changelog, or #beta-builds for a
  beta);
- shows "Update ready" in the app within 2 hours (sooner when the app is opened after that): a
  beta only to players with Get beta updates on;
- moves the website's Download button to it (a full release; betas are linked from #beta-builds).

## 6. After

- Install it from the website on a phone that had the previous version: it updates in place, and
  colonies and settings stay.
- Check the Discord post went out. If it didn't: Actions > **Discord release post** > Run workflow
  with the tag.
- Show the virus scan on rimverse.app: once VirusTotal has scanned this APK (and only once it
  reads 0, Lanney's rule), add a row to the website's `virustotal.json` (project files
  `website/virustotal.json`): `"files": { "<lowercase sha256>": { "release": "<tag>",
  "detections": 0, "engines": <engines>, "checked": "<YYYY-MM-DD>" } }`, then have the website
  redeployed. The Download section shows "VirusTotal: 0/<engines>" for the file it offers.
- Copy the build run's **names-for-crash-traces** file to the project's own files. Without it a crash
  trace from this release can't be read, and GitHub deletes it after 90 days
  (tools/crash-trace/README.md).
- Tag nothing else: the version lives in `app/build.gradle` and the release tag.

## Testing the update checker

Don't publish throwaway releases any more: beta testers' phones would be offered them and Discord
would post them. On a debuggable build, put a fake GitHub answer in the app's
`files/update-test.json` instead (`AppUpdate.testRelease`), and the check reads that.

## If something is wrong after publishing

Don't delete a published release that players may have installed. Fix it, raise the version, and
release again. Edit the notes in place if only the text was wrong.

To stop the app offering a bad update while the fix is made, edit that release and tick
**Set as a pre-release**. The stable update check reads only the latest full release, so it goes
back to offering the previous one. Players already on the bad version keep it until the fix lands.
Never delete it.

## Mod updates between launcher releases (Mobile UI channel)

A new phone-checked mod tag doesn't need a new launcher. Within the hour, the **Mobile UI channel**
workflow builds that tag into `RimWorldMobileUI.zip` (the same folders the APK bundles, never
`Source`), keeps it on the `mobile-ui-channel` branch, and names it in `downloads/mobile-ui.json`.
Launchers whose APK carries a mod tag check that file every 2 hours and use the zip when it's newer
than their own copy (`MobileUiUpdate`). A downloaded copy that twice ends without the mod's INIT is
dropped on that phone, which goes back to the APK's copy.

- A mod that needs a newer launcher: put its versionCode (e.g. `405`) in a `LAUNCHER_MIN` file at
  the mod repository's root before tagging, or give `min_launcher` when running the workflow by
  hand. Without either it goes to every launcher (the native bridge already lets each side use only
  what both know).
- A bad mod tag: run the workflow by hand with the last good `tag`. That pins the channel (the
  hourly run leaves it) and phones drop the newer download. Or tick `pull`: every phone goes back to
  the mod inside its launcher. A run with everything empty publishes the newest tag and lifts both.
- Never edit `downloads/mobile-ui.json` or the `mobile-ui-channel` branch by hand.
