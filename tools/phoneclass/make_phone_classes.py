#!/usr/bin/env python3
"""Builds phone-classes.json: the starting phone class (high / mid / low) per chip.

X8 step 1 (Dec 19): a starting list from public benchmark averages, anchored on two real phones:
the Galaxy S25 Ultra (Snapdragon 8 Elite, SM8750) plays well at 60 fps = high, and a Redmi Note 12
(Snapdragon 685 / 4 Gen 1) swung between 7 and 100 fps until it went to 30 fps = low.

Scores (Notebookcheck smartphone benchmark lists, averages, read Dec 19 2026):
  cpu = Geekbench 5 single-core. RimWorld's simulation runs on one thread, so the fastest core
        matters more than the core count.
  gpu = GFXBench 3.1 Manhattan ES 3.1 offscreen (1080p) fps.
A row marked "est" has no Notebookcheck average yet; its number is an estimate from the same GPU
family and should be replaced by real runs first.

noBc: Mali / Immortalis / PowerVR GPUs have no BC texture formats, so the game's textures are
converted on the CPU when they load (vulkan_wrapper bc_convert). Those chips must clear the cut-offs
by LEAN (20 %) more.

Step 3 (weekly): the Discord bot ranks chips from beta runs (discord/data/phone-class-suggestions.json).
Apply a change by adding it to OVERRIDES below with the reason, bump VERSION, run this script and
hand the file to the Website thread. The app only reads "soc", "class", "ram" and "tricks".

X10 (Dec 21): TRICKS_OFF below turns one of our speedups off, for some chips or for everyone, without
a new build. Phones look for a new list once a day. It can only turn things off. Same steps: edit,
bump VERSION, run, hand over.

Usage: python3 make_phone_classes.py [out.json]   (default: app/src/main/assets/phone-classes.json)
"""
import json, os, sys

VERSION = 2
DATE = "2026-12-26"

HIGH_CPU, HIGH_GPU = 1300, 140   # 8+ Gen 1 is the slowest chip that still counts as high
LOW_CPU, LOW_GPU = 700, 40       # below either: low (Snapdragon 695 / 4 Gen 1 / Helio G99 class)
LEAN = 1.2                       # noBc chips need 20 % more

