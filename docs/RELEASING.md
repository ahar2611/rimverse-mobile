# Releasing Rimverse Mobile

One release, start to finish. Players get it three ways, all from the same GitHub release: the
app's update checker, the website's Download button, and the Discord post. So the release is made
once, and everything else reads it.

## Before you start

- Everything for this version is merged into `master`, and the master build is green.
- The Rimverse Mobile interface (the mod) has a phone-checked tag, `mod-X.Y.Z`, whose
  `About.xml` says the same `modVersion`. Only a phone-checked mod tag ships to players: the release
  build takes the newest `mod-*` tag, never the mod's `main`.
- The last phone pass ran on a release build of this exact version (feature freeze for that pass).

## 1. Set the version

In `app/build.gradle`, raise `versionCode` (always up, never reused) and set `versionName`
(`0.4.0`, `0.4.1`, ...). Merge that to `master`.

## 2. Write the release notes

Add `docs/release-notes/<versionName>.md` and merge it. The same text is the GitHub release, the
Discord post and the app's What's new card, so:

- Start with one plain sentence, then **3 to 5 short bullets**: the What's new card shows the first
  five top-level bullets, so put the biggest changes first.
- Then any sections you like: what else is new, known issues, how to report a problem.
- Name people as Lanney (and credit others by their public names). End with Ludeon's exact
  disclaimer.
- Don't add the SHA-256 or the mod version: the draft step adds both.

## 3. Build the release

Actions > **Build RimDroid APK** > Run workflow on `master`, with **release** ticked (leave
debuggable off). The run's summary names the mod tag inside, e.g. `mod-0.4.0`. A release build
fails on purpose if there is no `mod-*` tag or its `modVersion` doesn't match.

## 4. Make the draft

Actions > **Draft a release** > Run workflow:

- `run_id`: the number at the end of the build run's address
- `tag`: `v` + versionName, e.g. `v0.4.0`
- `title`: empty gives "Rimverse Mobile 0.4.0" (the first one is called "Rimverse Mobile 0.4.0
  Public beta")
- `prerelease`: off for players; on for a beta build (only players with Get beta updates on see it,
  posted to #beta-builds)

It refuses a build that isn't a successful release run of `master`, isn't signed with the Rimverse
Mobile key, is debuggable, has the wrong version, or carries the mod's `main` instead of a tag. It
then makes a **draft** with the file `Rimverse-Mobile-<version>.apk`, its `.sha256`, and the notes
plus the mod version and the SHA-256.

## 5. Publish

**First release only (v0.4.0): keep it silent.** The first release goes out without a Discord
post; the post comes later, on promo day. Right before you press Publish, switch the post off:

```
gh api -X PUT repos/ahar2611/rimverse-mobile/actions/workflows/discord-release.yml/disable
```

On promo day, switch it back on and post by hand:

```
gh api -X PUT repos/ahar2611/rimverse-mobile/actions/workflows/discord-release.yml/enable
gh api -X POST repos/ahar2611/rimverse-mobile/actions/workflows/discord-release.yml/dispatches \
  -f ref=master -f inputs[tag]=v0.4.0
```

(Or Actions > **Discord release post** > Enable workflow, then Run workflow with tag `v0.4.0`.)
The app's update check and the website's Download button still go live at Publish; that is fine.
Later releases leave the post switched on.

Open Releases, read the draft, and press **Publish**. Nothing reaches players before this.
Publishing then:

- posts it to Discord (`discord-release.yml`: #releases and #changelog, or #beta-builds), unless
  the post is switched off (first release);
- shows "Update ready" in the app within 6 hours (sooner when the app is opened after that);
- moves the website's Download button to it.

## 6. After

- Install it from the website on a phone that had the previous version: it updates in place, and
  colonies and settings stay.
- Check the Discord post went out (not for the silent first release). If it didn't: Actions > **Discord release post** > Run workflow
  with the tag.
- Tag nothing else: the version lives in `app/build.gradle` and the release tag.

## Throwaway test releases

For update-checker tests, build with `test_version` (e.g. `0.4.0-test.1`) and a lower
`test_version_code`, write no new notes (the `0.4.0` notes are used), and draft it with tag
`v0.4.0-test.1` and prerelease on. The website skips `-test` tags. Delete the release and its tag
afterwards.

## If something is wrong after publishing

Don't delete a published release that players may have installed. Fix it, raise the version, and
release again. Edit the notes in place if only the text was wrong.

To stop the app offering a bad update while the fix is made, edit that release and tick
**Set as a pre-release**. The stable update check reads only the latest full release, so it goes
back to offering the previous one. Players already on the bad version keep it until the fix lands.
Never delete it.
