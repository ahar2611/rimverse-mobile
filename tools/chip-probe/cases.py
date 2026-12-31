#!/usr/bin/env python3
"""cases.py OUT SHADER-TOOLS: small shaders of our own, each with one more or one less of what an engine's shaders do.

Written for one question: which instruction does the shader compiler of PowerVR GE8320 phones break on? The vertex shader
turns a point of the sky by the object's matrix, takes the camera's place away and projects it; the pixel shader reads one
picture. Every case is the whole thing with one part done another way."""
import os, struct, subprocess, sys

OUT, TOOLS = sys.argv[1], sys.argv[2]
os.makedirs(OUT, exist_ok=True)

TYPES = """
 %void = OpTypeVoid
 %fnv = OpTypeFunction %void
 %f = OpTypeFloat 32
 %v2 = OpTypeVector %f 2
 %v3 = OpTypeVector %f 3
 %v4 = OpTypeVector %f 4
 %m4 = OpTypeMatrix %v4 4
 %m3 = OpTypeMatrix %v3 3
 %i = OpTypeInt 32 1
 %i0 = OpConstant %i 0
 %i1 = OpConstant %i 1
 %i2 = OpConstant %i 2
 %i3 = OpConstant %i 3
 %f0 = OpConstant %f 0
 %f1 = OpConstant %f 1
 %Frame = OpTypeStruct %v4 %m4 %m4
 %pFrame = OpTypePointer Uniform %Frame
 %View = OpTypeStruct %m4
 %pView = OpTypePointer Uniform %View
 %Object = OpTypeStruct %m4
 %pObject = OpTypePointer PushConstant %Object
 %pcM4 = OpTypePointer PushConstant %m4
 %uM4 = OpTypePointer Uniform %m4
 %uV4 = OpTypePointer Uniform %v4
 %pcV4 = OpTypePointer PushConstant %v4
 %in3 = OpTypePointer Input %v3
 %in4 = OpTypePointer Input %v4
 %out4 = OpTypePointer Output %v4
 %out2 = OpTypePointer Output %v2
"""


