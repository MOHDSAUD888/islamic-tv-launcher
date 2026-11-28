"""Word-level timing for every azan: Whisper's Arabic words, aligned to the azan's text, snapped to voice onsets.

Usage: python -I tools/azan_align.py <audio dir> <out dir> <faster_whisper dir> <models dir> <pylib dir>
  pip install --target <dir> faster-whisper soundfile numpy; pass that <dir> as both faster_whisper dir and pylib dir.
  BEAM=5 for a closer listen, CHUNK=1 for a recording Whisper loses its way in when heard whole.
Writes <out>/<file>.txt: line 1 the phrase starts (12, or 14 for a Fajr azan), line 2 every word's start, in ms.
Whisper's words are cached in <out>/asr/<file>.json, so a rerun only aligns.
"""
import glob, json, os, re, sys

audio_dir, out, fw, models, pylib = sys.argv[1:6]
sys.stdout.reconfigure(encoding="utf-8")
sys.path.insert(0, fw)
sys.path.insert(0, pylib)
import numpy as np, soundfile as sf

TAKBIR = "الله اكبر الله اكبر"
PHRASES = [TAKBIR, TAKBIR, "اشهد ان لا اله الا الله", "اشهد ان لا اله الا الله",
           "اشهد ان محمد رسول الله", "اشهد ان محمد رسول الله", "حي علي الصلاه", "حي علي الصلاه",
           "حي علي الفلاح", "حي علي الفلاح", TAKBIR, "لا اله الا الله"]
KHAIR = "الصلاه خير من النوم"
FAJR = PHRASES[:10] + [KHAIR, KHAIR] + PHRASES[10:]
PROMPT = "الله أكبر الله أكبر أشهد أن لا إله إلا الله أشهد أن محمدا رسول الله حي على الصلاة حي على الفلاح"


def norm(w):
    w = re.sub(r"[ً-ٰٟـ]", "", w)          # harakat, dagger alif, tatweel
    w = re.sub(r"[^ء-ي]", "", w)                       # Arabic letters only
    w = w.replace("أ", "ا").replace("إ", "ا").replace("آ", "ا").replace("ة", "ه").replace("ى", "ي")
    if w.startswith("و") and len(w) > 3:                          # "wa-" joined to the next word
        w = w[1:]
    return w[:-1] if w.endswith("ا") and w.startswith("محمد") else w


def similar(a, b):
    if a == b:
        return True
    if min(len(a), len(b)) >= 3 and (a in b or b in a):
        return True
    if abs(len(a) - len(b)) > 1:
        return False
    # one edit apart
    i = 0
    while i < min(len(a), len(b)) and a[i] == b[i]:
        i += 1
    return a[i + 1:] == b[i + 1:] or a[i + 1:] == b[i:] or a[i:] == b[i + 1:]


def align(rec, exp):
    """Needleman-Wunsch: recognised words onto expected words. Returns (score, {expected index: rec index})."""
    n, m = len(rec), len(exp)
    S = np.zeros((n + 1, m + 1)); B = np.zeros((n + 1, m + 1), dtype=int)
    S[1:, 0] = -0.3 * np.arange(1, n + 1); S[0, 1:] = -1.0 * np.arange(1, m + 1)
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            opts = (S[i - 1, j - 1] + (2 if similar(rec[i - 1], exp[j - 1]) else -1),
                    S[i - 1, j] - 0.3,      # a word Whisper heard that the azan does not have
                    S[i, j - 1] - 1.0)      # an azan word Whisper missed
            B[i, j] = int(np.argmax(opts)); S[i, j] = max(opts)
    i, j, pairs = n, m, {}
    while i > 0 and j > 0:
        if B[i, j] == 0:
            if similar(rec[i - 1], exp[j - 1]):
                pairs[j - 1] = i - 1
            i, j = i - 1, j - 1
        elif B[i, j] == 1:
            i -= 1
        else:
            j -= 1
    return S[n, m], pairs


def onsets(x, sr):
    """(time, quiet before it, voice after it) in s for every place a phrase could start: where the voice starts
    after a quiet spell, found two ways (raw silence; or a 10 dB drop in the smoothed level, as in a live
    recording whose echo never falls silent)."""
    hop = sr // 50
    e = np.array([np.sqrt(np.mean(x[i:i + hop] ** 2)) for i in range(0, len(x) - hop, hop)])
    raw = 20 * np.log10(e + 1e-9)
    smooth = np.convolve(raw, np.ones(10) / 10, mode="same")
    cands = []
    for db, drop, need in ((raw, 14, 12), (smooth, 10, 15)):
        local = np.array([db[max(0, i - 75):i + 75].max() for i in range(len(db))])
        on = db > np.maximum(np.percentile(db, 95) - 24, local - drop)
        if drop == 10:
            global VOICED
            VOICED = on                   # per 20 ms: is the voice on
        quiet, first = 0, True
        for i, v in enumerate(on):
            if v and (quiet >= need or first):
                cands.append((i * 0.02, 0.0 if first else min(quiet * 0.02, 5.0)))
                first = False
            quiet = 0 if v else quiet + 1
    cands.sort()
    res = []
    for t, q in cands:                    # the two ways often find the same start: keep one
        if res and t - res[-1][0] < 0.3:
            res[-1] = (res[-1][0], max(q, res[-1][1]))
        else:
            res.append((t, q))
    return [(t, q, run(t)) for t, q in res if run(t) >= 0.5]   # not a click


