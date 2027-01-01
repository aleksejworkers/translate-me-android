package app.translateme.pipeline

import app.translateme.engine.Language

/** Opens a call in both languages, whatever the language of the phone. */
fun greetingIn(language: Language) = when (language) {
    Language.RU -> "Здравствуйте! Я говорю через автоматический переводчик. Пожалуйста, говорите короткими фразами и ждите перевода после каждой."
    Language.EN -> "Hello! I am speaking through an automatic translator. Please use short sentences and wait for the translation after each one."
    Language.DE -> "Guten Tag! Ich spreche über einen automatischen Übersetzer. Bitte sprechen Sie in kurzen Sätzen und warten Sie nach jedem Satz auf die Übersetzung."
    Language.PL -> "Dzień dobry! Rozmawiam przez automatycznego tłumacza. Proszę mówić krótkimi zdaniami i po każdym zdaniu poczekać na tłumaczenie."
    Language.UK -> "Добрий день! Я розмовляю через автоматичний перекладач. Будь ласка, говоріть короткими реченнями й після кожного чекайте на переклад."
}
