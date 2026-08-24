package com.draftbench.tools.text

/**
 * Feature 36 — writing checks.
 *
 * **What this is:** a rule-based checker for typography, punctuation, repeated
 * words and a curated list of common misspellings.
 *
 * **What this is not:** a dictionary spell-checker. Doing that properly needs a
 * word list of a hundred thousand entries plus morphology, and the spec's plan
 * was LanguageTool's offline rule sets, which are ~14 MB and not in this build.
 * Rather than ship something that quietly misses most typos while looking like a
 * spell-checker, this reports exactly the classes of problem it can find and says
 * plainly what it cannot.
 */
object TextCheckEngine {

    enum class Severity { PROBLEM, STYLE, TYPOGRAPHY }

    data class Finding(
        val severity: Severity,
        val rule: String,
        val message: String,
        val excerpt: String,
        val offset: Int,
        val suggestion: String?,
    )

    data class Report(
        val findings: List<Finding>,
        val words: Int,
        val sentences: Int,
        val averageSentenceWords: Int,
        val readingMinutes: Int,
    )

    fun check(text: String, checkTypography: Boolean = true): Report {
        val findings = mutableListOf<Finding>()

        findings += doubledWords(text)
        findings += misspellings(text)
        findings += punctuationProblems(text)
        findings += unbalanced(text)
        findings += longSentences(text)
        if (checkTypography) findings += typography(text)

        val words = Regex("\\b[\\p{L}']+\\b").findAll(text).count()
        val sentenceCount = Regex("[.!?]+(\\s|$)").findAll(text).count().coerceAtLeast(1)

        return Report(
            findings = findings.sortedBy { it.offset },
            words = words,
            sentences = sentenceCount,
            averageSentenceWords = words / sentenceCount,
            // 220 wpm is a reasonable silent-reading pace for prose.
            readingMinutes = (words / 220.0).let { if (it < 1) 1 else Math.round(it).toInt() },
        )
    }

    /** "the the" — the single most common editing slip, and invisible when reading. */
    private fun doubledWords(text: String): List<Finding> =
        Regex("\\b(\\p{L}+)(\\s+)\\1\\b", RegexOption.IGNORE_CASE)
            .findAll(text)
            .filter { it.groupValues[1].lowercase() !in ALLOWED_DOUBLES }
            .map { match ->
                Finding(
                    severity = Severity.PROBLEM,
                    rule = "Repeated word",
                    message = "\"${match.groupValues[1]}\" appears twice in a row",
                    excerpt = excerptAt(text, match.range.first),
                    offset = match.range.first,
                    suggestion = match.groupValues[1],
                )
            }.toList()

    private val ALLOWED_DOUBLES = setOf("had", "that", "very", "no", "sing")

    private fun misspellings(text: String): List<Finding> {
        val out = mutableListOf<Finding>()
        Regex("\\b[\\p{L}']+\\b").findAll(text).forEach { match ->
            val word = match.value
            val fix = COMMON_MISSPELLINGS[word.lowercase()] ?: return@forEach
            out += Finding(
                severity = Severity.PROBLEM,
                rule = "Likely misspelling",
                message = "\"$word\" is usually \"$fix\"",
                excerpt = excerptAt(text, match.range.first),
                offset = match.range.first,
                suggestion = matchCase(word, fix),
            )
        }
        return out
    }