# soc ids (Build.SOC_MODEL, upper case), name, gpu, cpu score, gpu score, noBc, note
NBC = "Notebookcheck"
CHIPS = [
    # ---- Qualcomm ----
    (["SM8850"], "Snapdragon 8 Elite Gen 5", "Adreno 840", 2428, 360, False, "gpu est"),
    (["SM8845"], "Snapdragon 8 Gen 5", "Adreno 829", 1897, 250, False, "gpu est"),
    (["SM8750"], "Snapdragon 8 Elite", "Adreno 830", 2202, 296, False, "anchor: Galaxy S25 Ultra"),
    (["SM8735"], "Snapdragon 8s Gen 4", "Adreno 825", 1574, 254, False, ""),
    (["SM8650"], "Snapdragon 8 Gen 3", "Adreno 750", 1676, 248, False, ""),
    (["SM8635"], "Snapdragon 8s Gen 3", "Adreno 735", 1449, 176, False, ""),
    (["SM8550", "QCS8550"], "Snapdragon 8 Gen 2", "Adreno 740", 1489, 213, False, ""),
    (["SM8475"], "Snapdragon 8+ Gen 1", "Adreno 730", 1321, 143, False, ""),
    (["SM8450"], "Snapdragon 8 Gen 1", "Adreno 730", 1236, 143, False, ""),
    (["SM8350"], "Snapdragon 888 / 888+", "Adreno 660", 1129, 95, False, ""),
    (["SM8250"], "Snapdragon 865 / 870", "Adreno 650", 910, 88, False, ""),
    (["SM8150"], "Snapdragon 855 / 860", "Adreno 640", 744, 69, False, ""),
    (["SM7750"], "Snapdragon 7 Gen 4", "Adreno 722", 1005, 124, False, ""),
    (["SM7675"], "Snapdragon 7+ Gen 3", "Adreno 732", 1134, 191, False, ""),
    (["SM7635"], "Snapdragon 7s Gen 3", "Adreno 710", 883, 53, False, ""),
    (["SM7550"], "Snapdragon 7 Gen 3", "Adreno 720", 874, 84, False, ""),
    (["SM7475"], "Snapdragon 7+ Gen 2", "Adreno 725", 1225, 137, False, ""),
    (["SM7450"], "Snapdragon 7 Gen 1", "Adreno 644", 786, 65, False, ""),
    (["SM7435"], "Snapdragon 7s Gen 2", "Adreno 710", 788, 53, False, ""),
    (["SM7350"], "Snapdragon 780G", "Adreno 642", 809, 65, False, ""),
    (["SM7325"], "Snapdragon 778G / 782G", "Adreno 642L", 787, 57, False, ""),
    (["SM7250"], "Snapdragon 765G", "Adreno 620", 606, 37, False, ""),
    (["SM7225"], "Snapdragon 750G", "Adreno 619", 643, 34, False, ""),
    (["SM7150"], "Snapdragon 730G / 732G", "Adreno 618", 547, 30, False, ""),
    (["SM7125"], "Snapdragon 720G", "Adreno 618", 567, 30, False, ""),
    (["SM6650"], "Snapdragon 6 Gen 4", "Adreno 810", 800, 62, False, "cpu est"),
    (["SM6475"], "Snapdragon 6 Gen 3", "Adreno 710", 786, 53, False, ""),
    (["SM6450"], "Snapdragon 6 Gen 1", "Adreno 710", 732, 53, False, ""),
    (["SM6375"], "Snapdragon 695 / 6s Gen 3", "Adreno 619", 674, 34, False, ""),
    (["SM6350"], "Snapdragon 690", "Adreno 619L", 600, 26, False, ""),
    (["SM6225"], "Snapdragon 680 / 685", "Adreno 610", 440, 13, False, "anchor: Redmi Note 12 (4G)"),
    (["SM6150"], "Snapdragon 675", "Adreno 612", 486, 15, False, ""),
    (["SM6125"], "Snapdragon 665", "Adreno 610", 311, 13, False, ""),
    (["SM6115"], "Snapdragon 662", "Adreno 610", 309, 13, False, ""),
    (["SM4450"], "Snapdragon 4 Gen 2", "Adreno 613", 687, 20, False, ""),
    (["SM4375"], "Snapdragon 4 Gen 1", "Adreno 619", 642, 34, False, "anchor: Redmi Note 12 (5G)"),
    (["SM4350"], "Snapdragon 480 / 480+", "Adreno 619", 510, 34, False, ""),
    (["SM4250"], "Snapdragon 460", "Adreno 610", 254, 13, False, ""),
    # ---- MediaTek ----
    (["MT6993"], "Dimensity 9500", "Mali-G1-Ultra MC12", 2392, 346, True, ""),
    (["MT6991"], "Dimensity 9400 / 9400+", "Immortalis-G925 MC12", 1870, 315, True, ""),
    (["MT6989"], "Dimensity 9300 / 9300+", "Immortalis-G720 MC12", 1604, 241, True, ""),
    (["MT6985"], "Dimensity 9200 / 9200+", "Immortalis-G715 MC11", 1246, 113, True, ""),
    (["MT6983"], "Dimensity 9000 / 9000+", "Mali-G710 MC10", 1248, 149, True, ""),
    (["MT6899"], "Dimensity 8400", "Mali-G720 MC7", 1160, 188, True, ""),
    (["MT6897"], "Dimensity 8300", "Mali-G615 MC6", 1044, 163, True, ""),
    (["MT6896"], "Dimensity 8200", "Mali-G610 MC6", 1015, 99, True, ""),
    (["MT6895"], "Dimensity 8100", "Mali-G610 MC6", 907, 99, True, ""),
    (["MT6893"], "Dimensity 1200 / 1300 / 8020 / 8050", "Mali-G77 MC9", 833, 78, True, ""),
    (["MT6891"], "Dimensity 1100", "Mali-G77 MC9", 655, 78, True, ""),
    (["MT6886"], "Dimensity 7200", "Mali-G610 MC4", 889, 73, True, ""),
    (["MT6878"], "Dimensity 7300 / 7400", "Mali-G615 MC2", 805, 56, True, ""),
    (["MT6877"], "Dimensity 900 / 920 / 1080 / 7050", "Mali-G68 MC4", 765, 42, True, ""),
    (["MT6855"], "Dimensity 930 / 7020 / 7025", "IMG BXM-8-256", 697, 35, True, "PowerVR"),
    (["MT6853"], "Dimensity 720 / 800U", "Mali-G57 MC3", 599, 28, True, ""),
    (["MT6835"], "Dimensity 6100+ / 6300", "Mali-G57 MC2", 530, 25, True, ""),
    (["MT6833"], "Dimensity 700 / 6020 / 6080", "Mali-G57 MC2", 547, 25, True, ""),
    (["MT6789"], "Helio G99 / G100", "Mali-G57 MC2", 548, 25, True, ""),
    (["MT6781"], "Helio G96", "Mali-G57 MC2", 528, 25, True, ""),
    (["MT6785"], "Helio G90T / G95", "Mali-G76 MC4", 510, 30, True, ""),
    (["MT6769"], "Helio G70 / G80 / G85 / G88", "Mali-G52 MC2", 365, 15, True, ""),
    (["MT6765"], "Helio G35 / G37 / P35", "PowerVR GE8320", 170, 7, True, "PowerVR"),
    (["MT8766"], "MT8766 (tablets)", "PowerVR GE8300", 160, 5, True, "est, PowerVR"),
    # ---- Samsung Exynos ----
    (["S5E9965"], "Exynos 2600", "Xclipse 960", 2139, 333, False, ""),
    (["S5E9955"], "Exynos 2500", "Xclipse 950", 1687, 268, False, ""),
    (["S5E9945"], "Exynos 2400 / 2400e", "Xclipse 940", 1560, 230, False, ""),
    (["S5E9925"], "Exynos 2200", "Xclipse 920", 1150, 125, False, ""),
    (["S5E9840"], "Exynos 2100", "Mali-G78 MP14", 1100, 83, True, ""),
    (["S5E8855"], "Exynos 1580", "Xclipse 540", 1020, 85, False, ""),
    (["S5E8845"], "Exynos 1480", "Xclipse 530", 891, 67, False, ""),
    (["S5E8835"], "Exynos 1380", "Mali-G68 MP5", 783, 52, True, ""),
    (["S5E8825"], "Exynos 1280", "Mali-G68 MP4", 740, 42, True, ""),
    (["S5E8535"], "Exynos 1330", "Mali-G68 MP2", 729, 24, True, ""),
    (["S5E3830"], "Exynos 850", "Mali-G52 MP1", 178, 9, True, ""),
    # ---- Google Tensor (Android reports a code name or the marketing name) ----
    (["GS101", "TENSOR"], "Tensor G1", "Mali-G78 MP20", 1041, 65, True, ""),
    (["GS201", "TENSOR G2"], "Tensor G2", "Mali-G710 MP7", 1049, 97, True, ""),
    (["ZUMA", "TENSOR G3"], "Tensor G3", "Mali-G715 MP7", 1267, 135, True, ""),
    (["ZUMAPRO", "TENSOR G4"], "Tensor G4", "Mali-G715 MP7", 1374, 135, True, ""),
    (["LAGA", "TENSOR G5"], "Tensor G5", "IMG DXT-48-1536", 1633, 183, True, "PowerVR"),
]

