#!/usr/bin/env python3
"""shaders.py OUT GLSLC: pow.glsl in its ways and full.glsl as numbers in a C header."""
import struct, subprocess, sys
out, glslc = sys.argv[1], sys.argv[2]
def words(file, stage, *d):
    b = subprocess.run([glslc, "--target-env=vulkan1.1", "-fshader-stage=" + stage, *d, file, "-o", "-"], check=True, capture_output=True).stdout
    return ",".join("0x%xu" % w for w in struct.unpack("<%dI" % (len(b) // 4), b))
with open(out, "w") as f:
    f.write("static const uint32_t kFull[] = {%s};\n" % words("full.glsl", "vertex"))
    for name, stage, d in (("kPs", "fragment", ["-DPIXEL"]), ("kCs", "compute", [])):
        for way in range(4): f.write("static const uint32_t %s%d[] = {%s};\n" % (name, way, words("pow.glsl", stage, "-DWAY=%d" % way, *d)))
        f.write("static const uint32_t* const %s[] = {%s};\n" % (name, ", ".join("%s%d" % (name, w) for w in range(4))))
        f.write("static const size_t %sN[] = {%s};\n" % (name, ", ".join("sizeof %s%d" % (name, w) for w in range(4))))
