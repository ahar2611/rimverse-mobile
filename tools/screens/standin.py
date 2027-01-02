#!/usr/bin/env python3
"""A made-up game folder, so the launcher shows its real pages without RimWorld.

Every file is written here: a few empty files with the names the launcher looks for, our own
About.xml texts, two tiny saves and drawn pictures. Nothing of the game is in it, and it can't start.

    python3 tools/screens/standin.py standin.tar [the emulator's time in seconds]

The tar holds files/instances/RimWorld/... , to unpack in the app's data folder (adb run-as).
"""
import io, os, sys, tarfile, time

from PIL import Image, ImageDraw

GAME = "files/instances/RimWorld/"
USER = GAME + "unity3d/Ludeon Studios/RimWorld by Ludeon Studios/"


def about(name, package, author="Launcher check", extra=""):
    return ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModMetaData>\n<packageId>%s</packageId>\n<name>%s</name>\n"
            "<author>%s</author>\n<supportedVersions><li>1.7</li></supportedVersions>\n"
            "<description>A stand-in for launcher checks.</description>\n%s</ModMetaData>\n" % (package, name, author, extra))


def save(colony, day, teller, mods):
    ids = "".join("<li>%s</li>" % m for m, _ in mods)
    names = "".join("<li>%s</li>" % n for _, n in mods)
    steam = "".join("<li>0</li>" for _ in mods)
    return """<?xml version="1.0" encoding="utf-8"?>
<savegame>
<meta>
<gameVersion>1.7.5041 rev1</gameVersion>
<modIds>%s</modIds>
<modSteamIds>%s</modSteamIds>
<modNames>%s</modNames>
</meta>
<game>
<tickManager>
<ticksGame>%d</ticksGame>
</tickManager>
<storyteller>
<def>%s</def>
</storyteller>
<allFactions>
<li>
<def>PlayerColony</def>
<name>%s</name>
</li>
</allFactions>
</game>
</savegame>
""" % (ids, steam, names, day * 60000, teller, colony)


def picture(ground, seed):
    im = Image.new("RGB", (640, 360), ground)
    d = ImageDraw.Draw(im)
    for i in range(60):   # a few huts and trees, always the same ones
        x, y = (i * 97 + seed * 31) % 640, (i * 53 + seed * 17) % 360
        if i % 5:
            d.ellipse((x, y, x + 14, y + 14), fill=(52, 88, 48))
        else:
            d.rectangle((x, y, x + 54, y + 36), fill=(120, 92, 66), outline=(70, 52, 38), width=4)
    out = io.BytesIO()
    im.save(out, "JPEG", quality=85)
    return out.getvalue()


def main():
    now = int(sys.argv[2]) if len(sys.argv) > 2 else int(time.time())
    core = [("ludeon.rimworld", "Core"), ("brrainz.harmony", "Harmony")]
    files = {
        "RimWorld.dll": b"", "RimWorld.runtimeconfig.json": b"{}", "Assembly-CSharp.dll": b"", "Assets.zip": b"",
        "Version.txt": "1.7.5041 rev1",
        "Data/Core/About/About.xml": about("Core", "ludeon.rimworld"),
        "Data/Royalty/About/About.xml": about("Royalty", "ludeon.rimworld.royalty"),
        "Data/Biotech/About/About.xml": about("Biotech", "ludeon.rimworld.biotech"),
        "Mods/ShortName/About/About.xml": about("Lamps", "check.lamps"),
        "Mods/LongName/About/About.xml": about("Expanded Workshop Furniture and Decorations (Continued)", "check.furniture"),
        "Mods/Needs/About/About.xml": about("Needs another mod", "check.needs", extra=(
            "<modDependencies><li><packageId>check.missing</packageId><displayName>A missing mod</displayName></li>"
            "</modDependencies>\n")),
    }
    film = os.environ.get("FILM")   # pictures for the install video: no colonies yet, then with one mod added
    if film:
        files = {k: v for k, v in files.items() if not k.startswith("Mods/")}
        if film == "after":
            files["Mods/2023507013/About/About.xml"] = about("Vanilla Expanded Framework", "OskarPotocki.VanillaFactionsExpanded.Core", "Oskar Potocki, xrushha, Taranchuk")
            files["Mods/1718190143/About/About.xml"] = about("Vanilla Furniture Expanded", "VanillaExpanded.VFECore", "Oskar Potocki, Atlas", extra=(
                "<modDependencies><li><packageId>OskarPotocki.VanillaFactionsExpanded.Core</packageId><displayName>Vanilla Expanded Framework</displayName></li></modDependencies>\n"))
    if film in ("signed", "synced"):   # all five expansions
        for n in ("Ideology", "Anomaly", "Odyssey"):
            files["Data/%s/About/About.xml" % n] = about(n, "ludeon.rimworld." + n.lower())
    files = {GAME + k: v for k, v in files.items()}
    if film == "synced":   # a colony from the PC
        files[USER + "Saves/New Hope.rws"] = save("New Hope", 412, "CassandraClassic", core)
        files[USER + "RimDroid/SaveInfo/New Hope.properties"] = "colonists=11\n"
        files[USER + "RimDroid/last-session.properties"] = "colony=New Hope\nday=Day 413\ncolonists=11\n"
    if not film:
        files[USER + "Saves/New Tidewater.rws"] = save("New Tidewater", 60, "CassandraClassic", core + [("check.lamps", "Lamps")])
        files[USER + "Saves/Autosave-1.rws"] = save("The Long Winter Settlement", 214, "RandyRandom", core)
        info = USER + "RimDroid/SaveInfo/"
        files[info + "New Tidewater.jpg"] = picture((104, 116, 70), 1)
        files[info + "New Tidewater.properties"] = "colonists=5\n"
        files[info + "Autosave-1.jpg"] = picture((206, 214, 222), 7)
        files[info + "Autosave-1.properties"] = "colonists=11\n"
        files[USER + "RimDroid/last-session.properties"] = "colony=New Tidewater\nday=Day 61\ncolonists=5\n"
    files[USER + "Config/ModsConfig.xml"] = (
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<ModsConfigData>\n<version>1.7.5041 rev1</version>\n<activeMods>\n"
        + "".join("<li>%s</li>\n" % m for m in ("brrainz.harmony", "ludeon.rimworld", "ludeon.rimworld.royalty",
                                               "ludeon.rimworld.biotech", *(("ludeon.rimworld.ideology", "ludeon.rimworld.anomaly", "ludeon.rimworld.odyssey") if film in ("signed", "synced") else ()), *(("check.lamps", "check.furniture") if not film else
                                               ("oskarpotocki.vanillafactionsexpanded.core", "vanillaexpanded.vfecore") if film == "after" else ())))
        + "</activeMods>\n<knownExpansions>\n<li>ludeon.rimworld.royalty</li>\n<li>ludeon.rimworld.biotech</li>\n"
          "<li>ludeon.rimworld.ideology</li>\n<li>ludeon.rimworld.anomaly</li>\n<li>ludeon.rimworld.odyssey</li>\n</knownExpansions>\n</ModsConfigData>\n")

    with tarfile.open(sys.argv[1], "w", format=tarfile.USTAR_FORMAT) as tar:
        for name, data in sorted(files.items()):
            data = data.encode("utf-8") if isinstance(data, str) else data
            t = tarfile.TarInfo(name)
            t.size, t.mode = len(data), 0o600
            # The newest colony was saved two hours ago, the other one three days ago.
            t.mtime = now - (3 * 86400 if "Autosave" in name else 2 * 3600)
            tar.addfile(t, io.BytesIO(data))


if __name__ == "__main__":
    main()
