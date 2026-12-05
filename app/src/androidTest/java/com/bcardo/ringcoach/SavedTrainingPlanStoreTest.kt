package com.bcardo.ringcoach

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SavedTrainingPlanStoreTest {
    @Test fun currentPlanReplacesReferenceOrderingWithoutChangingHistoricalFacts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "training-plan-${UUID.randomUUID()}.db"
        val day = LocalDate.of(2026, 6, 12)
        try {
            JournalStore(context, name).use { store ->
                val settings = CoachingSettings("Old routine", "Synthetic diet", "Synthetic instructions")
                val old = ExerciseBaseline("Old day", "Old exercise", "Original reference", day.minusDays(1))
                store.saveImportedSettings(settings, SettingsImport(settings, emptyList(), listOf(old), "synthetic"))
                store.save(JournalDraft(day.minusDays(1), training = "Old exercise 10 kg x 8"))
                store.applyWorkoutExtraction(store.nextPendingWorkout()!!, WorkoutExtraction(listOf(
                    WorkoutObservation("Old exercise", "10 kg x 8", "Old exercise 10 kg x 8", "completed")), emptyList()))
                val before = store.readCoachingContext(day, "")
                val routine = SavedTrainingPlan.PREFIX + "生效日期：$day\nFlexible seven-day template\n## Day 1\n1. New exercise | 2 x 8; estimate"
                store.saveSettings(settings.copy(routine = routine))
                val current = store.readCoachingContext(day, "")
                assertEquals(listOf("New exercise"), current.exercises.map { it.exercise })
                assertEquals("planned_prescription", current.exercises.single().recordKind)
                assertEquals(before.workoutRecords, current.workoutRecords)
                assertEquals(before.journals, current.journals)
                assertEquals(settings.diet, current.settings.diet)
                assertEquals(settings.instructions, current.settings.instructions)
                assertEquals(listOf(old), store.readCoachingContext(day.minusDays(1), "").exercises)
                assertEquals(1, store.workoutHistory("Old exercise", day).size)
                assertEquals(routine, current.toJson().getString("routine"))
            }
        } finally { context.deleteDatabase(name) }
    }
}
