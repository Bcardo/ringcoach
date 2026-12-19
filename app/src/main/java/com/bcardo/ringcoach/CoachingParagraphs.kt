package com.bcardo.ringcoach

internal object CoachingParagraphs {
    fun fragmented(advice: CoachAdvice): Boolean = listOf(advice.training, advice.diet, advice.notes).any { section ->
        section.any { raw ->
            val text = raw.trim()
            Regex("(?i)^(?:training|diet|notes)\\s*[:\\[]").containsMatchIn(text) ||
                Regex("(?:我会先按|先按|你说|你感觉|这个|这种|这次的|这是)[，,:：、]*$").containsMatchIn(text) ||
                (section.size > 1 && text.length < 9 && !Regex("[。！？.!?]$").containsMatchIn(text) && section.any { it.length >= 40 })
        }
    }
}
