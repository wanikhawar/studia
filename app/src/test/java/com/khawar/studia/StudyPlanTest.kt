package com.khawar.studia
import com.khawar.studia.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
class StudyPlanTest {
    @Test fun planningInvariants() { com.khawar.studia.data.main() }

    @Test fun saveFileRoundTripAndLegacyMigration() {
        val legacy = AppData(subjects = listOf(Subject("s", "Math", exam = "2027-01-01",
            targetHours = 10, topics = listOf(Topic("a", "A", Status.DONE), Topic("b", "B")))),
            sessions = listOf(Session("one", "s", "a", 1000L, 120), Session("two", "s", "b", 2000L, 360),
                Session("general", "s", null, 3000L, 60)))
        val imported = DataFile.read(DataFile.json.encodeToString(AppData.serializer(), legacy)) as DataFile.Result.Ok
        val plan = imported.data.subjects.single()
        assertEquals(480, StudyPlan.target(plan))
        assertEquals(listOf(120, 360), plan.topics.map(StudyPlan::topic))
        assertEquals(60, plan.unassignedLoggedMinutes)
        assertEquals(legacy.sessions, imported.data.sessions)
        assertEquals(0.6, Calc.pace(plan, 540, LocalDate.of(2026, 12, 22))!!, 1e-9)
        val saved = DataFile.json.encodeToString(AppData.serializer(), imported.data)
        assertEquals(imported.data, (DataFile.read(saved) as DataFile.Result.Ok).data)
        val removed = imported.data.copy(subjects = listOf(StudyPlan.deleteTopic(StudyPlan.deleteTopic(plan, "a"), "b")),
            sessions = imported.data.sessions.map { it.copy(topicId = null) })
        val result = DataFile.read(DataFile.json.encodeToString(AppData.serializer(), removed)) as DataFile.Result.Ok
        assertEquals(0, StudyPlan.target(result.data.subjects.single()))
        assertEquals(540, result.data.subjects.single().unassignedLoggedMinutes)
        assertEquals(3, result.data.sessions.size)
        assertTrue(result.data.sessions.all { it.topicId == null })
    }
}
