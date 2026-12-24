package com.mostafa.warsha;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

// بيحوّل الصوت (16 كيلوهرتز) لكلام عربي على الموبايل نفسه من غير نت.
// الموديل: Cohere Transcribe 2.0 Nano (رخصة Apache 2.0) بعد ما اتصغّر.
class VoiceCore {
    static final int RATE = 16000;
    private static final int MELS = 128, FFT = 512, WIN = 400, HOP = 160, EOS = 3;
    private static final int LAYERS = 4, HEADS = 4, CTX = 1024, HEAD_DIM = 128;
    private static final int MAX_PIECE = 28 * RATE;

    // الواتساب العربي بيحط علامات اتجاه مخفية في أول الكلام
    static String clean(String s) {
        return s.replaceAll("[\\u200b-\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]", "").trim();
    }

    // إشعار الفويس: «🎤 رسالة صوتية (0:05)». الصيغة بتختلف حسب اللغة والنسخة، فبنقبل كذا شكل
    static boolean isVoice(String raw) {
        String t = clean(raw).toLowerCase(java.util.Locale.ROOT).replace('ة', 'ه');
        if (t.length() > 60) return false;
        boolean mic = t.startsWith("\uD83C\uDFA4") || t.startsWith("\uD83C\uDF99");
        boolean length = t.matches("(?s).*\\(?[0-9٠-٩]{1,2}:[0-9٠-٩]{2}\\)?$");
        boolean label = t.matches("(?s)^\\P{L}*(voice (message|note)|رساله صوتيه|ملاحظه صوتيه|مقطع صوتي|تسجيل صوتي)(?!\\p{L}).*");
        String rest = t.replaceAll("\\P{L}", "");
        return mic && (length || label || rest.isEmpty()) || label && (length || rest.matches("voicemessage|voicenote|رسالهصوتيه|ملاحظهصوتيه|مقطعصوتي|تسجيلصوتي"));
    }

    private final File dir;
    private final String[] words;
    private final long[] prompt;