    private fun punctuationProblems(text: String): List<Finding> {
        val out = mutableListOf<Finding>()

        Regex("\\s+[,.;:!?]").findAll(text).forEach { match ->
            out += Finding(
                Severity.TYPOGRAPHY,
                "Space before punctuation",
                "There is a space before \"${match.value.trim()}\"",
                excerptAt(text, match.range.first),
                match.range.first,
                match.value.trim(),
            )
        }

        Regex("[,.;:!?]{2,}").findAll(text)
            .filter { it.value != "..." && it.value != "!!" && it.value != "??" }
            .forEach { match ->
                out += Finding(
                    Severity.TYPOGRAPHY,
                    "Repeated punctuation",
                    "\"${match.value}\" looks unintentional",
                    excerptAt(text, match.range.first),
                    match.range.first,
                    match.value.first().toString(),
                )
            }

        // A lowercase letter straight after a full stop is usually a missed capital,
        // though abbreviations trip it — hence "style", not "problem".
        Regex("[.!?]\\s+([a-z])").findAll(text).forEach { match ->
            out += Finding(
                Severity.STYLE,
                "Sentence not capitalised",
                "\"${match.groupValues[1]}\" starts a sentence in lower case",
                excerptAt(text, match.range.first),
                match.range.first,
                match.groupValues[1].uppercase(),
            )
        }

        Regex("  +").findAll(text).forEach { match ->
            out += Finding(
                Severity.TYPOGRAPHY,
                "Double space",
                "${match.value.length} spaces in a row",
                excerptAt(text, match.range.first),
                match.range.first,
                " ",
            )
        }
        return out
    }

    private fun unbalanced(text: String): List<Finding> {
        val out = mutableListOf<Finding>()
        listOf('(' to ')', '[' to ']', '{' to '}').forEach { (open, close) ->
            val opens = text.count { it == open }
            val closes = text.count { it == close }
            if (opens != closes) {
                out += Finding(
                    Severity.PROBLEM,
                    "Unbalanced brackets",
                    "$opens \"$open\" but $closes \"$close\"",
                    "",
                    0,
                    null,
                )
            }
        }
        val doubleQuotes = text.count { it == '"' }
        if (doubleQuotes % 2 != 0) {
            out += Finding(
                Severity.PROBLEM,
                "Unbalanced quotes",
                "There is an odd number of straight quotation marks",
                "",
                0,
                null,
            )
        }
        return out
    }

    private fun longSentences(text: String): List<Finding> {
        val out = mutableListOf<Finding>()
        var offset = 0
        text.split(Regex("(?<=[.!?])\\s+")).forEach { sentence ->
            val words = Regex("\\b[\\p{L}']+\\b").findAll(sentence).count()
            if (words > 45) {
                out += Finding(
                    Severity.STYLE,
                    "Very long sentence",
                    "$words words — consider splitting it",
                    sentence.take(90).trim() + if (sentence.length > 90) "…" else "",
                    offset,
                    null,
                )
            }
            offset += sentence.length + 1
        }
        return out
    }

    private fun typography(text: String): List<Finding> {
        val out = mutableListOf<Finding>()

        if (text.contains('"') && (text.contains('“') || text.contains('”'))) {
            out += Finding(
                Severity.TYPOGRAPHY,
                "Mixed quotation marks",
                "This text uses both straight and curly quotes",
                "",
                0,
                null,
            )
        }
        if (text.contains(" - ") && (text.contains(" — ") || text.contains(" – "))) {
            out += Finding(
                Severity.TYPOGRAPHY,
                "Mixed dashes",
                "Both hyphens and dashes are used as separators",
                "",
                0,
                null,
            )
        }
        Regex("[ \\t]+$", RegexOption.MULTILINE).findAll(text).forEach { match ->
            out += Finding(
                Severity.TYPOGRAPHY,
                "Trailing whitespace",
                "A line ends with spaces",
                "",
                match.range.first,
                "",
            )
        }
        return out
    }

    private fun excerptAt(text: String, offset: Int): String {
        val from = (offset - 32).coerceAtLeast(0)
        val to = (offset + 44).coerceAtMost(text.length)
        return (if (from > 0) "…" else "") +
            text.substring(from, to).replace(Regex("\\s+"), " ").trim() +
            (if (to < text.length) "…" else "")
    }

    private fun matchCase(original: String, replacement: String): String = when {
        original.all { it.isUpperCase() } -> replacement.uppercase()
        original.firstOrNull()?.isUpperCase() == true -> replacement.replaceFirstChar { it.uppercase() }
        else -> replacement
    }

