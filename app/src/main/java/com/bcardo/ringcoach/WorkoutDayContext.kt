package com.bcardo.ringcoach

/** A same-date declaration supplies identity only; it never supplies completed performance. */
internal object WorkoutDayContext {
    private val day = Regex("(?i)(?<![a-z0-9])day\\s*([1-9][0-9]?)(?![0-9])")
    private val futureOrHistory = Regex("明天|后天|下次|昨天|前天|上次|之前|历史|数据库|修改|更正|放错|计划|打算|tomorrow|yesterday|next|plan", RegexOption.IGNORE_CASE)
    private val number = Regex("^\\s*(\\d+)(?:\\.\\s+|、\\s*)")

    fun declarations(text: String): List<Int> = text.lineSequence().filter { line ->
            !futureOrHistory.containsMatchIn(line) &&
                (line.trim().startsWith("day", true) || line.contains("今天") || line.contains("今日") || line.contains("today", true))
        }.flatMap { day.findAll(it).map { match -> match.groupValues[1].toInt() } }.distinct().toList()

    fun declared(text: String): Int? = declarations(text).singleOrNull()
    fun selected(turn: PendingWorkoutTurn): Int? = declarations(turn.input).let {
        if (it.isEmpty()) turn.declaredDay else it.singleOrNull()
    }

    fun dayNumber(trainingDay: String): Int? = day.find(trainingDay)?.groupValues?.get(1)?.toInt()

    fun validate(turn: PendingWorkoutTurn, delta: WorkoutDelta, baselines: List<ExerciseBaseline>) {
        val selected = selected(turn)
        for (change in delta.changes.filter { it.operation in setOf("add", "replace", "resolve") }) {
            // An explicit exercise name can stand alone. Bare numbers must have a unique day + number mapping.
            if (change.evidence.contains(change.exercise)) continue
            // Locate the original line even when the model quoted only the performance after the number.
            val lines = turn.input.lineSequence().filter { it.contains(change.evidence) || change.evidence.contains(it) }
                .mapNotNull { number.find(it)?.groupValues?.get(1)?.toInt() }.distinct().toList()
            if (lines.isEmpty()) continue
            if (selected == null || lines.size != 1) throw WorkoutValidationException("numbered_day_ambiguous")
            val expected = baselines.filter { dayNumber(it.trainingDay) == selected && it.exerciseNumber == lines.single() }
                .map { it.exercise }.distinct()
            if (expected.size != 1 || expected.single() != change.exercise)
                throw WorkoutValidationException("numbered_exercise_mismatch")
        }
    }
}
