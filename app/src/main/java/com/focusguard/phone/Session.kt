package com.focusguard.phone

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

data class PhaseInfo(val onBreak: Boolean, val untilChangeMs: Long)
data class DayStat(val date: LocalDate, val focusMin: Int)
data class PeriodReport(val days: List<DayStat>, val totalFocus: Int, val sessions: Int, val attempts: List<Pair<String, Int>>, val attemptsTotal: Int)
data class Report(val days: List<DayStat>, val weekFocus: Int, val weekSessions: Int, val streak: Int, val todayFocus: Int, val attempts: List<Pair<String, Int>>, val attemptsTotal: Int)

object SessionClock {
    fun remainingOnSameBoot(endElapsed: Long, nowElapsed: Long, durationMs: Long): Long {
        if (durationMs <= 0L || endElapsed <= nowElapsed) return 0L
        return (endElapsed - nowElapsed).coerceAtMost(durationMs)
    }
    fun remainingAfterReboot(endWall: Long, nowWall: Long, durationMs: Long): Long {
        if (durationMs <= 0L || endWall <= nowWall) return 0L
        return (endWall - nowWall).coerceAtMost(durationMs)
    }
    fun restoredStartElapsed(nowElapsed: Long, durationMs: Long, remainingMs: Long): Long {
        val elapsedBeforeReboot = (durationMs - remainingMs.coerceIn(0L, durationMs)).coerceAtLeast(0L)
        return nowElapsed - elapsedBeforeReboot
    }

    /** A strike day is earned only after meeting the user's full daily focus goal. */
    fun consecutiveGoalDays(
        focusByDay: Map<LocalDate, Int>,
        today: LocalDate,
        dailyGoalMinutes: Int,
    ): Int {
        val goal = dailyGoalMinutes.coerceIn(1, 480)
        var date = if ((focusByDay[today] ?: 0) >= goal) today else today.minusDays(1)
        var streak = 0
        while ((focusByDay[date] ?: 0) >= goal) {
            streak++
            date = date.minusDays(1)
        }
        return streak
    }

    /** Background DNS block responses are not proof of a deliberate app/site attempt. */
    fun isReportableAttemptKey(key: String): Boolean =
        !key.startsWith("website:", ignoreCase = true)
}

object Session {
    private const val MIN_FOCUS_AFTER_BREAK = 5
    private const val MAX_SESSION_MINUTES = 480
    private const val WALL_CLOCK_SHIFT_THRESHOLD_MS = 60_000L
    private data class Timebase(val startElapsed: Long, val endElapsed: Long, val remainingMs: Long)
    private fun p(c: Context) = c.getSharedPreferences("fg", Context.MODE_PRIVATE)
    private val dataVersion = AtomicLong(0L)
    private val reportCache = ConcurrentHashMap<Triple<Long, LocalDate, Int>, Report>()
    private val periodCache = ConcurrentHashMap<Triple<Long, LocalDate, LocalDate>, PeriodReport>()

    @Synchronized private fun touch() {
        dataVersion.incrementAndGet()
        reportCache.clear()
        periodCache.clear()
    }
    private fun currentBootCount(c: Context): Int =
        runCatching { Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)

    private fun clearCurrentSession(c: Context) {
        p(c).edit().putLong("end",0L).putLong("start",0L).putInt("minutes",0)
            .putInt("break_every",0).putInt("break_len",0).putLong("start_elapsed",0L)
            .putLong("end_elapsed",0L).putInt("boot_count",-1).putLong("wall_anchor",0L)
            .putLong("elapsed_anchor",0L).commit()
    }

