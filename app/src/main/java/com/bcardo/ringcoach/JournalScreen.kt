package com.bcardo.ringcoach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
internal fun JournalApp(
    journal: JournalViewModel, settings: SettingsViewModel, coach: CoachViewModel,
    workouts: WorkoutViewModel, coachHistory: CoachHistoryViewModel, nutrition: NutritionViewModel,
    photos: PhotoMealViewModel, today: LocalDate, probe: HealthConnectProbe?, probeContent: @Composable () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf("home") }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    val pageStates = rememberSaveableStateHolder()
    var lastToday by rememberSaveable { mutableStateOf(today.toString()) }
    var archiveDate by rememberSaveable { mutableStateOf<String?>(null) }
    var journalDateInput by rememberSaveable { mutableStateOf(journal.draft.date.toString()) }
    LaunchedEffect(journal.draft.date) { journalDateInput = journal.draft.date.toString() }
    val destination = restoredDestination(tab)
    LaunchedEffect(tab) { if (tab != destination) tab = destination }
    val enabled = !journal.loading && !journal.saving && !journal.loadFailed && !photos.working
    val workRevision by ProgressRuntime.revision.collectAsState()
    LaunchedEffect(workRevision, today) {
        coach.reload(today); workouts.sync(today); nutrition.sync(today)
        if (destination == "journal_archive") coachHistory.reload()
    }
    LaunchedEffect(coach.progressStage, coach.pendingProgressDate, coach.foreground) {
        if (coach.progressStage == "waiting_health" && coach.foreground)
            coach.captureProgressHealth(probe, coach.pendingProgressDate?.let(LocalDate::parse) ?: today)
    }
    LaunchedEffect(destination, today) {
        workouts.sync(today); nutrition.sync(today)
        if (destination == "journal_archive") coachHistory.reload()
    }
    LaunchedEffect(destination, today, coach.nightlySnapshot) {
        if (destination == "recovery") coachHistory.loadRecovery(today)
    }
    LaunchedEffect(today, journal.loading) {
        if (!journal.loading && lastToday != today.toString()) {
            if (journal.draft.date.toString() == lastToday && !journal.hasChanges && photos.attachments.isEmpty()) journal.openDay(today)
            lastToday = today.toString()
        }
    }
    BackHandler(enabled = settingsOpen || destination != "home") {
        if (diagnostics) diagnostics = false else if (settingsOpen) settingsOpen = false
        else { coachHistory.closeDetail(); tab = parentDestination(destination) }
    }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Scaffold(bottomBar = {
            NavigationBar {
                for ((target, title) in PRIMARY_DESTINATIONS) {
                    NavigationBarItem(selected = primaryDestination(destination) == target, onClick = {
                        coachHistory.closeDetail()
                        tab = target; settingsOpen = false; diagnostics = false
                    }, icon = { Text(title) })
                }
            }
        }) { padding ->
            // Keep scroll and expanded plan rows when a page leaves the composition.
            val pageKey = if (settingsOpen) { if (diagnostics) "diagnostics" else "settings" } else destination
            pageStates.SaveableStateProvider(pageKey) {
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(scroll).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (settingsOpen) { if (diagnostics) "健康连接与诊断" else "设置" }
                            else when (destination) { "training" -> "训练"; "journal" -> "日志"; "journal_archive" -> "以往记录"; "recovery" -> "恢复详情"; else -> "今日" },
                            style = MaterialTheme.typography.headlineLarge)
                        TextButton(onClick = { if (settingsOpen) { if (diagnostics) diagnostics = false else settingsOpen = false }
                            else settingsOpen = true }) { Text(if (settingsOpen) "返回" else "设置") }
                    }
                    if (settingsOpen) {
                        if (diagnostics) probeContent() else {
                            SettingsEditor(settings, coach, today)
                            TextButton(onClick = { diagnostics = true }) { Text("Health Connect · 连接与诊断") }
                        }
                    } else when (destination) {
                        "home" -> {
                            Text(today.toString())
                            val feedback = coach.dailyCoaching?.takeIf { it.date == today }
                            val card = feedback?.card
                            ProgressStatus(coach, today) { coach.retryProgress(probe) }
                            DailyDecisionPanel(today, feedback) { tab = "training" }
                            DailyNightPanel(today, coach.foreground)
                            TextButton(onClick = { tab = "recovery" }) { Text("查看恢复趋势") }
                            DailyIntakeCard(nutrition.days.firstOrNull { it.date == today }, nutrition.syncing,
                                card)
                        }
                        "training" -> {
                            val card = coach.dailyCoaching?.takeIf { it.date == today }?.card
                            Text(today.toString())
                            Text("今日训练建议", style = MaterialTheme.typography.titleLarge)
                            if (card != null) {
                                Text("更新于 ${coachCardTimestamp(card.createdAt)}", style = MaterialTheme.typography.bodySmall)
                                card.advice.training.forEach { Text("• $it") }
                            } else Text("今日暂无训练建议。可在日志中向教练提问。")
                            ProgressStatus(coach, today) { coach.retryProgress(probe) }
                            HorizontalDivider()
                            Text("训练计划与最新进度", style = MaterialTheme.typography.titleLarge)
                            WorkoutScreen(workouts, today, readOnly = true)
                        }
                        "journal" -> {
                            TextButton(onClick = { archiveDate = null; tab = "journal_archive" }) { Text("查看以往日志与建议") }
                            JournalLoadState(journal)
                            ProgressComposer(journal, photos, enabled, today, journalDateInput, { journalDateInput = it }) {
                                photos.submitProgress(journal.submissionId, journal.draft, { entry ->
                                    journal.acceptSaved(entry); coach.queueProgress(); coach.refreshNightly(); coach.captureProgressHealth(probe, entry.draft.date)
                                    if (entry.draft.date == today) tab = "home"
                                }) {
                                    workouts.sync(today); nutrition.sync(today)
                                }
                            }
                            ProgressStatus(coach, today) { coach.retryProgress(probe) }
                            if (coach.dailyCoaching?.takeIf { it.date == today }?.card != null) {
                                OutlinedButton(onClick = { tab = "home" }) { Text("查看今日建议") }
                            }
                        }
                        "journal_archive" -> {
                            TextButton(onClick = { coachHistory.closeDetail(); tab = "journal" }) { Text("返回日志") }
                            ProgressHistory(journal, nutrition, coachHistory, archiveDate?.let(LocalDate::parse)) { date ->
                                archiveDate = date.toString(); coachHistory.selectRecoveryDate(date)
                            }
                        }
                        "recovery" -> {
                            TextButton(onClick = { tab = "home" }) { Text("返回今日") }
                            RecoveryHistoryPanel(coachHistory, today)
                            TextButton(onClick = {
                                val date = coachHistory.recoveryDate ?: today
                                archiveDate = date.toString(); coachHistory.selectRecoveryDate(date); tab = "journal_archive"
                            }) { Text("查看当天日志与建议") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalLoadState(journal: JournalViewModel) {
    if (journal.loading) Text("正在读取日志…")
    if (journal.loadFailed) {
        Text("无法读取日志")
        OutlinedButton(onClick = journal::reload) { Text("重试") }
    }
}

@Composable
private fun ProgressComposer(journal: JournalViewModel, photos: PhotoMealViewModel, enabled: Boolean, today: LocalDate,
    dateInput: String, onDateInput: (String) -> Unit, onSubmit: () -> Unit) {
    val parsedDate = runCatching { LocalDate.parse(dateInput) }.getOrNull()?.takeIf { !it.isAfter(today) }
    OutlinedTextField(value = dateInput, onValueChange = {
        onDateInput(it)
        runCatching { LocalDate.parse(it) }.getOrNull()?.takeIf { date -> !date.isAfter(today) }?.let { date ->
            journal.updateDraft(journal.draft.copy(date = date))
        }
    }, label = { Text("记录日期 · YYYY-MM-DD") }, singleLine = true,
        enabled = enabled && photos.attachments.isEmpty(), isError = parsedDate == null, modifier = Modifier.fillMaxWidth())
    Text("汇报这一天的新进度，也可以直接更正之前的记录。文字和照片会一起分析，无需另建餐食。")
    OutlinedTextField(value = listOf(journal.draft.training, journal.draft.diet, journal.draft.additional).filter { it.isNotBlank() }.joinToString("\n"),
        onValueChange = { if (it.length <= 12000) journal.updateDraft(JournalDraft(journal.draft.date, additional = it)) },
        label = { Text("饮食、训练或其他进度") }, minLines = 6, enabled = enabled, modifier = Modifier.fillMaxWidth())
    ProgressAttachments(photos, journal.draft.date, enabled && parsedDate == journal.draft.date)
    Button(enabled = enabled && parsedDate == journal.draft.date && (journal.hasChanges || photos.attachments.isNotEmpty()),
        onClick = onSubmit, modifier = Modifier.fillMaxWidth()) { Text("提交更新") }
}

@Composable
private fun ProgressHistory(journal: JournalViewModel, nutrition: NutritionViewModel, history: CoachHistoryViewModel,
    selectedDate: LocalDate?, onSelectDate: (LocalDate) -> Unit) {
    Text("日志与教练建议", style = MaterialTheme.typography.titleLarge)
    JournalLoadState(journal)
    if (history.loading) Text("正在读取历史…")
    if (history.loadFailed) OutlinedButton(onClick = history::retry) { Text("重试读取历史") }
    val savedDates = (journal.entries.map { it.draft.date } + history.cards.map { it.date } + nutrition.days.filter { it.status != "missing" }.map { it.date })
        .distinct().sortedDescending()
    val dates = (listOfNotNull(selectedDate) + savedDates).distinct()
    if (dates.isEmpty()) Text("提交第一条进度后，会在这里按日期保留记录和建议。")
    for (date in dates) {
        var expanded by rememberSaveable(date.toString(), selectedDate) { mutableStateOf(date == selectedDate) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { expanded = !expanded; if (expanded) onSelectDate(date) }) { Text("$date · ${if (expanded) "收起" else "查看当天记录"}") }
                nutrition.days.firstOrNull { it.date == date }?.result?.let {
                    Text("已记录摄入：${nutritionNumber(it.values["intake_kcal"]?.value)} kcal · 蛋白质 ${nutritionNumber(it.values["protein_grams"]?.value)} g")
                }
                nutrition.days.firstOrNull { it.date == date }?.reference?.let {
                    Text("导入历史参考：${nutritionNumber(it.intakeKcal)} kcal · 蛋白质 ${nutritionNumber(it.proteinGrams)} g")
                }
                if (expanded) {
                    nutrition.days.firstOrNull { it.date == date }?.result?.supplements?.forEach { Text(supplementSummary(it)) }
                    journal.entries.firstOrNull { it.draft.date == date }?.draft?.let {
                        val legacyTraining = it.training.substringBefore("[更新 ").trim()
                        if (legacyTraining.isNotBlank()) Text(legacyTraining)
                        if (it.diet.isNotBlank()) Text(it.diet)
                        if (it.additional.isNotBlank()) Text(it.additional
                            .replace(Regex("\\[更新 ([^ ]+) · [^]]+]")) { match ->
                                runCatching { "更新于 " + coachCardTimestamp(java.time.Instant.parse(match.groupValues[1])) }.getOrDefault("进度更新")
                            }.replace(Regex("\\[照片 [^]]+]"), "（附照片）"))
                    }
                    val cards = if (date == selectedDate) history.recoveryCards else history.cards.filter { it.date == date }
                    if (date == selectedDate && history.dateLoading) Text("正在读取当天建议…")
                    if (date == selectedDate && history.dateFailed) TextButton(onClick = { history.selectRecoveryDate(date) }) { Text("重试读取当天建议") }
                    if (date == selectedDate && !history.dateLoading && !history.dateFailed && !journal.loading && !journal.loadFailed &&
                        cards.isEmpty() && journal.entries.none { it.draft.date == date }) Text("当天暂无日志或教练建议。")
                    cards.forEach { summary ->
                        TextButton(onClick = { history.open(summary.id) }) { Text("教练建议 · ${coachCardTimestamp(summary.createdAt)}") }
                    }
                }
            }
        }
    }
    if (history.hasMore) OutlinedButton(enabled = !history.loading, onClick = history::loadMore) { Text("加载更早的建议") }
    if (history.opening || history.selected != null || history.detailError != null) {
        AlertDialog(onDismissRequest = history::closeDetail, title = { Text("当时的教练建议") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (history.opening) Text("正在读取…")
                history.detailError?.let { Text(stringResource(it)) }
                history.selected?.let { card ->
                    Text(coachCardTimestamp(card.createdAt))
                    for ((title, rows) in listOf("训练" to card.advice.training, "饮食" to card.advice.diet, "依据" to card.advice.notes)) {
                        Text(title, style = MaterialTheme.typography.titleMedium); rows.forEach { Text("• $it") }
                    }
                    CoachingManifestPanel(runCatching { org.json.JSONObject(card.contextJson).optJSONObject("request_manifest") }.getOrNull())
                }
            }
        }, confirmButton = { TextButton(onClick = history::closeDetail) { Text("关闭") } })
    }
}