def run(t):
    """How long the voice lasts from t, a breath under 0.5 s not counting as an end."""
    i = j = int(t / 0.02); q = 0
    while j < len(VOICED):
        q = q + 1 if not VOICED[j] else 0
        if q >= 25:
            return (j - 25 - i) * 0.02
        j += 1
    return (j - i) * 0.02


def voice_end(s, e):
    """The last moment in [s, e) the voice is on."""
    a, b = int(s / 0.02), min(int(e / 0.02), len(VOICED))
    on = np.where(VOICED[a:b])[0]
    return (a + on[-1] + 1) * 0.02 if len(on) else e


def pick_starts(on, first, last, dur):
    """One onset per phrase, in order: near where Whisper heard the phrase, and after a long breath.
    first[k]: Whisper's time of phrase k's first word (or None); last[k]: its earliest heard word (or None)."""
    P, N = len(first), len(on)
    INF = 1e9
    # where each phrase should be: Whisper's time, or for a phrase it missed, evenly between the heard ones
    guess = [first[k] + 0.8 if first[k] is not None else (last[k] - 2.0 if last[k] is not None else None)
             for k in range(P)]
    ks = [k for k in range(P) if guess[k] is not None]
    est = np.interp(range(P), [-1] + ks + [P], [0.0] + [guess[k] for k in ks] + [dur])

    def cost(k, o):
        t, q, r = on[o]
        c = -0.6 * min(q, 3.0) - 0.4 * min(r, 10.0)  # phrases follow long breaths and are long
        if first[k] is not None:
            # Whisper puts a phrase's first word a little early; far off, the match itself is likely wrong
            c += min(abs(t - (first[k] + 0.8)), 6.0)
        elif last[k] is not None:
            c += min(0.3 * abs(t - (last[k] - 2.0)) + (8.0 if t > last[k] + 0.5 else 0.0), 6.0)
        else:
            c += 0.15 * abs(t - est[k])
        return c

    D = np.full((P, N), INF); B = np.zeros((P, N), dtype=int)
    for o in range(N):
        D[0, o] = cost(0, o)
    for k in range(1, P):
        best, arg, q = INF, -1, 0
        for o in range(N):
            while q < o and on[q][0] <= on[o][0] - 2.0:   # a phrase lasts at least 2 s
                if D[k - 1, q] < best:
                    best, arg = D[k - 1, q], q
                q += 1
            if best < INF:
                D[k, o] = best + cost(k, o); B[k, o] = arg
    o = int(np.argmin(D[P - 1])); res = [o]
    for k in range(P - 1, 0, -1):
        o = B[k, o]; res.append(o)
    return [on[o][0] for o in reversed(res)]


def transcribe(path, cache):
    if os.path.exists(cache):
        return json.load(open(cache, encoding="utf-8"))
    from faster_whisper import WhisperModel
    global MODEL
    if "MODEL" not in globals():
        MODEL = WhisperModel("small", device="cpu", compute_type="int8", cpu_threads=4, download_root=models)
    x, sr = sf.read(path); x = x.mean(axis=1) if x.ndim > 1 else x
    n = int(len(x) * 16000 / sr)
    a16 = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
    # CHUNK=1: 30 s pieces, 5 s overlap, for a recording Whisper loses its way in when heard whole
    step = 25 if os.environ.get("CHUNK") else 10 ** 6
    words = []
    for c0 in range(0, len(a16), step * 16000):
        piece = a16[c0:c0 + (step + 5) * 16000] if step < 10 ** 6 else a16
        segs, _ = MODEL.transcribe(piece, language="ar", word_timestamps=True, vad_filter=False,
                                   beam_size=int(os.environ.get("BEAM", "1")), best_of=1,
                                   initial_prompt=PROMPT, condition_on_previous_text=False)
        for sg in segs:
            for w in sg.words:
                t = c0 / 16000 + w.start
                if not words or t > words[-1][0] + 0.3:   # the overlap hears some words twice
                    words.append((t, w.word.strip()))
        if step >= 10 ** 6:
            break
    json.dump(words, open(cache, "w", encoding="utf-8"), ensure_ascii=False)
    return words


