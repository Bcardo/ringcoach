package com.bcardo.ringcoach

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import android.content.Intent
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/** Explicit, staged owner setup; no personal prescription is compiled into the APK. */
@RunWith(AndroidJUnit4::class)
class SavedTrainingPlanOwnerSetupTest {
    @Test fun verifyTrainingModelAndPackagedPlan() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("saved_training_plan_verify") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val today = LocalDate.now()
        val plan = JournalStore(context).use { requireNotNull(SavedTrainingPlan.parse(it.readSettings("").routine)) }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        lateinit var model: WorkoutViewModel
        instrumentation.runOnMainSync {
            model = ViewModelProvider(activity)[WorkoutViewModel::class.java]
            model.sync(today)
        }
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            var busy = true
            instrumentation.runOnMainSync { busy = model.syncing }
            if (!busy) break
            Thread.sleep(100)
        }
        instrumentation.runOnMainSync {
            assertTrue(model.loaded)
            assertNull(model.notice)
            assertEquals(plan.exercises, model.baselines)
            assertEquals(plan.summary, model.planSummary)
        }
        JournalStore(context).use { store ->
            val facts = store.readCoachingContext(today, "").toJson()
            val prompt = context.assets.open("coach-system.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val packaged = CoachingRequestPackager.prepare(facts, prompt)
            assertEquals(facts.getString("routine"), packaged.retainedContext.getString("routine"))
            assertEquals(plan.exercises.size, packaged.retainedContext.getJSONArray("exercise_baselines").length())
        }
    }

    @Test fun applyStagedPlan() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("saved_training_plan_setup") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "saved-training-plan.txt")
        val routine = file.readText()
        val plan = requireNotNull(SavedTrainingPlan.parse(routine))
        require(plan.effectiveDate <= LocalDate.now())
        JournalStore(context).use { store ->
            val before = store.readSettings("")
            val records = store.latestWorkoutRecords(LocalDate.now())
            val saved = store.saveSettings(before.copy(routine = routine))
            assertEquals(before.diet, saved.diet)
            assertEquals(before.instructions, saved.instructions)
            val result = store.readCoachingContext(LocalDate.now(), "")
            assertEquals(plan.exercises, result.exercises)
            assertEquals(records, result.workoutRecords)
            assertEquals(routine, result.toJson().getString("routine"))
        }
        file.delete()
        ProgressRuntime.changed()
    }
}