def vertex(camera="matrix", turn="vector-matrix", back="insert", major="RowMajor", names=True, move=True, two="same", copy=True):
    """camera: where the camera's place comes from: its matrix (as the engine does) / by columns / none.
    turn: how the turn is taken back; back: how three numbers go back into four; two: a shuffle's second input."""
    n = [0]
    code = []

    def new():
        n[0] += 1
        return "%%t%d" % n[0]

    def op(text):
        r = new()
        code.append("%s = %s" % (r, text))
        return r

    def shuffle(t, a, *w):
        return op("OpVectorShuffle %s %s %s %s" % (t, a, a if two == "same" else "%undef4", " ".join(map(str, w))))

    place = None
    if camera != "none":
        if camera == "matrix":
            m = op("OpLoad %m4 " + op("OpAccessChain %uM4 %frame %i1"))
            cols = [op("OpCompositeExtract %%v4 %s %d" % (m, k)) for k in range(3)]
        else:
            cols = [op("OpLoad %v4 " + op("OpAccessChain %%uV4 %%frame %%i1 %%i%d" % k)) for k in range(3)]
        three = [shuffle("%v3", c, 0, 1, 2) for c in cols]
        last = op("OpLoad %v4 " + op("OpAccessChain %uV4 %frame %i1 %i3")) if camera != "matrix-only" else None
        last3 = shuffle("%v3", last, 0, 1, 2)
        if turn == "vector-matrix":
            place = op("OpVectorTimesMatrix %%v3 %s %s" % (last3, op("OpCompositeConstruct %%m3 %s %s %s" % tuple(three))))
        elif turn == "matrix-vector":
            place = op("OpMatrixTimesVector %%v3 %s %s" % (op("OpCompositeConstruct %%m3 %s %s %s" % tuple(three)), last3))
        elif turn == "dots":
            place = op("OpCompositeConstruct %%v3 %s %s %s" % tuple(op("OpDot %%f %s %s" % (last3, t)) for t in three))
        elif turn == "add":
            place = op("OpFAdd %%v3 %s %s" % (op("OpFAdd %%v3 %s %s" % (three[0], three[1])), op("OpFAdd %%v3 %s %s" % (three[2], last3))))
        elif turn == "last":
            place = last3
    p = op("OpLoad %v3 %inPosition")
    p4 = op("OpCompositeConstruct %%v4 %s %%f1" % p)
    if move:
        p4 = op("OpMatrixTimesVector %%v4 %s %s" % (op("OpLoad %m4 " + op("OpAccessChain %pcM4 %object %i0")), p4))
    if place:
        d = op("OpFSub %%v3 %s %s" % (shuffle("%v3", p4, 0, 1, 2), place))
        if back == "insert":
            for k in range(3):
                p4 = op("OpCompositeInsert %%v4 %s %s %d" % (op("OpCompositeExtract %%f %s %d" % (d, k)), p4, k))
        elif back == "construct":
            p4 = op("OpCompositeConstruct %%v4 %s %s" % (d, op("OpCompositeExtract %%f %s 3" % p4)))
        elif back == "numbers":
            p4 = op("OpCompositeConstruct %%v4 %s %s %s %s" % (*(op("OpCompositeExtract %%f %s %d" % (d, k)) for k in range(3)), op("OpCompositeExtract %%f %s 3" % p4)))
        elif back == "shuffle":
            p4 = op("OpVectorShuffle %%v4 %s %s 4 5 6 3" % (p4, d))
    out = op("OpMatrixTimesVector %%v4 %s %s" % (op("OpLoad %m4 " + op("OpAccessChain %uM4 %view %i0")), p4))
    code.append("OpStore %gl_Position " + out)
    if copy:
        uv = op("OpLoad %v4 %inPlace")
        code.append("OpStore %outPlace " + shuffle("%v2", uv, 0, 1))
    else:
        code.append("OpStore %outPlace %zero2")
    named = """OpName %main "main"
OpName %frame "Frame"
OpName %view "View"
OpName %object "Object"
OpName %inPosition "inPosition"
OpName %inPlace "inPlace"
OpName %outPlace "out.place"
""" if names else ""
    return """OpCapability Shader
OpMemoryModel Logical GLSL450
OpEntryPoint Vertex %main "main" %gl_Position %outPlace %inPosition %inPlace
OpSource GLSL 1
""" + named + """OpDecorate %Frame Block
OpMemberDecorate %Frame 0 Offset 0
OpMemberDecorate %Frame 1 Offset 16
OpMemberDecorate %Frame 1 MAJOR
OpMemberDecorate %Frame 1 MatrixStride 16
OpMemberDecorate %Frame 2 Offset 80
OpMemberDecorate %Frame 2 MAJOR
OpMemberDecorate %Frame 2 MatrixStride 16
OpDecorate %frame Binding 1
OpDecorate %frame DescriptorSet 0
OpDecorate %Object Block
OpMemberDecorate %Object 0 Offset 0
OpMemberDecorate %Object 0 MAJOR
OpMemberDecorate %Object 0 MatrixStride 16
OpDecorate %inPosition Location 0
OpDecorate %View Block
OpMemberDecorate %View 0 Offset 0
OpMemberDecorate %View 0 MAJOR
OpMemberDecorate %View 0 MatrixStride 16
OpDecorate %view Binding 0
OpDecorate %view DescriptorSet 0
OpDecorate %inPlace Location 3
OpDecorate %gl_Position BuiltIn Position
OpDecorate %outPlace Location 1
""".replace("MAJOR", major) + TYPES + """
 %zero2 = OpConstantComposite %v2 %f0 %f0
 %undef4 = OpUndef %v4
 %frame = OpVariable %pFrame Uniform
 %object = OpVariable %pObject PushConstant
 %inPosition = OpVariable %in3 Input
 %view = OpVariable %pView Uniform
 %inPlace = OpVariable %in4 Input
 %gl_Position = OpVariable %out4 Output
 %outPlace = OpVariable %out2 Output
 %main = OpFunction %void None %fnv
 %start = OpLabel
""" + "\n".join(code) + "\nOpReturn\nOpFunctionEnd\n"


def pixel(kind="picture", depth=2, lod="explicit", place=True):
    body = ""
    if kind == "plain":
        body = "OpStore %color %white\n"
    else:
        uv = "%uv"
        body = "%uv = OpLoad %v2 %vPlace\n"
        if place:
            body += """%a = OpAccessChain %uV4 %material %i1
%st = OpLoad %v4 %a
%zw = OpVectorShuffle %v2 %st %st 2 3
%m = OpFMul %v2 %uv %zw
%xy = OpVectorShuffle %v2 %st %st 0 1
%at = OpFAdd %v2 %m %xy
"""
            uv = "%at"
        if kind == "numbers":
            body += "%%c = OpVectorShuffle %%v4 %s %s 0 1 2 3\nOpStore %%color %%c\n" % (uv, uv)
        else:
            body += "%s = OpLoad %sampled %picture\n"
            body += ("%%c = OpImageSampleExplicitLod %%v4 %%s %s Lod %%f0\n" if lod == "explicit" else "%%c = OpImageSampleImplicitLod %%v4 %%s %s\n") % uv
            body += "OpStore %color %c\n"
    return """OpCapability Shader
OpMemoryModel Logical GLSL450
OpEntryPoint Fragment %main "main" %color %vPlace
OpExecutionMode %main OriginUpperLeft
OpSource GLSL 1
OpName %main "main"
OpDecorate %vPlace Location 1
OpDecorate %Material Block
OpMemberDecorate %Material 0 Offset 0
OpMemberDecorate %Material 1 Offset 16
OpDecorate %material Binding 0
OpDecorate %material DescriptorSet 2
OpDecorate %picture Binding 1
OpDecorate %picture DescriptorSet 2
OpDecorate %color Location 0
%void = OpTypeVoid
%fnv = OpTypeFunction %void
%f = OpTypeFloat 32
%v2 = OpTypeVector %f 2
%v4 = OpTypeVector %f 4
%i = OpTypeInt 32 1
%i1 = OpConstant %i 1
%f0 = OpConstant %f 0
%f1 = OpConstant %f 1
%white = OpConstantComposite %v4 %f1 %f1 %f1 %f1
%Material = OpTypeStruct %v4 %v4
%pMaterial = OpTypePointer Uniform %Material
%uV4 = OpTypePointer Uniform %v4
%image = OpTypeImage %f 2D """ + str(depth) + """ 0 0 1 Unknown
%sampled = OpTypeSampledImage %image
%pSampled = OpTypePointer UniformConstant %sampled
%in2 = OpTypePointer Input %v2
%out4 = OpTypePointer Output %v4
%vPlace = OpVariable %in2 Input
%material = OpVariable %pMaterial Uniform
%picture = OpVariable %pSampled UniformConstant
%color = OpVariable %out4 Output
%main = OpFunction %void None %fnv
%start = OpLabel
""" + body + "OpReturn\nOpFunctionEnd\n"