@Composable
private fun ProgressStatus(coach: CoachViewModel, date: LocalDate, onRetry: () -> Unit) {
    if (coach.loadFailed) {
        Text("暂时无法读取更新状态，请重试；已保存的记录不受影响。", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { coach.reload(date) }) { Text("刷新更新状态") }
        return
    }
    val feedback = coach.dailyCoaching?.takeIf { it.date == date } ?: return
    Text(progressStatusText(feedback), style = MaterialTheme.typography.bodySmall)
    if (feedback.pending == null) return
    if (feedback.needsRetry) {
        if (feedback.error == "nutrition_portion_not_recalculated")
            Text("份量更正尚未得到有效的营养重算；此前估算还不能作为更正后的结果。", style = MaterialTheme.typography.bodySmall)
        if (feedback.error == "context_too_large")
            Text("本次进度已保存；教练所需信息过多，建议尚未生成。重试不会重复记录已完成的摄入或训练。", style = MaterialTheme.typography.bodySmall)
        Text(if (feedback.card == null) "这次更新未完成，还没有生成当天建议。"
            else "这次更新未完成，上次建议尚未包含这条新记录。", style = MaterialTheme.typography.bodySmall)
        if (!coach.hasKey || feedback.error in setOf("credential_missing", "provider_access"))
            Text("请在设置中检查模型账号。", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = coach.hasKey && !coach.busy, onClick = onRetry) { Text("重试本次更新") }
    }
}
