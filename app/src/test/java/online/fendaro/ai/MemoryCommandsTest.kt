package online.fendaro.ai

import online.fendaro.ai.data.prefs.Profile
import online.fendaro.ai.domain.MemoryCommand
import online.fendaro.ai.domain.MemoryCommandParser
import online.fendaro.ai.domain.SensitiveDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.MonthDay

class MemoryCommandsTest {
    @Test fun specCommands() {
        val save = MemoryCommandParser.parse("Remember that my birthday is 16 July.") as MemoryCommand.Save
        assertEquals("My birthday is 16 July", save.fact); assertEquals("birthday", save.key); assertEquals("Personal", save.category)
        assertEquals("Study", (MemoryCommandParser.parse("Remember that I study every evening.") as MemoryCommand.Save).category)
        assertEquals(MemoryCommand.Forget("my birthday"), MemoryCommandParser.parse("Forget my birthday."))
        assertEquals(MemoryCommand.ShowAll, MemoryCommandParser.parse("What do you remember about me?"))
        assertEquals(MemoryCommand.DontRememberConversation, MemoryCommandParser.parse("Do not remember this conversation."))
        assertEquals(MemoryCommand.UpdateAge(null), MemoryCommandParser.parse("Update my age."))
        assertEquals(MemoryCommand.SetHabitReminders(false), MemoryCommandParser.parse("Stop using my habits for reminders."))
    }

    @Test fun notMemoryCommands() {
        assertNull(MemoryCommandParser.parse("Remember to buy milk"))
        assertNull(MemoryCommandParser.parse("Explain recursion"))
        assertNull(MemoryCommandParser.parse("Delete the second paragraph and rewrite it"))
    }

    @Test fun birthdays() {
        assertEquals(MonthDay.of(7, 16), MemoryCommandParser.birthdayIn("My birthday is 16 July")!!.monthDay)
        assertEquals(2007, MemoryCommandParser.birthdayIn("I was born on 16 July 2007")!!.year)
        assertEquals(MonthDay.of(3, 5), MemoryCommandParser.birthdayIn("my birthday is 05/03/2006")!!.monthDay)
    }

    @Test fun sensitive() {
        assertNotNull(SensitiveDetector.reason("my wifi password is abc123"))
        assertNotNull(SensitiveDetector.reason("I take medication for anxiety"))
        assertNull(SensitiveDetector.reason("I study every evening"))
    }

    @Test fun ageIsCalculatedFromBirthday() {
        val p = Profile(birthDate = "2007-07-16")
        assertEquals(19, p.age(LocalDate.of(2026, 12, 15)))
        assertEquals(19, p.age(LocalDate.of(2027, 7, 15)))
        assertEquals(20, p.age(LocalDate.of(2027, 7, 16)))
    }

    @Test fun statedAgeAgesForwardOnBirthdays() {
        val p = Profile(birthDate = "--07-16", statedAge = 19, statedAgeAt = "2026-12-15")
        assertEquals(19, p.age(LocalDate.of(2027, 7, 15)))
        assertEquals(20, p.age(LocalDate.of(2027, 7, 16)))
    }
}