def tool(name, *a, **k):
    return subprocess.run([os.path.join(TOOLS, name), *a], check=True, **k)


def write(name, asm):
    path = os.path.join(OUT, name + ".spv")
    tool("spirv-as", "--target-env", "vulkan1.1", "-o", path + ".raw", "-", input=asm.encode())
    b = bytearray(open(path + ".raw", "rb").read()); os.remove(path + ".raw")
    b[8:12] = struct.pack("<I", 40 << 16)   # "made by Slang", like the engine's
    open(path, "wb").write(b)
    tool("spirv-val", "--target-env", "vulkan1.1", path)
    return name + ".spv"


STATE = """sets 3
b 0 0 6 1 1
b 0 1 6 1 17
b 2 0 6 1 17
b 2 1 1 1 16
push 1 0 64
vb 0 12 0
vb 1 16 0
va 0 0 106 0
va 3 1 109 0
color 97 0 1 0 0 1 0 15
depth 130 1 0 6
raster 0 0
samples 1
"""
order = []


def case(name, vs, fs, state=STATE):
    open(os.path.join(OUT, name + ".case"), "w").write("vs %s\nfs %s\n%s" % (vs, fs, state))
    order.append(name)


full, plainP, plainV = write("v-full", vertex()), write("p-plain", pixel("plain")), write("v-plain", vertex(camera="none", move=False, copy=False))
stars = write("p-picture", pixel())
case("full", full, stars)
case("vertex-only", full, plainP)
case("pixel-only", plainV, stars)
case("nothing", plainV, plainP)
V = {
    "camera-none": dict(camera="none"), "camera-columns": dict(camera="columns"), "turn-matrix-vector": dict(turn="matrix-vector"),
    "turn-dots": dict(turn="dots"), "turn-add": dict(turn="add"), "turn-last": dict(turn="last"),
    "back-construct": dict(back="construct"), "back-numbers": dict(back="numbers"), "back-shuffle": dict(back="shuffle"),
    "col-major": dict(major="ColMajor"), "no-names": dict(names=False), "no-move": dict(move=False), "no-copy": dict(copy=False),
    "shuffle-undef": dict(two="undef"), "columns-dots": dict(camera="columns", turn="dots"),
    "columns-dots-shuffle": dict(camera="columns", turn="dots", back="shuffle"),
    "columns-dots-construct-undef": dict(camera="columns", turn="dots", back="construct", two="undef"),
    "dots-numbers": dict(turn="dots", back="numbers"),
    "insert-only": dict(camera="columns", turn="last"), "col-major-dots-shuffle": dict(major="ColMajor", turn="dots", back="shuffle"),
}
for k, o in V.items():
    case("v-" + k, write("v-" + k, vertex(**o)), plainP)
P = {
    "implicit": dict(lod="implicit"), "depth-0": dict(depth=0), "depth-0-implicit": dict(depth=0, lod="implicit"), "no-place": dict(place=False),
    "no-place-implicit": dict(place=False, lod="implicit"), "numbers": dict(kind="numbers"),
}
for k, o in P.items():
    case("p-" + k, plainV, write("p-" + k, pixel(**o)))
# What a shader optimizer of the usual kind makes of the same two, one of its steps at a time.
for k in ["-O", "-Os", "--simplify-instructions", "--redundancy-elimination", "--vector-dce", "--combine-access-chains", "--ccp", "--strip-debug",
          "--local-redundancy-elimination", "--eliminate-dead-code-aggressive", "--scalar-replacement=100", "--convert-relaxed-to-half"]:
    n = "o" + k.strip("-").replace("=", "-")
    for part, src in (("v", full), ("p", stars)):
        tool("spirv-opt", k, os.path.join(OUT, src), "-o", os.path.join(OUT, part + "-" + n + ".spv"))
    case(n, "v-" + n + ".spv", "p-" + n + ".spv")
open(os.path.join(OUT, "order.txt"), "w").write("\n".join(order) + "\n")
print(len(order), "cases")