    VoiceCore(File dir) throws Exception {
        this.dir = dir;
        Map<String, Integer> ids = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(dir, "tokens.txt")), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                int sp = l.lastIndexOf(' ');
                if (sp > 0) ids.put(l.substring(0, sp), Integer.parseInt(l.substring(sp + 1)));
            }
        }
        words = new String[Collections.max(ids.values()) + 1];
        for (Map.Entry<String, Integer> e : ids.entrySet()) words[e.getValue()] = e.getKey();
        String[] p = {"\u2581", "<|startofcontext|>", "<|startoftranscript|>", "<|pnc|>", "<|clean|>", "<|ar|>"};
        prompt = new long[p.length];
        for (int i = 0; i < p.length; i++) prompt[i] = ids.get(p[i]);
    }

    // الملفين بيتفتحوا ورا بعض مش مع بعض، عشان الذاكرة في الموبايلات الصغيرة
    String transcribe(float[] audio) throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        List<OnnxTensor[]> encoded = new ArrayList<>();
        List<Integer> frames = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        try {
            try (OrtSession.SessionOptions o = options(); OrtSession enc = env.createSession(new File(dir, "encoder.onnx").getPath(), o)) {
                String in = enc.getInputNames().iterator().next();
                for (float[] piece : split(audio)) {
                    float[][] mel = features(piece);
                    if (mel == null) continue;
                    int t = mel[0].length;
                    FloatBuffer b = FloatBuffer.allocate(MELS * t);
                    for (float[] row : mel) b.put(row);
                    b.rewind();
                    try (OnnxTensor x = OnnxTensor.createTensor(env, b, new long[]{1, MELS, t}); OrtSession.Result r = enc.run(Collections.singletonMap(in, x))) {
                        encoded.add(new OnnxTensor[]{copy(env, (OnnxTensor) r.get(0)), copy(env, (OnnxTensor) r.get(1))});
                        frames.add(t);
                    }
                }
            }
            if (encoded.isEmpty()) return "";
            try (OrtSession.SessionOptions o = options(); OrtSession dec = env.createSession(new File(dir, "decoder.onnx").getPath(), o)) {
                for (int i = 0; i < encoded.size(); i++) {
                    String t = decode(env, dec, encoded.get(i), frames.get(i)).trim();
                    if (!t.isEmpty()) out.append(out.length() > 0 ? " " : "").append(t);
                }
            }
        } finally {
            for (OnnxTensor[] e : encoded) for (OnnxTensor t : e) t.close();
        }
        return out.toString();
    }

    private static OrtSession.SessionOptions options() throws Exception {
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
        o.setCPUArenaAllocator(false);
        o.setMemoryPatternOptimization(false);
        return o;
    }

    private static OnnxTensor copy(OrtEnvironment env, OnnxTensor t) throws Exception {
        FloatBuffer src = t.getFloatBuffer();
        return OnnxTensor.createTensor(env, src, t.getInfo().getShape());
    }

    private String decode(OrtEnvironment env, OrtSession dec, OnnxTensor[] cross, int frames) throws Exception {
        long[] shape = {LAYERS, 1, HEADS, CTX, HEAD_DIM};
        int size = LAYERS * HEADS * CTX * HEAD_DIM;
        int budget = Math.min(Math.max(32, frames * 12 / 100), CTX - prompt.length);
        List<Integer> ids = new ArrayList<>();
        OnnxTensor k = OnnxTensor.createTensor(env, FloatBuffer.allocate(size), shape);
        OnnxTensor v = OnnxTensor.createTensor(env, FloatBuffer.allocate(size), shape);
        OrtSession.Result last = null;
        try {
            long[] tokens = prompt;
            long offset = 0;
            for (int step = 0; step <= budget; step++) {
                Map<String, OnnxTensor> in = new HashMap<>();
                OrtSession.Result r;
                int next;
                try (OnnxTensor tk = OnnxTensor.createTensor(env, LongBuffer.wrap(tokens), new long[]{1, tokens.length});
                     OnnxTensor of = OnnxTensor.createTensor(env, offset)) {
                    in.put("tokens", tk);
                    in.put("in_n_layer_self_k_cache", k);
                    in.put("in_n_layer_self_v_cache", v);
                    in.put("n_layer_cross_k", cross[0]);
                    in.put("n_layer_cross_v", cross[1]);
                    in.put("offset", of);
                    r = dec.run(in);
                }
                FloatBuffer logits = ((OnnxTensor) r.get(0)).getFloatBuffer();
                int vocab = logits.remaining() / tokens.length, base = logits.remaining() - vocab;
                next = 0;
                for (int i = 1; i < vocab; i++) if (logits.get(base + i) > logits.get(base + next)) next = i;
                if (last == null) { k.close(); v.close(); } else last.close();
                last = r;
                k = (OnnxTensor) r.get(1);
                v = (OnnxTensor) r.get(2);
                offset += tokens.length;
                if (next == EOS) break;
                ids.add(next);
                tokens = new long[]{next};
            }
        } finally {
            if (last != null) last.close(); else { k.close(); v.close(); }
        }
        return text(ids);
    }

    private String text(List<Integer> ids) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int id : ids) {
            String w = words[id];
            if (w == null || (w.startsWith("<|") && w.endsWith("|>"))) continue;
            if (w.matches("<0x[0-9A-Fa-f]{2}>")) { b.write(Integer.parseInt(w.substring(3, 5), 16)); continue; }
            byte[] u = w.replace('\u2581', ' ').getBytes(StandardCharsets.UTF_8);
            b.write(u, 0, u.length);
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    // الفويس الطويل بيتقسم عند أهدى نقطة، عشان ما يقطعش كلمة
    static List<float[]> split(float[] a) {
        List<float[]> out = new ArrayList<>();
        int from = 0;
        while (a.length - from > MAX_PIECE) {
            int best = from + MAX_PIECE, step = RATE / 50, w = RATE / 5;
            double low = Double.MAX_VALUE;
            for (int p = from + MAX_PIECE / 2; p + w <= from + MAX_PIECE; p += step) {
                double e = 0;
                for (int i = p; i < p + w; i++) e += a[i] * a[i];
                if (e < low) { low = e; best = p + w / 2; }
            }
            out.add(java.util.Arrays.copyOfRange(a, from, best));
            from = best;
        }
        if (a.length - from > RATE / 4) out.add(java.util.Arrays.copyOfRange(a, from, a.length));
        return out;
    }

    // ======================= خصائص الصوت (log-mel) =======================
    static float[][] features(float[] x) {
        int n = x.length, t = n / HOP + 1;
        if (t < 3) return null;
        double[] y = new double[n];
        y[0] = x[0];
        for (int i = 1; i < n; i++) y[i] = x[i] - 0.97 * x[i - 1];
        double[] win = new double[WIN];
        for (int i = 0; i < WIN; i++) win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (WIN - 1));
        double[][] bank = melBank();
        float[][] f = new float[MELS][t];
        double[] re = new double[FFT], im = new double[FFT];
        int pad = (FFT - WIN) / 2;
        for (int k = 0; k < t; k++) {
            java.util.Arrays.fill(re, 0);
            java.util.Arrays.fill(im, 0);
            int s = k * HOP - FFT / 2 + pad;
            for (int i = 0; i < WIN; i++) { int j = s + i; if (j >= 0 && j < n) re[pad + i] = y[j] * win[i]; }
            fft(re, im);
            for (int m = 0; m < MELS; m++) {
                double e = 0;
                double[] w = bank[m];
                for (int b = (int) w[0], c = 1; c < w.length; b++, c++) e += w[c] * (re[b] * re[b] + im[b] * im[b]);
                f[m][k] = (float) Math.log(e + Math.pow(2, -24));
            }
        }
        for (float[] row : f) {
            double mean = 0, var = 0;
            for (float q : row) mean += q;
            mean /= t;
            for (float q : row) var += (q - mean) * (q - mean);
            double sd = Math.sqrt(var / (t - 1)) + 1e-5;
            for (int k = 0; k < t; k++) row[k] = (float) ((row[k] - mean) / sd);
        }
        return f;
    }

    private static double hz(double mel) { return mel < 15 ? mel * 200 / 3 : 1000 * Math.exp((mel - 15) * Math.log(6.4) / 27); }

    // كل صف: أول رقم مكان البداية، وبعده الأوزان
    private static double[][] melBank() {
        double top = 15 + Math.log(8.0) * 27 / Math.log(6.4);
        double[] c = new double[MELS + 2];
        for (int i = 0; i < c.length; i++) c[i] = hz(top * i / (MELS + 1));
        double[][] out = new double[MELS][];
        for (int m = 0; m < MELS; m++) {
            List<Double> w = new ArrayList<>();
            int start = -1;
            for (int b = 0; b <= FFT / 2; b++) {
                double f = (double) b * RATE / FFT;
                double v = Math.min((f - c[m]) / (c[m + 1] - c[m]), (c[m + 2] - f) / (c[m + 2] - c[m + 1]));
                if (v <= 0) { if (start >= 0) break; continue; }
                if (start < 0) start = b;
                w.add(v * 2 / (c[m + 2] - c[m]));
            }
            out[m] = new double[w.size() + 1];
            out[m][0] = Math.max(0, start);
            for (int i = 0; i < w.size(); i++) out[m][i + 1] = w.get(i);
        }
        return out;
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double a = -2 * Math.PI / len;
            for (int i = 0; i < n; i += len)
                for (int j = 0; j < len / 2; j++) {
                    double wr = Math.cos(a * j), wi = Math.sin(a * j);
                    int p = i + j, q = p + len / 2;
                    double r = re[q] * wr - im[q] * wi, m = re[q] * wi + im[q] * wr;
                    re[q] = re[p] - r; im[q] = im[p] - m;
                    re[p] += r; im[p] += m;
                }
        }
    }

    private static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }

    // من أي سرعة لـ 16 كيلو، مع فلتر عشان الصوت ما يتشوّهش
    static float[] resample(float[] x, int rate) {
        if (rate == RATE) return x;
        double ratio = (double) rate / RATE, cut = Math.min(1, 1 / ratio) * 0.95;
        int half = (int) Math.ceil(16 * Math.max(1, ratio)), n = (int) (x.length / ratio);
        // الأوزان بتتكرر كل كام خطوة، فبتتحسب مرة واحدة بس
        int turn = RATE / gcd(rate, RATE);
        double[][] table = new double[turn][];
        float[] y = new float[n];
        for (int i = 0; i < n; i++) {
            long at = (long) i * rate;
            int c = (int) (at / RATE);
            double[] w = table[i % turn];
            if (w == null) {
                w = table[i % turn] = new double[2 * half];
                double part = (double) (at % RATE) / RATE, norm = 0;
                for (int j = 0; j < w.length; j++) {
                    double d = part - (j - half + 1), z = Math.PI * d * cut;
                    w[j] = (Math.abs(z) < 1e-9 ? 1 : Math.sin(z) / z) * (0.5 + 0.5 * Math.cos(Math.PI * d / (half + 1)));
                    norm += w[j];
                }
                for (int j = 0; j < w.length; j++) w[j] /= norm;
            }
            double sum = 0;
            for (int j = 0, q = c - half + 1; j < w.length; j++, q++) if (q >= 0 && q < x.length) sum += w[j] * x[q];
            y[i] = (float) sum;
        }
        return y;
    }
}
