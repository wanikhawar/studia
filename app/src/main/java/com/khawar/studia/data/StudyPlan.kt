package com.khawar.studia.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.roundToInt

/** Minute-resolution adaptive budgets. Session records are authoritative. */
object StudyPlan {
    const val DEFAULT_MINUTES = 180
    private fun checkedTotal(values: List<Int>): Int {
        require(values.all { it >= 0 }) { "Negative study time." }
        val sum = values.sumOf { it.toLong() }
        require(sum <= Int.MAX_VALUE.toLong()) { "Study time is too large." }
        return sum.toInt()
    }

    /** Proportional allocation with lower bounds and exact largest-remainder rounding. */
    fun allocate(total: Int, weights: List<Double>, floors: List<Int> = List(weights.size) { 1 }): List<Int> {
        require(weights.isNotEmpty() && weights.size == floors.size)
        require(total >= checkedTotal(floors)) { "Target cannot be below logged time or minimum topic time." }
        require(weights.all { it.isFinite() && it > 0 })
        val result = IntArray(weights.size)
        val active = weights.indices.toMutableList()
        var left = total
        while (active.isNotEmpty()) {
            val sum = active.sumOf { weights[it] }
            val small = active.filter { left * (weights[it] / sum) < floors[it] }
            if (small.isEmpty()) {
                val quotas = active.associateWith { left * (weights[it] / sum) }
                active.forEach { result[it] = floor(quotas.getValue(it)).toInt() }
                val remainder = left - active.sumOf { result[it] }
                require(remainder in 0..active.size)
                active.sortedWith(compareByDescending<Int> { quotas.getValue(it) - result[it] }.thenBy { it })
                    .take(remainder).forEach { result[it]++ }
                break
            }
            small.forEach { result[it] = floors[it] }
            left -= small.sumOf { floors[it] }
            active.removeAll(small.toSet())
        }
        check(result.indices.all { result[it] >= floors[it] } && checkedTotal(result.toList()) == total)
        return result.toList()
    }

    private fun legacyMinutes(hours: Int): Int {
        require(hours >= 0 && hours <= Int.MAX_VALUE / 60) { "Invalid legacy study time." }
        return hours * 60
    }
    fun logged(t: Topic): Int = t.loggedMinutes
    private fun minimum(t: Topic): Int = if (t.status == Status.DONE) logged(t) else maxOf(1, logged(t))
    private fun reconciled(t: Topic, proposed: Int): Int = if (t.status == Status.DONE) logged(t) else maxOf(proposed, minimum(t))

    private fun withTopics(s: Subject, topics: List<Topic>, times: List<Int>, fixed: Boolean): Subject {
        require(topics.size == times.size)
        require(topics.zip(times).all { (t, m) -> m >= minimum(t) && (t.status != Status.DONE || m == logged(t)) })
        val total = checkedTotal(times)
        return s.copy(targetHours = (total / 60.0).roundToInt(), planMinutes = total, fixedTarget = fixed,
            topics = topics.zip(times).map { (t, m) -> t.copy(estHours = (m / 60.0).roundToInt(), planMinutes = m) })
    }
    private fun emptyPlan(s: Subject, minutes: Int, fixed: Boolean) = s.copy(
        targetHours = (minutes / 60.0).roundToInt(), planMinutes = minutes, fixedTarget = fixed)

    /** First migrate legacy budgets, then reconcile actuals and statuses. */
    fun normalize(s: Subject): Subject {
        val existing = s.planMinutes
        if (existing != null) {
            require(existing >= 0 && s.fixedTarget != null) { "Invalid study plan." }
            if (s.topics.isEmpty()) return emptyPlan(s, existing, s.fixedTarget == true)
            val times = s.topics.map { requireNotNull(it.planMinutes) }
            require(checkedTotal(times) == existing) { "Inconsistent study plan." }
            return withTopics(s, s.topics, s.topics.zip(times).map { (t, m) -> reconciled(t, m) }, s.fixedTarget == true)
        }
        val target = legacyMinutes(s.targetHours)
        if (s.topics.isEmpty()) return emptyPlan(s, target, target > 0)
        val times = s.topics.map { legacyMinutes(it.estHours).takeIf { m -> m > 0 } ?: DEFAULT_MINUTES }
        val migrated = if (target > 0) allocate(maxOf(target, times.size), times.map { it.toDouble() }) else times
        return withTopics(s, s.topics, s.topics.zip(migrated).map { (t, m) -> reconciled(t, m) }, target > 0)
    }