# Weekly changes from real runs: soc id -> (class, why). Helio G99 stays low: 46 to 57 fps on 4 phones is
# too close, and the app moves a phone up by its own games anyway (AutoPreset, from the beta after 6).
OVERRIDES = {
    "MT6897": ("high", "Dec 26: 5 phones, the 3 whose player picked a faster preset ran at 46 to 87 fps"),
    "MT6899": ("high", "Dec 26: faster than MT6897 in both scores, see there"),
    "SM7675": ("high", "Dec 26: faster than MT6897 in both scores, see there"),
}


# Speedups turned off through the list (X10). Names = premium/Tricks.java; the app ignores others.
# "offFor": soc ids as above, or "off": True for everyone. "why" is for us. For example:
#   "pacing": {"offFor": ["SM6225"], "why": "Jan 3: 2 phones, more late frames"},
TRICK_NAMES = ("pacing", "adpf", "bigcores", "pipecache", "heat", "sounds", "pools", "heaptidy", "awaymemory", "memberlists", "roomguard", "autopreset", "keptprofile", "firstlist")
TRICKS_OFF = {}


def tricks():
    for name, t in TRICKS_OFF.items():
        if name not in TRICK_NAMES:
            sys.exit("unknown speedup %r: the app would ignore it (known: %s)" % (name, ", ".join(TRICK_NAMES)))
        if set(t) - {"off", "offFor", "why"} or not (t.get("off") is True or t.get("offFor")):
            sys.exit("%s: needs off: True or offFor: [soc ids]" % name)
        if isinstance(t.get("offFor", []), str):
            sys.exit("%s: offFor must be a list" % name)
    return TRICKS_OFF


