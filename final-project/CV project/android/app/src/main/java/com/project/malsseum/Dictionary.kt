package com.project.malsseum

import android.content.Context

/**
 * Offline meanings: loads definitions.csv (word, pos, definition) made from WordNet
 * by make_definitions.py on the laptop.
 */
class Dictionary(context: Context, file: String = "definitions.csv") {

    private val meanings = HashMap<String, String>()

    init {
        context.assets.open(file).bufferedReader().useLines { lines ->
            var first = true
            for (line in lines) {
                if (first) { first = false; continue }           // skip header
                if (line.isBlank()) continue
                val cols = parseCsvLine(line)
                if (cols.size >= 3) meanings[cols[0].lowercase()] = cols[2]
            }
        }
    }

    val size get() = meanings.size

    fun meaning(word: String): String? = meanings[word.lowercase()]

    /** Minimal CSV splitter that respects "quoted, fields" (definitions often contain commas). */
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