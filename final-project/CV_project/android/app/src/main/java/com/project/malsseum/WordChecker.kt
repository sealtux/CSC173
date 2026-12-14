package com.project.malsseum

import android.content.Context

/** Result of looking up one word: its dictionary form, CEFR level, and whether OCR mistakes were fixed. */
data class WordHit(val word: String, val level: String, val ocrFixed: Boolean)

/**
 * Step 5d: Kotlin version of words.py.
 *   exact match → base form (running → run, went → go) → OCR fix (stpength → strength) → else unknown
 * Words not in CEFR-J / Octanove (names, made-up words) return null and are never flagged.
 */
class WordChecker(
    context: Context,
    files: List<String> = listOf(
        "cefrj-vocabulary-profile-1.5.csv",           // A1–B2
        "octanove-vocabulary-profile-c1c2-1.0.csv",   // C1–C2
    ),
) {
    companion object {
        val LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
        const val FUZZY_MIN_LEN = 5      // don't "correct" short words — too ambiguous

        // letter pairs OCR commonly mixes up; only these may be swapped by the OCR fix
        private val OCR_CONFUSIONS: Set<String> = listOf(
            "rp", "nh", "il", "lt", "ij", "ce", "co", "eo", "ao", "uv", "vy",
            "mn", "bh", "ft", "gq", "cg", "dc", "kx", "un",
        ).map { it.toCharArray().sorted().joinToString("") }.toSet()

        private val IRREGULAR = mapOf(
            "was" to "be", "were" to "be", "is" to "be", "are" to "be", "am" to "be", "been" to "be",
            "has" to "have", "had" to "have", "did" to "do", "does" to "do", "done" to "do",
            "went" to "go", "gone" to "go", "saw" to "see", "seen" to "see", "came" to "come",
            "took" to "take", "taken" to "take", "got" to "get", "gotten" to "get", "made" to "make",
            "knew" to "know", "known" to "know", "thought" to "think", "told" to "tell", "said" to "say",
            "found" to "find", "gave" to "give", "given" to "give", "felt" to "feel", "left" to "leave",
            "kept" to "keep", "brought" to "bring", "bought" to "buy", "caught" to "catch",
            "fought" to "fight", "taught" to "teach", "ran" to "run", "began" to "begin", "begun" to "begin",
            "wrote" to "write", "written" to "write", "spoke" to "speak", "spoken" to "speak",
            "broke" to "break", "broken" to "break", "chose" to "choose", "chosen" to "choose",
            "fell" to "fall", "fallen" to "fall", "held" to "hold", "stood" to "stand",
            "understood" to "understand", "lost" to "lose", "met" to "meet", "paid" to "pay",
            "sent" to "send", "spent" to "spend", "built" to "build", "slept" to "sleep", "won" to "win",
            "ate" to "eat", "eaten" to "eat", "drank" to "drink", "drove" to "drive", "flew" to "fly",
            "forgot" to "forget", "forgotten" to "forget", "hid" to "hide", "hidden" to "hide",
            "rode" to "ride", "rose" to "rise", "risen" to "rise", "shook" to "shake", "stole" to "steal",
            "stolen" to "steal", "threw" to "throw", "thrown" to "throw", "woke" to "wake", "wore" to "wear",
            "sang" to "sing", "swam" to "swim", "struck" to "strike", "bound" to "bind", "slain" to "slay",
            "men" to "man", "women" to "woman", "children" to "child", "feet" to "foot", "teeth" to "tooth",
            "mice" to "mouse", "better" to "good", "best" to "good", "worse" to "bad", "worst" to "bad",
        )

        // (suffix, replacement), tried in order: stories → story, making → make, played → play …
        private val SUFFIX_RULES = listOf(
            "ies" to "y", "ied" to "y", "ier" to "y", "iest" to "y",
            "es" to "", "s" to "",
            "ing" to "", "ing" to "e",
            "ed" to "", "ed" to "e",
            "est" to "", "est" to "e", "er" to "", "er" to "e",
            "ly" to "",
        )

        private val WORD_RE = Regex("[A-Za-z]+(?:'[A-Za-z]+)?")
    }

    private val vocab = HashMap<String, String>()                  // word → easiest CEFR level
    private val byLength = HashMap<Int, MutableList<String>>()     // for fast OCR-fix lookups

    init {
        for (file in files) {
            context.assets.open(file).bufferedReader().useLines { lines ->
                var header: List<String>? = null
                for (line in lines) {
                    if (line.isBlank()) continue
                    val cols = parseCsvLine(line)
                    if (header == null) {
                        header = cols.map { it.trim().removePrefix("\uFEFF") }
                        continue
                    }
                    val h = header!!
                    val hw = h.indexOf("headword")
                    val lv = h.indexOf("CEFR")
                    if (hw < 0 || lv < 0 || cols.size <= maxOf(hw, lv)) continue
                    val level = cols[lv].trim().uppercase()
                    if (level !in LEVELS) continue
                    // some headwords list variants: "a.m./A.M./am/AM"
                    for (form in cols[hw].split("/")) {
                        val w = form.trim().lowercase()
                        if (w.isEmpty() || ' ' in w) continue           // skip multi-word phrases
                        val old = vocab[w]
                        if (old == null || rank(level) < rank(old)) vocab[w] = level
                    }
                }
            }
        }
        for (w in vocab.keys) byLength.getOrPut(w.length) { mutableListOf() }.add(w)
    }

    val size get() = vocab.size

    fun rank(level: String) = LEVELS.indexOf(level)

    /** Split text into words (letters and apostrophes only). */
    fun words(text: String): List<String> = WORD_RE.findAll(text).map { it.value }.toList()

    /** Look up one word; null if it isn't in the lists. */
    fun lookup(raw: String): WordHit? {
        val word = raw.lowercase()
        if (word.length < 2) return null
        val forms = baseForms(word)
        for (f in forms) vocab[f]?.let { return WordHit(f, it, false) }
        for (f in forms) ocrFix(f)?.let { return WordHit(it, vocab.getValue(it), true) }
        return null
    }

    fun isDifficult(hit: WordHit, readerLevel: String) = rank(hit.level) > rank(readerLevel)

    private fun baseForms(word: String): List<String> {
        val out = mutableListOf(word)
        IRREGULAR[word]?.let { out.add(it) }
        if ('\'' in word) out.add(word.substringBefore('\''))       // he's → he
        for ((suffix, rep) in SUFFIX_RULES) {
            if (word.endsWith(suffix) && word.length - suffix.length >= 2) {
                val stem = word.dropLast(suffix.length)
                out.add(stem + rep)
                if (rep.isEmpty() && stem.length >= 3 && stem[stem.length - 1] == stem[stem.length - 2]) {
                    out.add(stem.dropLast(1))                       // running → runn → run
                }
            }
        }
        return out
    }

    /** Positions where two same-length words differ, or null if a difference isn't an OCR-style mix-up. */
    private fun lettersOff(a: String, b: String): Int? {
        var off = 0
        for (i in a.indices) {
            if (a[i] != b[i]) {
                val pair = charArrayOf(a[i], b[i]).sorted().joinToString("")
                if (pair !in OCR_CONFUSIONS) return null
                off++
            }
        }
        return off
    }

    private fun ocrFix(word: String): String? {
        if (word.length < FUZZY_MIN_LEN) return null
        val maxOff = if (word.length >= 8) 2 else 1
        var best: String? = null
        var bestOff = maxOff + 1
        var tie = false
        for (cand in byLength[word.length] ?: return null) {
            val off = lettersOff(word, cand) ?: continue
            if (off == 0) continue
            if (off < bestOff) { best = cand; bestOff = off; tie = false }
            else if (off == bestOff) tie = true
        }
        return if (best == null || tie) null else best
    }

    /** Minimal CSV splitter that respects "quoted, fields". */
    private fun parseCsvLine(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> { out.add(sb.toString()); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}