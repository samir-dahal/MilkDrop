package com.milkdrop.visualizer.ui

// Word lists adapted from MilkDrop 2 Web through BeatDrop.
// Copyright (c) 2026 Ryan Geiss. SPDX-License-Identifier: Apache-2.0
internal object PresetNameFilter {
    private val substrings = listOf(
        "fuck", "fucvk", "fukc", "phuck", "phuk", "phuq", "fuq", "fck", "shit", "schite", "bitch",
        "bastard", "cunt", "asshole", "asswipe", "dumbass", "butthole", "bellend", "douche", "dick",
        "pussy", "pussies", "pussied", "penis", "penile", "peniles", "vagina", "clit", "boob", "nipple",
        "orgasm", "porn", "dildo", "masturb", "blowjob", "handjob", "footjob", "fingerbang", "schlong",
        "jizz", "sperm", "ejacul", "bukkake", "hentai", "milf", "queef", "queaf", "spooge", "felch",
        "coitus", "copulat", "sodom", "incest", "molest", "beastial", "brothel", "prostitut", "whore",
        "whorish", "slut", "horny", "erotic", "phallic", "faggot", "nigga", "nigger", "shemale", "tranny",
        "retard", "mongoloid", "piss", "poop", "fecal", "rectum", "defec", "urinat", "caralho", "cao ni ma",
        "blow job", "hand job", "jerk off", "ass wipe", "sex toy", "satan",
    )
    private val words = listOf(
        "ass", "asses", "asss", "anal", "anally", "aenal", "anus", "arse", "cock", "cocks", "kock",
        "cocksuck", "cum", "cums", "cumming", "cumblast", "tit", "tits", "titty", "titties", "tiddy",
        "rape", "raped", "rapes", "rapist", "sex", "sexual", "sexually", "fag", "fags", "fagging", "gook",
        "negro", "pedo", "semen", "orgy", "wanker", "wankery", "prick", "muff", "pubes", "pubic", "fap",
        "boner", "erection", "rectal", "fuk", "fukn", "fukabout", "fukaboot", "fukedupness", "fux",
        "fuxdup", "shat", "azz", "goddamn", "puta",
    )

    private data class Term(val text: String, val wholeWord: Boolean) {
        fun matches(name: String, start: Int): Boolean {
            val end = start + text.length
            if (end > name.length) return false
            if (wholeWord && (
                    (start > 0 && Character.isLetter(name.codePointBefore(start))) ||
                        (end < name.length && Character.isLetter(name.codePointAt(end)))
                    )) return false
            return text.indices.all { text[it] == fold(name[start + it]) }
        }
    }

    private val termsByInitial = (
        substrings.sortedByDescending(String::length).map { Term(it, false) } +
            words.sortedByDescending(String::length).map { Term(it, true) }
        ).groupBy { it.text.first() }

    /** Mask the displayed text without changing its filename or search tokens. */
    fun mask(name: String): String {
        var result: StringBuilder? = null
        var start = 0
        while (start < name.length) {
            val match = termsByInitial[fold(name[start])]?.firstOrNull { it.matches(name, start) }
            if (match == null) {
                start++
            } else {
                val masked = result ?: StringBuilder(name).also { result = it }
                for (index in start until start + match.text.length) masked[index] = '*'
                start += match.text.length
            }
        }
        return result?.toString() ?: name
    }

    private fun fold(char: Char): Char = when (char) {
        in 'A'..'Z' -> char + ('a' - 'A')
        'ſ' -> 's'
        'K' -> 'k'
        else -> char
    }
}