def by_score(cpu, gpu, no_bc):
    lean = LEAN if no_bc else 1.0
    if cpu >= HIGH_CPU * lean and gpu >= HIGH_GPU * lean:
        return "high"
    if cpu < LOW_CPU or gpu < LOW_GPU * lean:
        return "low"
    return "mid"


def build():
    rows = []
    for ids, name, gname, cpu, gpu, no_bc, note in CHIPS:
        score = by_score(cpu, gpu, no_bc)
        row = {"soc": ids, "name": name, "gpuName": gname, "cpu": cpu, "gpu": gpu}
        if no_bc:
            row["noBc"] = True
        row["byScore"] = score
        cls, why = score, ""
        for i in ids:
            if i in OVERRIDES:
                cls, why = OVERRIDES[i]
        row["class"] = cls
        if why:
            row["why"] = why
        row["src"] = NBC + (" (" + note + ")" if note else "")
        rows.append(row)
    return {
        "version": VERSION,
        "date": DATE,
        "about": "Starting phone class per chip for Rimverse Mobile. The app matches Build.SOC_MODEL "
                 "against soc and uses class; memory still decides first (6 GB or less is low, "
                 "high needs 8 GB). Chips not listed use the app's built-in rules.",
        "scores": {
            "cpu": "Geekbench 5 single-core, Notebookcheck average",
            "gpu": "GFXBench 3.1 Manhattan ES 3.1 offscreen fps, Notebookcheck average",
        },
        "cutoffs": {
            "high": {"cpu": HIGH_CPU, "gpu": HIGH_GPU},
            "low": {"cpu": LOW_CPU, "gpu": LOW_GPU},
            "noBcLean": LEAN,
        },
        "ram": {"lowMaxGb": 6, "highMinGb": 8},
        "tricks": tricks(),
        "chips": rows,
    }


if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "..", "..", "app", "src", "main", "assets", "phone-classes.json")
    data = build()
    with open(out, "w") as f:
        json.dump(data, f, indent=1)
        f.write("\n")
    counts = {}
    for r in data["chips"]:
        counts[r["class"]] = counts.get(r["class"], 0) + 1
    print(out, "version", VERSION, counts)
    for r in data["chips"]:
        print("%-6s %-38s cpu %5d gpu %4d%s" % (r["class"], r["name"], r["cpu"], r["gpu"], " noBc" if r.get("noBc") else ""))
