package app.translateme

import app.translateme.engine.Language
import app.translateme.pipeline.amPm
import app.translateme.pipeline.digitsFirst
import app.translateme.pipeline.hasClockTime
import app.translateme.pipeline.lostNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumbersTest {
    private fun check(language: Language, vararg pairs: Pair<String, String>) =
        assertEquals(pairs.joinToString("\n") { it.second }, pairs.joinToString("\n") { digitsFirst(it.first, language) })

    @Test fun english() = check(
        Language.EN,
        "The appointment is at half past ten." to "The appointment is at 10:30.",
        "Come at a quarter to one." to "Come at 12:45.",
        "Come at quarter past 9." to "Come at 9:15.",
        "It leaves at twenty-five to six." to "It leaves at 5:35.",
        "It is ten minutes past three." to "It is 3:10.",
        "The train leaves at ten thirty." to "The train leaves at 10:30.",
        "We open at eight o'clock." to "We open at 8:00.",
        "Come at half past three in the afternoon." to "Come at 15:30.",
        "Come at 3 pm. Then wait." to "Come at 15:00. Then wait.",
        "Come at 3:30 p.m. today" to "Come at 15:30 today",
        "Come at 12 am or 12 PM" to "Come at 0:00 or 12:00",
        "The room is three hundred twelve." to "The room is 312.",
        "It costs two hundred and fifty euros." to "It costs 250 euros.",
        "One thousand three hundred dollars" to "1300 dollars",
        "one hundred people" to "100 people",
        "Call five five five, one two oh four." to "Call 5551204.",
        "In nineteen ninety five." to "In 1995.",
    )

    @Test fun englishIsLeftAlone() = listOf(
        "Take two tablets three times a day.", "A table for ten to twelve people.", "I am here.", "In twenty days", "One of them is a hundred.",
        "Half of the past ten years", "The twenty first of June", "It was at one hotel.", "10:30", "The army is at ten.",
    ).forEach { assertEquals(it, digitsFirst(it, Language.EN)) }

    @Test fun russian() = check(
        Language.RU,
        "Приём в половине одиннадцатого." to "Приём в 10:30.",
        "Приём в пол-одиннадцатого." to "Приём в 10:30.",
        "Сейчас полпервого" to "Сейчас 12:30",
        "Приходите без четверти пять." to "Приходите в 4:45.",
        "Без двадцати пяти час" to "12:35",
        "Приходите к без пяти шесть" to "Приходите к 5:55",
        "Приходите в четверть шестого." to "Приходите в 5:15.",
        "Приходите в десять минут четвёртого." to "Приходите в 3:10.",
        "Приходите в три часа дня." to "Приходите в 15:00.",
        "Приходите в половине третьего дня." to "Приходите в 14:30.",
        "Приходите в 5 вечера." to "Приходите в 17:00.",
        "Прилёт в два часа ночи, вылет в 12 ночи" to "Прилёт в 2:00, вылет в 0:00",
        "Приём в девять утра." to "Приём в 9:00.",
        "Это стоит полторы тысячи рублей." to "Это стоит 1500 рублей.",
        "Принимать по полторы таблетки." to "Принимать по 1,5 таблетки.",
        "Телефон пять пять пять один два три четыре." to "Телефон 5551234.",
    )

    @Test fun russianIsLeftAlone() = listOf(
        "По две таблетки три раза в день.", "Гол в половине второго тайма.", "Без пяти минут врач.", "Прошло десять минут.",
        "Полвека назад", "Мне сорок пять лет.", "Мы ждали три часа.", "Половина первого курса", "Кофе без сахара", "Полный час",
    ).forEach { assertEquals(it, digitsFirst(it, Language.RU)) }

    @Test fun germanTimes() = check(
        Language.DE,
        "Am Freitag um halb vier." to "Am Freitag um 3:30.",
        "Halb eins passt." to "12:30 passt.",
        "Um halb 4 am Nachmittag" to "Um 15:30",
        "Um Viertel nach drei" to "Um 3:15",
        "Um viertel vor neun" to "Um 8:45",
        "Um dreiviertel acht" to "Um 7:45",
        "um viertel vier" to "um 3:15",
        "Um zehn vor drei" to "Um 2:50",
        "Um fünf nach halb zehn" to "Um 9:35",
        "Um fünf vor halb zehn" to "Um 9:25",
        "Um fünfzehn Uhr dreißig." to "Um 15:30.",
        "Um drei Uhr nachmittags" to "Um 15:00",
        "Um 15 Uhr 30" to "Um 15:30",
        "Zwischen acht und zwölf Uhr" to "Zwischen acht und 12:00",
        "Um acht abends" to "Um 20:00",
        "Um sieben Uhr morgens" to "Um 7:00",
        "Null eins sieben zwei" to "0172",
    )

    @Test fun germanIsLeftAlone() = listOf(
        "Zwei Tabletten dreimal am Tag.", "Eine halbe Stunde", "Um 15:30 Uhr", "Ich habe eine Uhr.", "Zehn Minuten warten", "Nach drei Tagen",
    ).forEach { assertEquals(it, digitsFirst(it, Language.DE)) }

    @Test fun polishTimes() = check(
        Language.PL,
        "W piątek o wpół do czwartej mamy termin." to "W piątek o 3:30 mamy termin.",
        "Wpół do pierwszej." to "12:30.",
        "Kwadrans po trzeciej" to "3:15",
        "Za kwadrans dziewiąta" to "8:45",
        "kwadrans przed dziewiątą" to "8:45",
        "dziesięć po drugiej" to "2:10",
        "za dziesięć trzecia" to "2:50",
        "o piętnastej trzydzieści" to "o 15:30",
        "o dwudziestej pierwszej piętnaście" to "o 21:15",
        "o trzeciej po południu" to "o 15:00",
        "o ósmej rano" to "o 8:00",
        "o ósmej wieczorem" to "o 20:00",
        "do 8:30 wieczorem" to "do 20:30",
        "pięć zero jeden dwa" to "5012",
    )

    @Test fun polishIsLeftAlone() = listOf(
        "Dwie tabletki trzy razy dziennie.", "Pół godziny", "Po drugiej stronie ulicy", "Za pięć minut", "O 15:30", "W czwartek po południu",
    ).forEach { assertEquals(it, digitsFirst(it, Language.PL)) }

    @Test fun ukrainianTimes() = check(
        Language.UK,
        "У п'ятницю о пів на четверту є запис." to "У п'ятницю о 3:30 є запис.",
        "Пів на першу" to "12:30",
        "о пів до п’ятої" to "о 4:30",
        "о чверть на четверту" to "о 3:15",
        "Чверть по третій" to "3:15",
        "чверть після третьої" to "3:15",
        "За чверть четверта" to "3:45",
        "За десять четверта" to "3:50",
        "за п'ять хвилин перша" to "12:55",
        "Десять хвилин на четверту" to "3:10",
        "десять по третій" to "3:10",
        "о п'ятнадцятій тридцять" to "о 15:30",
        "о двадцять першій п'ятнадцять" to "о 21:15",
        "о третій годині дня" to "о 15:00",
        "О восьмій вечора" to "О 20:00",
        "о десятій ранку" to "о 10:00",
        "нуль шість сім" to "067",
    )

    @Test fun ukrainianIsLeftAlone() = listOf(
        "Приймайте по дві таблетки тричі на день.", "Пів години", "десять хвилин по другій вулиці", "За п'ять хвилин", "О 15:30", "о третій годині",
        "У мене чверть століття стажу",
    ).forEach { assertEquals(it, digitsFirst(it, Language.UK)) }

    @Test fun afternoonForEnglishReaders() {
        assertEquals("At 3:30 PM, 10:30 and 12:05 AM.", amPm("At 15:30, 10:30 and 0:05."))
        assertEquals("Score 25:10, 1:02:03", amPm("Score 25:10, 1:02:03"))
    }

    @Test fun checksBeforeTrusting() {
        assertTrue(hasClockTime("в 10:30"))
        assertFalse(hasClockTime("в 10"))
        assertFalse(lostNumber("Это 1500 рублей, 2 ночи", "It is 1,500 rubles, two nights"))
        assertTrue(lostNumber("Комната 312", "Room 321"))
        assertTrue(lostNumber("В 10:30", "At half past eleven"))
        assertFalse(lostNumber("1,5 литра", "1.5 liters"))
    }
}
