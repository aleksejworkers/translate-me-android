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