os.makedirs(os.path.join(out, "asr"), exist_ok=True)
sys.stdout.reconfigure(line_buffering=True)
for path in sorted(glob.glob(os.path.join(audio_dir, "*.*"))):
    name = os.path.basename(path)
    if not name.lower().endswith((".mp3", ".ogg")):
        continue
    words = transcribe(path, os.path.join(out, "asr", name + ".json"))
    rec = [norm(w) for _, w in words]
    keep = [i for i, r in enumerate(rec) if r]
    rec_t = [words[i][0] for i in keep]; rec = [rec[i] for i in keep]
    best = None
    for phrases in (PHRASES, FAJR):
        exp = [w for p in phrases for w in p.split()]
        score, pairs = align(rec, exp)
        if best is None or score > best[0]:
            best = (score, pairs, phrases, exp)
    score, pairs, phrases, exp = best
    x, sr = sf.read(path); x = x.mean(axis=1) if x.ndim > 1 else x
    dur = len(x) / sr
    t = np.full(len(exp), np.nan)
    for j, i in pairs.items():
        t[j] = rec_t[i]
    # keep matched times in order: a time earlier than the one before it is dropped
    last = -1
    for j in range(len(t)):
        if not np.isnan(t[j]):
            if t[j] <= last:
                t[j] = np.nan
            else:
                last = t[j]
    known = np.where(~np.isnan(t))[0]
    if len(known) < 4:
        print(f"{name}: only {len(known)} words recognised, skipped")
        continue
    # unmatched words: spaced evenly between their matched neighbours
    t = np.interp(np.arange(len(t)), known, t[known], left=None, right=None)
    if known[0] > 0:
        t[:known[0]] = np.linspace(max(0, t[known[0]] - known[0] * 1.5), t[known[0]], known[0] + 1)[:-1]
    if known[-1] < len(t) - 1:
        k = len(t) - 1 - known[-1]
        t[known[-1] + 1:] = np.linspace(t[known[-1]], min(dur - 1, t[known[-1]] + k * 1.5), k + 1)[1:]
    # phrase starts: voice onsets, chosen with Whisper's times as the guide
    on = onsets(x, sr)
    first, k = [], 0
    for p in phrases:
        first.append(k); k += len(p.split())
    # Whisper guides a phrase only where it heard two or more of its words: a lone "Allah" can be any phrase's
    def close(pi, idx):   # two or more of the phrase's words heard, all within 12 s of each other
        ts = [rec_t[pairs[j]] for j in range(idx, idx + len(phrases[pi].split())) if j in pairs]
        return len(ts) >= 2 and max(ts) - min(ts) <= 12
    heard = [close(pi, idx) for pi, idx in enumerate(first)]
    heard_first = [rec_t[pairs[idx]] if heard[pi] and idx in pairs else None for pi, idx in enumerate(first)]
    heard_any = [next((rec_t[pairs[j]] for j in range(idx, idx + len(phrases[pi].split())) if j in pairs), None)
                 if heard[pi] else None for pi, idx in enumerate(first)]
    starts = pick_starts(on, heard_first, heard_any, dur)
    if os.environ.get("DEBUG"):
        print([(k, f, a) for k, (f, a) in enumerate(zip(heard_first, heard_any))])
        print(" ".join(f"{t:.1f}/{q:.1f}" for t, q, _ in on))
    for pi, idx in enumerate(first):
        # Words inside a phrase: those Whisper heard keep their time (snapped to a breath inside the phrase when
        # one is within 1 s); the others share the time between their heard neighbours by their length, the
        # phrase's start and the end of its voice being the outer neighbours.
        s = starts[pi]
        e = voice_end(s, starts[pi + 1] if pi + 1 < len(starts) else dur)
        n = len(phrases[pi].split())
        inner = [o for o, _, _ in on if s + 0.3 < o < e]
        anchors = [(idx, s)]
        for w in range(idx + 1, idx + n):
            if w in pairs and anchors[-1][1] + 0.2 < rec_t[pairs[w]] < e - 0.2:
                tw = rec_t[pairs[w]]
                near = [o for o in inner if abs(o - tw) <= 1.0]
                anchors.append((w, min(near, key=lambda o: abs(o - tw)) if near else tw))
        anchors.append((idx + n, e))
        for (ja, ta), (jb, tb) in zip(anchors, anchors[1:]):
            size = [len(exp[w]) for w in range(ja, jb)]
            at = ta
            for w, sz in zip(range(ja, jb), size):
                t[w] = at
                at += (tb - ta) * sz / sum(size)
    matched_ph = sum(1 for pi, idx in enumerate(first)
                     if any(j in pairs for j in range(idx, idx + len(phrases[pi].split()))))
    with open(os.path.join(out, name + ".txt"), "w") as f:
        f.write(",".join(str(int(round(s * 1000))) for s in starts) + "\n")
        f.write(",".join(str(int(round(v * 1000))) for v in t) + "\n")
    print(f"{name}: {'Fajr ' if len(phrases) == 14 else ''}{len(known)}/{len(exp)} words, "
          f"{matched_ph}/{len(phrases)} phrases heard, starts " + " ".join(f"{s:.1f}" for s in starts))