    /**
     * Hand-curated. Every entry is a word whose misspelling is unambiguous, so a
     * correction is never wrong in context — which is why there is no "their/there"
     * here: choosing between those needs to understand the sentence.
     */
    private val COMMON_MISSPELLINGS: Map<String, String> = mapOf(
        "teh" to "the", "adn" to "and", "recieve" to "receive", "recieved" to "received",
        "seperate" to "separate", "seperated" to "separated", "definately" to "definitely",
        "occured" to "occurred", "occuring" to "occurring", "neccessary" to "necessary",
        "necesary" to "necessary", "accomodate" to "accommodate", "acheive" to "achieve",
        "acheived" to "achieved", "adress" to "address", "arguement" to "argument",
        "begining" to "beginning", "beleive" to "believe", "buisness" to "business",
        "calender" to "calendar", "cemetary" to "cemetery", "changable" to "changeable",
        "collegue" to "colleague", "comming" to "coming", "commited" to "committed",
        "compeltely" to "completely", "concious" to "conscious", "curiousity" to "curiosity",
        "decieve" to "deceive", "dissapear" to "disappear", "dissapoint" to "disappoint",
        "embarass" to "embarrass", "enviroment" to "environment", "existance" to "existence",
        "familar" to "familiar", "finaly" to "finally", "foriegn" to "foreign",
        "goverment" to "government", "grammer" to "grammar", "gaurd" to "guard",
        "happend" to "happened", "harrass" to "harass", "immediatly" to "immediately",
        "independant" to "independent", "intrest" to "interest", "knowlege" to "knowledge",
        "liason" to "liaison", "libary" to "library", "maintainance" to "maintenance",
        "managment" to "management", "millenium" to "millennium", "noticable" to "noticeable",
        "occassion" to "occasion", "occassionally" to "occasionally", "paralell" to "parallel",
        "particulary" to "particularly", "perfomance" to "performance", "perseverence" to "perseverance",
        "personel" to "personnel", "posession" to "possession", "prefered" to "preferred",
        "presance" to "presence", "priviledge" to "privilege", "probaly" to "probably",
        "publically" to "publicly", "questionaire" to "questionnaire", "reccomend" to "recommend",
        "recomend" to "recommend", "refered" to "referred", "relevent" to "relevant",
        "religous" to "religious", "remeber" to "remember", "resistence" to "resistance",
        "responsable" to "responsible", "rythm" to "rhythm", "scedule" to "schedule",
        "sieze" to "seize", "similiar" to "similar", "sincerly" to "sincerely",
        "succesful" to "successful", "successfull" to "successful", "supercede" to "supersede",
        "suprise" to "surprise", "temperture" to "temperature", "tommorow" to "tomorrow",
        "tommorrow" to "tomorrow", "truely" to "truly", "unfortunatly" to "unfortunately",
        "untill" to "until", "usualy" to "usually", "vaccum" to "vacuum",
        "wierd" to "weird", "wich" to "which", "writting" to "writing",
        "yeild" to "yield", "alot" to "a lot", "infact" to "in fact",
        "aswell" to "as well", "atleast" to "at least", "ofcourse" to "of course",
        "thier" to "their", "freind" to "friend", "peice" to "piece",
        "beleived" to "believed", "diffrent" to "different", "diffrence" to "difference",
        "espeically" to "especially", "excerise" to "exercise", "experiance" to "experience",
        "explaination" to "explanation", "fourty" to "forty", "greatful" to "grateful",
        "hight" to "height", "ignorence" to "ignorance", "improvment" to "improvement",
        "instaed" to "instead", "jist" to "gist", "lenght" to "length",
        "lisence" to "licence", "medcine" to "medicine", "mispell" to "misspell",
        "neice" to "niece", "occassional" to "occasional", "orginal" to "original",
        "payed" to "paid", "peaple" to "people", "pernament" to "permanent",
        "reciept" to "receipt", "reguarding" to "regarding", "seldomly" to "seldom",
        "strenght" to "strength", "suggestin" to "suggestion", "thankyou" to "thank you",
        "twelth" to "twelfth", "tyrany" to "tyranny", "vegatables" to "vegetables",
        "visable" to "visible", "wanna" to "want to", "watchs" to "watches",
        "wheras" to "whereas", "whther" to "whether", "wonderfull" to "wonderful",
    )
}