    /** Rebuild derived actuals from all saved sessions, including after import, discard and status changes. */
    fun normalize(data: AppData): AppData {
        val sessions = data.sessions.groupBy { it.subjectId }
        return data.copy(subjects = data.subjects.map { s ->
            val mine = sessions[s.id].orEmpty()
            val byTopic = mine.groupBy { it.topicId }
            val ids = s.topics.map { it.id }.toSet()
            val unassigned = checkedTotal(mine.filter { it.topicId !in ids }.map { it.minutes })
            normalize(s.copy(unassignedLoggedMinutes = unassigned, topics = s.topics.map { t ->
                t.copy(loggedMinutes = checkedTotal(byTopic[t.id].orEmpty().map { it.minutes }))
            }))
        })
    }
    fun target(s: Subject): Int = requireNotNull(normalize(s).planMinutes)
    fun topic(t: Topic): Int = reconciled(t, t.planMinutes ?: legacyMinutes(t.estHours).takeIf { it > 0 } ?: DEFAULT_MINUTES)
    fun minimumTarget(subject: Subject): Int {
        val s = normalize(subject)
        return if (s.topics.isEmpty()) 0 else checkedTotal(s.topics.map(::minimum))
    }
    private fun distribute(topics: List<Topic>, total: Int, weights: List<Double>): List<Int> {
        val open = topics.indices.filter { topics[it].status != Status.DONE }
        val closed = checkedTotal(topics.filter { it.status == Status.DONE }.map(::logged))
        require(total >= closed) { "Target cannot be below completed time." }
        if (open.isEmpty()) {
            require(total == closed) { "All topics are completed. Reopen or add a topic to change the target." }
            return topics.map(::logged)
        }
        val allocated = allocate(total - closed, open.map { weights[it] }, open.map { minimum(topics[it]) })
        val result = topics.map(::logged).toMutableList()
        open.forEachIndexed { i, index -> result[index] = allocated[i] }
        return result
    }
    fun setTarget(subject: Subject, minutes: Int): Subject {
        val s = normalize(subject)
        require(minutes >= minimumTarget(s)) { "Target cannot be below logged time or minimum topic time." }
        if (s.topics.isEmpty()) return emptyPlan(s, minutes, minutes > 0)
        return withTopics(s, s.topics, distribute(s.topics, minutes, s.topics.map { maxOf(1, topic(it)).toDouble() }), true)
    }
    fun add(subject: Subject, newTopics: List<Topic>): Subject {
        val s = normalize(subject)
        if (newTopics.isEmpty()) return s
        val all = s.topics + newTopics
        val oldTimes = s.topics.map(::topic)
        val oldOpen = s.topics.filter { it.status != Status.DONE }.map(::topic)
        val times = if (s.fixedTarget == true) {
            val avg = if (oldOpen.isEmpty()) 1.0 else oldOpen.average()
            val floors = checkedTotal(all.map(::minimum))
            distribute(all, maxOf(target(s), floors), oldTimes.map { maxOf(1, it).toDouble() } + List(newTopics.size) { avg })
        } else oldTimes + newTopics.map { reconciled(it, DEFAULT_MINUTES) }
        return withTopics(s, all, times, s.fixedTarget == true)
    }
    fun editTopic(subject: Subject, id: String, minutes: Int): Subject {
        val s = normalize(subject)
        val t = requireNotNull(s.topics.find { it.id == id }) { "Topic not found." }
        require(t.status != Status.DONE) { "Reopen a completed topic to edit its plan." }
        require(minutes >= minimum(t)) { "Topic time must be positive and at least its logged time." }
        return withTopics(s, s.topics, s.topics.map { if (it.id == id) minutes else topic(it) }, s.fixedTarget == true)
    }
    fun deleteTopic(subject: Subject, id: String): Subject {
        val s = normalize(subject)
        if (s.topics.none { it.id == id }) return s
        val remaining = s.topics.filterNot { it.id == id }
        return withTopics(s, remaining, remaining.map(::topic), remaining.isNotEmpty() && s.fixedTarget == true)
    }
    fun remaining(subject: Subject): Int {
        val s = normalize(subject)
        return if (s.topics.isEmpty()) target(s) else checkedTotal(s.topics.filter { it.status != Status.DONE }.map(::topic))
    }
    /** Planned pace excludes completed topics only, not logged minutes on open topics. */
    fun pace(subject: Subject, today: LocalDate): Double? {
        val exam = subject.exam?.let(LocalDate::parse) ?: return null
        val days = ChronoUnit.DAYS.between(today, exam)
        if (days <= 0) return 0.0
        val s = normalize(subject)
        return remaining(s) / 60.0 / days
    }
    fun parseTime(value: String): Int? {
        val parts = value.trim().split(':')
        if (parts.size !in 1..2 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        val hours = parts[0].toLongOrNull() ?: return null
        val minutes = if (parts.size == 2) parts[1].toIntOrNull() ?: return null else 0
        if (hours > Int.MAX_VALUE / 60 || minutes !in 0..59) return null
        return (hours * 60 + minutes).takeIf { it <= Int.MAX_VALUE }?.toInt()
    }
    fun formatTime(minutes: Int): String = "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
}
