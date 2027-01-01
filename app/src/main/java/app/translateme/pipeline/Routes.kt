package app.translateme.pipeline

import app.translateme.engine.Language

/** One file may hold several languages. */
fun asrModel(language: Language) = when (language) {
    Language.EN, Language.RU, Language.UK -> "en-ru-uk"
    Language.DE -> "fr-de"
    Language.PL -> "pl-cs-sk"
}

/** The translation models on the way, in order. Most pairs have no direct model and go through English. */
fun translationModels(from: Language, to: Language): List<String> = when {
    // One model for both directions.
    setOf(from, to) == setOf(Language.RU, Language.UK) -> listOf("ruuk")
    from == Language.EN || to == Language.EN -> listOf(from.code + to.code)
    else -> listOf("${from.code}en", "en${to.code}")
}

/** Whether a talk between [me] and [peer] needs the model file with this [path]. */
fun neededFor(path: String, me: Language, peer: Language): Boolean {
    val (kind, name) = path.split('/')
    return when {
        kind == "tts" -> name == me.code || name == peer.code
        kind == "mt" -> name in translationModels(me, peer) + translationModels(peer, me)
        name.endsWith(".tzf") -> name.removeSuffix(".tzf") in setOf(asrModel(me), asrModel(peer))
        else -> true
    }
}

/**
 * The languages to start with. Version 0.1.0 knew only Russian owners, so whoever used the app [before] stays with it;
 * for the others the language of the phone is the best guess.
 */
fun startLanguages(me: String?, peer: String?, before: Boolean, phone: String): Pair<Language, Language> {
    fun find(code: String?) = Language.entries.find { it.code == code }
    val mine = find(me) ?: if (before) Language.RU else find(phone) ?: Language.EN
    return mine to (find(peer)?.takeIf { it != mine } ?: Language.entries.first { it != mine })
}
