package com.srj.ltdz.core

import android.content.Context
import java.util.Locale

enum class Language(val code: String, val nativeName: String) {
    EN("en", "English");

    companion object {
        fun fromCode(code: String?): Language? = entries.firstOrNull { it.code == code }

        fun fromSystemLocale(locale: String): Language {
            val primary = locale
                .split('_', '-', '.', '@')
                .firstOrNull()
                .orEmpty()
                .lowercase(Locale.US)
            return entries.firstOrNull { it.code == primary } ?: EN
        }

        fun fromEnvironment(): Language = fromSystemLocale(Locale.getDefault().language)
    }
}

/**
 * Loads translation catalogs from TOML files in assets/locales/ (same format as desktop).
 * Missing translations fall back to the English source key.
 */
class Translator(private val catalog: Map<String, String>) {
    fun tr(text: String): String = catalog[text] ?: text

    fun trArgs(text: String, vararg args: Pair<String, String>): String {
        var out = tr(text)
        for ((name, value) in args) {
            out = out.replace("{$name}", value)
        }
        return out
    }

    companion object {
        fun fromAssets(context: Context, language: Language): Translator {
            val assetPath = "locales/${language.code}.toml"
            val text = try {
                context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (_: Exception) {
                ""
            }
            return Translator(parseTomlCatalog(text))
        }

        fun fromToml(text: String): Translator = Translator(parseTomlCatalog(text))

        fun parseTomlCatalog(text: String): Map<String, String> {
            val map = HashMap<String, String>()
            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parsedKey = readTomlString(line, 0) ?: continue
                val afterKey = line.substring(parsedKey.second).trimStart()
                if (!afterKey.startsWith("=")) continue
                val afterEq = afterKey.substring(1).trimStart()
                val parsedVal = readTomlString(afterEq, 0) ?: continue
                map[parsedKey.first] = parsedVal.first
            }
            return map
        }

        private fun readTomlString(s: String, start: Int): Pair<String, Int>? {
            if (start >= s.length || s[start] != '"') return null
            val sb = StringBuilder()
            var i = start + 1
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    val next = s[i + 1]
                    when (next) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        else -> sb.append(next)
                    }
                    i += 2
                } else if (c == '"') {
                    return sb.toString() to (i + 1)
                } else {
                    sb.append(c)
                    i++
                }
            }
            return null
        }
    }
}
