package com.metrolist.shared.settings

const val HINGLISH_LANGUAGE_TAG = "hi-Latn"

fun canonicalAppLanguageTag(tag: String): String = if (tag.equals("hin", ignoreCase = true)) HINGLISH_LANGUAGE_TAG else tag

// The fork ships its own Hebrew catalog under this otherwise unused language tag and selects it by default.
const val FORK_HEBREW_LANGUAGE_TAG = "ary"