    @Synchronized private fun timebase(c: Context): Timebase? {
        val prefs=p(c); val total=prefs.getInt("minutes",0); val startWall=prefs.getLong("start",0L)
        if(total !in 1..MAX_SESSION_MINUTES || startWall<=0L) {
            if(prefs.getLong("end",0L)!=0L || total!=0 || startWall!=0L) clearCurrentSession(c)
            return null
        }
        val duration=total*60_000L; val nowElapsed=SystemClock.elapsedRealtime(); val nowWall=System.currentTimeMillis()
        val currentBoot=currentBootCount(c); val savedBoot=prefs.getInt("boot_count",-1)
        val savedStart=prefs.getLong("start_elapsed",0L); val savedEnd=prefs.getLong("end_elapsed",0L)
        val elapsedValid=savedEnd>savedStart && savedEnd-savedStart<=duration+5_000L
        val sameBoot=elapsedValid && (if(currentBoot>=0 && savedBoot>=0) currentBoot==savedBoot else nowElapsed>=savedStart)
        if(!sameBoot) {
            val storedEnd=prefs.getLong("end",0L)
            if(storedEnd<=0L) { clearCurrentSession(c); return null }
            val remaining=SessionClock.remainingAfterReboot(storedEnd,nowWall,duration)
            val restoredStart=SessionClock.restoredStartElapsed(nowElapsed,duration,remaining)
            val restoredEnd=nowElapsed+remaining
            prefs.edit().putLong("start_elapsed",restoredStart).putLong("end_elapsed",restoredEnd)
                .putInt("boot_count",currentBoot).putLong("end",nowWall+remaining)
                .putLong("wall_anchor",nowWall).putLong("elapsed_anchor",nowElapsed).commit()
            return Timebase(restoredStart,restoredEnd,remaining)
        }
        val remaining=SessionClock.remainingOnSameBoot(savedEnd,nowElapsed,duration)
        val wallAnchor=prefs.getLong("wall_anchor",startWall); val elapsedAnchor=prefs.getLong("elapsed_anchor",savedStart)
        val expectedWall=wallAnchor+(nowElapsed-elapsedAnchor)
        if(abs(nowWall-expectedWall)>WALL_CLOCK_SHIFT_THRESHOLD_MS) {
            prefs.edit().putLong("end",nowWall+remaining).putLong("wall_anchor",nowWall)
                .putLong("elapsed_anchor",nowElapsed).commit()
        }
        return Timebase(savedStart,savedEnd,remaining)
    }

