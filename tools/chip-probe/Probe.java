package com.rimverse.chiptest;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Builds every case in a process of its own and says which ones broke the graphics driver. The first case that breaks
 * it is then made smaller, one calculation at a time, for as long as it still breaks: what is left is the reason.
 */
public final class Probe {
    public interface Says { void say(String line); }

    static final int FINE = 0, REFUSED = 1, BROKE = 2;
    private final File exe, dir;
    private final Says log;
    private final long until;
    private final Map<String, String> env;
    String last = "";

    public Probe(File exe, File dir, Map<String, String> env, long seconds, Says log) {
        this.exe = exe; this.dir = dir; this.env = env; this.log = log; until = System.nanoTime() + seconds * 1_000_000_000L;
    }

    boolean late() { return System.nanoTime() > until; }

    int run(String... what) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of(exe.getPath(), dir.getPath()));
        cmd.addAll(List.of(what));
        ProcessBuilder b = new ProcessBuilder(cmd).redirectErrorStream(true);
        b.environment().putAll(env);
        Process p = b.start();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) { byte[] a = new byte[4096]; for (int n; (n = in.read(a)) > 0; ) o.write(a, 0, n); }
        boolean ended = p.waitFor(30, TimeUnit.SECONDS);
        if (!ended) p.destroyForcibly();
        int code = ended ? p.exitValue() : -1;
        last = o.toString("UTF-8").trim().replace("building\n", "").replace('\n', ' ');
        if (code == 0) return FINE;
        last += " (exit " + code + ")";
        return code < 0 || code > 128 ? BROKE : REFUSED;
    }

    /** Returns the ones that broke it. */
    public List<String> all(int turns) throws Exception {
        run("-");
        log.say(last);
        List<String> broke = new ArrayList<>();
        for (String c : new String(Files.readAllBytes(new File(dir, "order.txt").toPath()), StandardCharsets.UTF_8).trim().split("\n")) {
            if (late()) { log.say("out of time before " + c); return broke; }
            StringBuilder s = new StringBuilder(c).append(':');
            int bad = 0;
            for (int k = 0; k < turns; k++) {
                int r = run(c);
                if (r == BROKE) bad++;
                s.append(' ').append(r == FINE ? last : (r == BROKE ? "BROKE " : "REFUSED ") + last).append(k < turns - 1 ? "," : "");
            }
            log.say(s.toString());
            if (bad > 0) broke.add(c);
        }
        log.say(broke.size() + " cases broke the driver: " + String.join(" ", broke));
        return broke;
    }

    /** Cases from outside: once each, only the ones that break are named, and never what stands in them. */
    public List<String> others(List<String> cases) throws Exception {
        List<String> broke = new ArrayList<>();
        if (cases.isEmpty()) return broke;
        int fine = 0, refused = 0;
        for (String c : cases) {
            if (late()) { log.say("out of time before " + c); break; }
            int r = run(c);
            if (r == FINE) { fine++; continue; }
            if (r == REFUSED) refused++; else broke.add(c);
            log.say(c + ": " + (r == BROKE ? "BROKE " : "REFUSED ") + last);
        }
        log.say("more cases: " + fine + " fine, " + refused + " refused, " + broke.size() + " broke the driver: " + String.join(" ", broke));
        return broke;
    }

    /** What is left of the first few that break, one of ours and one from outside in turn. */
    public void reasons(List<String> ours, List<String> others) throws Exception {
        for (int k = 0; k < 3; k++) {
            if (k < ours.size() && !late()) smaller(ours.get(k), true);
            if (k < others.size() && !late()) smaller(others.get(k), false);
        }
    }

    /** Two threads at once, for the drivers that break on that. */
    public void together(String c, int threads, int times) throws Exception {
        int r = run(c, "" + threads, "" + times);
        log.say(c + ", " + threads + " threads, " + times + " times each: " + (r == FINE ? "" : r == BROKE ? "BROKE " : "REFUSED ") + last);
    }

    // ---- making a case smaller ----

    /** open = our own shader: what is left is written out in full. Else only the kinds of its instructions. */
    void smaller(String c, boolean open) throws Exception {
        List<String> lines = new ArrayList<>(List.of(new String(Files.readAllBytes(new File(dir, c + ".case").toPath()), StandardCharsets.UTF_8).split("\n")));
        for (String stage : new String[]{"vs", "fs", "cs"}) {
            int at = -1;
            for (int k = 0; k < lines.size(); k++) if (lines.get(k).startsWith(stage + " ")) at = k;
            if (at < 0) continue;
            String file = lines.get(at).substring(3).trim();
            lines.set(at, stage + " zz.spv");
            Files.write(new File(dir, "zz.case").toPath(), String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            Spv s = new Spv(Files.readAllBytes(new File(dir, file).toPath()));
            int[] tries = {0};
            for (boolean again = true; again && !late(); ) {
                again = false;
                for (int k = s.list.size() - 1; k >= 0 && !late(); k--) {
                    Spv t = s.without(k);
                    if (t == null) continue;
                    tries[0]++;
                    if (breaks(t)) { s = t; again = true; k = Math.min(k, s.list.size()); }
                }
            }
            // What is left of this stage stays while the other one is made smaller.
            String kept = c + "." + stage + ".left.spv";
            Files.write(new File(dir, kept).toPath(), s.bytes());
            lines.set(at, stage + " " + kept);
            log.say(c + " " + stage + ", still breaks with only this (" + tries[0] + " tries): " + s.kinds());
            if (open) log.say(c + " " + stage + " left: " + Base64.getEncoder().encodeToString(s.bytes()));
        }
    }

    private boolean breaks(Spv s) throws Exception {
        Files.write(new File(dir, "zz.spv").toPath(), s.bytes());
        return run("zz") == BROKE;
    }

    /** A shader as a list of instructions. */
    static final class Spv {
        final int[] head = new int[5];
        final List<int[]> list = new ArrayList<>();

        Spv(byte[] b) {
            ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            for (int k = 0; k < 5; k++) head[k] = w.getInt();
            while (w.remaining() >= 4) {
                int first = w.getInt(w.position()), n = first >>> 16;
                int[] i = new int[n];
                for (int k = 0; k < n; k++) i[k] = w.getInt();
                list.add(i);
            }
        }

        private Spv(int[] h, List<int[]> l) { System.arraycopy(h, 0, head, 0, 5); list.addAll(l); }

        static int op(int[] i) { return i[0] & 0xffff; }

        byte[] bytes() {
            int n = 5;
            for (int[] i : list) n += i.length;
            ByteBuffer w = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (int h : head) w.putInt(h);
            for (int[] i : list) for (int x : i) w.putInt(x);
            return w.array();
        }

        int body() { for (int k = 0; k < list.size(); k++) if (op(list.get(k)) == 54) return k; return list.size(); }

        /** The same shader with zeros in the place of one calculation or without one store or name; null when that can't be left out. */
        Spv without(int k) {
            if (k >= list.size()) return null;
            int[] i = list.get(k);
            int op = op(i);
            List<int[]> l = new ArrayList<>(list);
            if (op == 3 || op == 5 || op == 6 || op == 62) { l.remove(k); return new Spv(head, l).tidy(); }   // Source, Name, MemberName, Store
            if (k <= body() || i.length < 3 || op == 248 || op == 59 || op == 247 || op == 246) return null;
            int type = -1;
            for (int[] t : list) if (t.length > 1 && t[1] == i[1] && op(t) >= 19 && op(t) <= 39) type = op(t);
            if (type < 20 || type > 24) return null;   // only truth values, numbers and rows of them have a zero that every driver knows
            l.remove(k);
            l.add(body(), new int[]{3 << 16 | 46, i[1], i[2]});   // OpConstantNull
            return new Spv(head, l).tidy();
        }

        /** Without results nobody reads any more. */
        Spv tidy() {
            List<int[]> l = new ArrayList<>(list);
            for (boolean again = true; again; ) {
                again = false;
                Set<Integer> used = new HashSet<>();
                for (int[] i : l) {
                    int op = op(i);
                    int from = op == 43 ? 1 : op == 46 || op == 1 || op == 61 || op == 65 || op == 44 || (op >= 77 && op <= 81) || (op >= 109 && op <= 191) || (op >= 194 && op <= 205) || op == 87 || op == 88 || op == 59 ? 1 : -1;
                    if (op == 5 || op == 6 || op == 71 || op == 72) continue;   // a name or a decoration alone doesn't count
                    if (from == 1) { used.add(i[1]); for (int k = 3; k < i.length; k++) used.add(i[k]); }
                    else for (int k = 1; k < i.length; k++) used.add(i[k]);
                }
                for (int k = l.size() - 1; k >= 0; k--) {
                    int[] i = l.get(k);
                    int op = op(i);
                    boolean value = op == 46 || op == 1 || op == 61 || op == 65 || op == 44 || (op >= 77 && op <= 81) || (op >= 126 && op <= 150) || op == 87 || op == 88;
                    if (value && !used.contains(i[2])) { l.remove(k); again = true; }
                }
            }
            return new Spv(head, l);
        }

        static final Map<Integer, String> NAMES = new HashMap<>();
        static {
            String[] n = ("1 Undef,43 Constant,44 ConstantComposite,46 ConstantNull,59 Variable,61 Load,62 Store,65 AccessChain,77 VectorExtractDynamic,79 VectorShuffle,80 CompositeConstruct,"
                    + "81 CompositeExtract,82 CompositeInsert,84 Transpose,86 SampledImage,87 ImageSampleImplicitLod,88 ImageSampleExplicitLod,95 ImageFetch,109 ConvertFToU,110 ConvertFToS,111 ConvertSToF,"
                    + "112 ConvertUToF,124 Bitcast,126 SNegate,127 FNegate,128 IAdd,129 FAdd,130 ISub,131 FSub,132 IMul,133 FMul,136 FDiv,142 VectorTimesScalar,143 MatrixTimesScalar,"
                    + "144 VectorTimesMatrix,145 MatrixTimesVector,146 MatrixTimesMatrix,148 Dot,169 Select,248 Label,253 Return,12 ExtInst").split(",");
            for (String s : n) NAMES.put(Integer.parseInt(s.substring(0, s.indexOf(' '))), s.substring(s.indexOf(' ') + 1));
        }

        String kinds() {
            StringBuilder s = new StringBuilder();
            for (int k = body() + 1; k < list.size(); k++) {
                int[] i = list.get(k);
                int op = op(i);
                if (op == 248 || op == 253 || op == 56) continue;
                s.append(s.length() == 0 ? "" : ", ").append(NAMES.getOrDefault(op, "op" + op));
            }
            return s.toString();
        }
    }

    /** For trying it out on a computer: java Probe.java EXE CASES [NAME=VALUE ...] */
    public static void main(String[] a) throws Exception {
        Map<String, String> env = new HashMap<>();
        for (int k = 2; k < a.length; k++) env.put(a[k].substring(0, a[k].indexOf('=')), a[k].substring(a[k].indexOf('=') + 1));
        Probe p = new Probe(new File(a[0]).getAbsoluteFile(), new File(a[1]).getAbsoluteFile(), env, 300, System.out::println);
        p.reasons(p.all(2), new ArrayList<>());
        p.together("full", 2, 20);
    }
}
