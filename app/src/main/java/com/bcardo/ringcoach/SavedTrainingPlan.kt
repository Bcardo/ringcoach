package com.bcardo.ringcoach

import java.time.LocalDate

/** Optional structured routine. Personal plans remain in saved settings, never APK assets. */
internal data class SavedTrainingPlan(val effectiveDate: LocalDate, val summary: String, val exercises: List<ExerciseBaseline>) {
    companion object {
        const val PREFIX = "# 训练计划 v1\n"

        fun parse(routine: String): SavedTrainingPlan? {
            val normalized = routine.replace("\r\n", "\n")
            if (!normalized.startsWith(PREFIX)) return null
            val lines = normalized.removePrefix(PREFIX).lines()
            require(lines.first().startsWith("生效日期："))
            val date = LocalDate.parse(lines.first().removePrefix("生效日期：").trim())
            val summary = lines.drop(1).takeWhile { !it.startsWith("## ") }.joinToString("\n").trim()
                .also { require(it.isNotBlank()) }
            val counts = mutableMapOf<String, Int>()
            var day = ""
            val exercises = buildList {
                for (line in lines.drop(1).dropWhile { !it.startsWith("## ") }) {
                if (line.isBlank()) continue
                if (line.startsWith("## ")) {
                    day = line.removePrefix("## ").trim().also { require(it.isNotBlank()) }
                    continue
                }
                require(day.isNotBlank())
                val match = requireNotNull(Regex("^(\\d+)\\. (.+?) \\| (.+)$").matchEntire(line))
                val name = match.groupValues[2].trim().also { require(it.isNotBlank()) }
                val notes = match.groupValues[3].trim().also { require(it.isNotBlank()) }
                val number = counts.getOrDefault(day, 0) + 1
                require(match.groupValues[1].toInt() == number)
                counts[day] = number
                add(ExerciseBaseline(day, name, notes, date, number, "planned_prescription"))
                }
            }
            require(exercises.size in 1..60)
            require(exercises.map { it.trainingDay to it.exercise }.distinct().size == exercises.size)
            return SavedTrainingPlan(date, summary, exercises)
        }
    }
}