    fun endAt(c:Context):Long { timebase(c); return p(c).getLong("end",0L) }
    fun startAt(c:Context):Long=p(c).getLong("start",0L)
    fun totalMin(c:Context):Int=p(c).getInt("minutes",0)
    fun breakEvery(c:Context):Int=p(c).getInt("break_every",0)
    fun breakLen(c:Context):Int=p(c).getInt("break_len",0)
    fun isActive(c:Context):Boolean=remainingMs(c)>0L
    fun remainingMs(c:Context):Long=timebase(c)?.remainingMs ?: 0L
    fun syncWallDeadline(c:Context) {
        val state=timebase(c) ?: return; val wall=System.currentTimeMillis(); val elapsed=SystemClock.elapsedRealtime()
        p(c).edit().putLong("end",wall+state.remainingMs).putLong("wall_anchor",wall).putLong("elapsed_anchor",elapsed).commit()
    }
    @Synchronized fun start(c:Context,requested:Int,breakEvery:Int,breakLen:Int) {
        val minutes=requested.coerceIn(1,MAX_SESSION_MINUTES); val wall=System.currentTimeMillis()
        val elapsed=SystemClock.elapsedRealtime().coerceAtLeast(1L); val duration=minutes*60_000L
        p(c).edit().putLong("start",wall).putLong("end",wall+duration).putInt("minutes",minutes)
            .putInt("break_every",if(hasBreak(minutes,breakEvery,breakLen)) breakEvery else 0)
            .putInt("break_len",breakLen).putString("attempts","{}")
            .putLong("start_elapsed",elapsed).putLong("end_elapsed",elapsed+duration)
            .putInt("boot_count",currentBootCount(c)).putLong("wall_anchor",wall).putLong("elapsed_anchor",elapsed).commit()
        touch()
    }
    fun hasBreak(total:Int,every:Int,len:Int):Boolean=every>0 && len>0 && every+len+MIN_FOCUS_AFTER_BREAK<=total
    fun focusMinutes(total:Int,every:Int,len:Int):Int {
        if(!hasBreak(total,every,len)) return total
        var breaks=0; var k=0
        while((k+1)*(every+len)+MIN_FOCUS_AFTER_BREAK<=total) { breaks+=len; k++ }
        return total-breaks
    }
    fun phase(c:Context):PhaseInfo {
        val e=breakEvery(c); val b=breakLen(c); val state=timebase(c) ?: return PhaseInfo(false,-1)
        val total=totalMin(c); if(e<=0 || b<=0) return PhaseInfo(false,-1)
        val elapsed=(SystemClock.elapsedRealtime()-state.startElapsed).coerceAtLeast(0L)
        val cycle=(e+b)*60_000L; val k=elapsed/cycle
        val breakStart=k*cycle+e*60_000L; val breakEnd=breakStart+b*60_000L
        val valid=breakEnd+MIN_FOCUS_AFTER_BREAK*60_000L<=total*60_000L
        if(valid && elapsed>=breakStart && elapsed<breakEnd) return PhaseInfo(true,breakEnd-elapsed)
        if(valid && elapsed<breakStart) return PhaseInfo(false,breakStart-elapsed)
        val nextStart=(k+1)*cycle+e*60_000L; val nextEnd=nextStart+b*60_000L
        val nextValid=nextEnd+MIN_FOCUS_AFTER_BREAK*60_000L<=total*60_000L
        return PhaseInfo(false,if(nextValid) nextStart-elapsed else -1L)
    }
    @Synchronized fun complete(c:Context):Boolean=try { completeInner(c) } catch(x:Exception) {
        Diag.logCrash(c,x); runCatching { clearCurrentSession(c) }; false
    }
    private fun completeInner(c:Context):Boolean {
        if(remainingMs(c)>0L) return false
        val stored=p(c); val total=totalMin(c); val focus=focusMinutes(total,breakEvery(c),breakLen(c)); val start=startAt(c)
        if(total !in 1..MAX_SESSION_MINUTES || start<=0L) return false
        val day=Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate()
        val attempts=runCatching { JSONObject(stored.getString("attempts","{}") ?: "{}") }.getOrDefault(JSONObject())
        val startLocal=Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault())
        val endLocal=Instant.ofEpochMilli(start+focus*60_000L).atZone(ZoneId.systemDefault()); val endDay=endLocal.toLocalDate()
        val records=if(endDay==day) listOf(day to focus) else {
            val before=java.time.Duration.between(startLocal,endDay.atStartOfDay(startLocal.zone)).toMinutes().coerceIn(0,focus.toLong()).toInt()
            listOf(day to before,endDay to (focus-before)).filter { it.second>0 }
        }
        val arr=historyArr(c); val sid=start.toString()
        records.forEach { (d,f)->
            arr.put(
                JSONObject()
                    .put("d", d.toString())
                    .put("f", f)
                    .put("t", total)
                    .put("sid", sid)
                    .put("a", attempts)
                    .put("av", 2),
            )
        }
        val trimmed=JSONArray(); for(i in maxOf(0,arr.length()-400) until arr.length()) trimmed.put(arr.get(i))
        stored.edit().putString("history",trimmed.toString()).putString("attempts","{}")
            .putLong("end",0L).putLong("start",0L).putInt("minutes",0).putInt("break_every",0).putInt("break_len",0)
            .putLong("start_elapsed",0L).putLong("end_elapsed",0L).putInt("boot_count",-1)
            .putLong("wall_anchor",0L).putLong("elapsed_anchor",0L).commit()
        touch()
        return true
    }

    // ---------- distraction attempts ----------
    @Synchronized fun logAttempt(c: Context, pkg: String) {
        if (!SessionClock.isReportableAttemptKey(pkg)) return
        val o = try { JSONObject(p(c).getString("attempts", "{}") ?: "{}") } catch (x: Exception) { JSONObject() }
        o.put(pkg, o.optInt(pkg, 0) + 1)
        p(c).edit().putString("attempts", o.toString()).apply()
        touch()
    }

    // ---------- break preferences (last choice on the home screen) ----------
    fun prefBreakOn(c: Context): Boolean = p(c).getBoolean("pref_break_on", false)
    fun prefBreakEvery(c: Context): Int = p(c).getInt("pref_break_every", 90)
    fun prefBreakLen(c: Context): Int = p(c).getInt("pref_break_len", 10)
    fun savePrefBreak(c: Context, on: Boolean, every: Int, len: Int) {
        p(c).edit().putBoolean("pref_break_on", on).putInt("pref_break_every", every).putInt("pref_break_len", len).apply()
    }

    // ---------- history / report ----------
    private fun historyArr(c: Context): JSONArray =
        try { JSONArray(p(c).getString("history", "[]") ?: "[]") } catch (x: Exception) { JSONArray() }

    private fun focusByDay(c: Context): HashMap<LocalDate, Int> {
        val byDay = HashMap<LocalDate, Int>()
        val arr = historyArr(c)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val d = runCatching { LocalDate.parse(o.getString("d")) }.getOrNull() ?: continue
            byDay[d] = (byDay[d] ?: 0) + o.optInt("f")
        }
        for ((k, v) in p(c).all) {   // minutes saved by older versions
            if (k.startsWith("done_") && v is Int) {
                runCatching { LocalDate.parse(k.removePrefix("done_")) }.getOrNull()?.let { byDay[it] = (byDay[it] ?: 0) + v }
            }
        }
        return byDay
    }

    fun todayMinutes(c: Context): Int = focusByDay(c)[LocalDate.now()] ?: 0

    fun cachedReport(c: Context): Report? {
        val key = Triple(dataVersion.get(), LocalDate.now(), AppSettings.dailyGoal(c))
        return reportCache[key]
    }

    fun cachedPeriodReport(start: LocalDate, end: LocalDate): PeriodReport? =
        periodCache[Triple(dataVersion.get(), start, end)]

    /** Build a report for an arbitrary inclusive date range (Day, Week or Month). */
    fun buildPeriodReport(c: Context, start: LocalDate, end: LocalDate): PeriodReport {
        val cacheKey = Triple(dataVersion.get(), start, end)
        periodCache[cacheKey]?.let { return it }
        val byDay = focusByDay(c)
        val days = generateSequence(start) { previous ->
            if (previous.isBefore(end)) previous.plusDays(1) else null
        }.map { date -> DayStat(date, byDay[date] ?: 0) }.toList()
        var sessions = 0
        val countedSessions = HashSet<String>()
        val countedAttempts = HashSet<String>()
        val attempts = HashMap<String, Int>()
        val arr = historyArr(c)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val date = runCatching { LocalDate.parse(o.getString("d")) }.getOrNull() ?: continue
            if (date.isBefore(start) || date.isAfter(end)) continue
            val sessionId = o.optString("sid")
            if (sessionId.isEmpty() || countedSessions.add(sessionId)) sessions++
            if (sessionId.isNotEmpty() && !countedAttempts.add(sessionId)) continue
            // Older builds counted arbitrary foreground windows as attempts. Keep the
            // historical records for focus totals, but do not present their unverified
            // attempt counters as trustworthy data.
            if (o.optInt("av", 0) != 2) continue
            val a = o.optJSONObject("a") ?: continue
            for (key in a.keys()) if (SessionClock.isReportableAttemptKey(key)) attempts[key] = (attempts[key] ?: 0) + a.optInt(key)
        }
        val sorted = attempts.entries.sortedByDescending { it.value }.map { it.key to it.value }
        val result = PeriodReport(
            days = days,
            totalFocus = days.sumOf { it.focusMin },
            sessions = sessions,
            attempts = sorted,
            attemptsTotal = sorted.sumOf { it.second },
        )
        if (periodCache.size >= 12) periodCache.clear()
        periodCache[cacheKey] = result
        return result
    }

    fun buildReport(c: Context): Report {
        val today = LocalDate.now()
        val goal = AppSettings.dailyGoal(c)
        val cacheKey = Triple(dataVersion.get(), today, goal)
        reportCache[cacheKey]?.let { return it }
        val byDay = focusByDay(c)
        val weekStart = today.minusDays(6)
        var sessions = 0
        val countedSessions = HashSet<String>()
        val countedAttempts = HashSet<String>()
        val attempts = HashMap<String, Int>()
        val arr = historyArr(c)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val d = runCatching { LocalDate.parse(o.getString("d")) }.getOrNull() ?: continue
            if (d.isBefore(weekStart)) continue
            val sessionId = o.optString("sid")
            if (sessionId.isEmpty() || countedSessions.add(sessionId)) sessions++
            if (sessionId.isNotEmpty() && !countedAttempts.add(sessionId)) continue
            if (o.optInt("av", 0) != 2) continue
            val a = o.optJSONObject("a") ?: continue
            for (k in a.keys()) if (SessionClock.isReportableAttemptKey(k)) attempts[k] = (attempts[k] ?: 0) + a.optInt(k)
        }
        val days = (6 downTo 0).map { n -> today.minusDays(n.toLong()).let { DayStat(it, byDay[it] ?: 0) } }
        val streak = SessionClock.consecutiveGoalDays(
            focusByDay = byDay,
            today = today,
            dailyGoalMinutes = goal,
        )
        val sorted = attempts.entries.sortedByDescending { it.value }.map { it.key to it.value }
        val result = Report(days, days.sumOf { it.focusMin }, sessions, streak, byDay[today] ?: 0, sorted, sorted.sumOf { it.second })
        if (reportCache.size >= 4) reportCache.clear()
        reportCache[cacheKey] = result
        return result
    }
}
