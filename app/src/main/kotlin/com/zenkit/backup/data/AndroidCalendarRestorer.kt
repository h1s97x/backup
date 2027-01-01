package com.zenkit.backup.data

import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import com.zenkit.backup.domain.CalendarDedupe
import com.zenkit.backup.domain.CalendarEventRecord
import com.zenkit.backup.domain.CalendarRestoreSink
import java.io.IOException
import java.util.TimeZone

/**
 * 把日历事件写回系统日历（Android 实现，需要 READ_CALENDAR + WRITE_CALENDAR）。
 * 优先写入与备份中同名的可写日历，没有同名日历时退到本机第一个可写日历；
 * 本机没有任何可写日历时明确失败，不伪造账号、不做系统级 hack。
 * 判重按「目标日历 + 标题 + 起止时间 + 全天标记」，重复执行恢复时已写入的事件会被跳过。
 * 提醒与参与人不在 .zenkitbak 格式内，组织者由日历账号决定，均不写回。
 */
class AndroidCalendarRestorer(context: Context) : CalendarRestoreSink {
    private val resolver = context.applicationContext.contentResolver
    private var calendars: List<CalendarRow>? = null
    private var existing: MutableSet<String>? = null

    override fun exists(event: CalendarEventRecord): Boolean {
        val calendar = targetCalendar(event) ?: return false
        return dedupeKey(calendar.name, event) in existingKeys()
    }

    override fun insert(event: CalendarEventRecord) {
        val calendar = targetCalendar(event)
            ?: throw IOException("本机没有可写入的日历，请先在日历应用中创建或登录一个日历账号")
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendar.id)
            put(CalendarContract.Events.TITLE, event.title)
            put(CalendarContract.Events.DTSTART, event.startMillis)
            put(CalendarContract.Events.ALL_DAY, if (event.allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, timeZoneOf(event))
            if (event.rrule.isNotBlank()) {
                // 重复事件不能带 DTEND，系统要求用 DURATION 表达单次时长。
                put(CalendarContract.Events.RRULE, event.rrule)
                val seconds = ((event.endMillis - event.startMillis) / 1000L).coerceAtLeast(0L)
                put(CalendarContract.Events.DURATION, "PT${seconds}S")
            } else {
                put(
                    CalendarContract.Events.DTEND,
                    if (event.endMillis > event.startMillis) event.endMillis else event.startMillis,
                )
            }
            if (event.location.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, event.location)
            if (event.description.isNotBlank()) put(CalendarContract.Events.DESCRIPTION, event.description)
        }
        resolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw IOException("日历应用拒绝写入事件：${event.title.ifBlank { "未命名事件" }}")
        existingKeys().add(dedupeKey(calendar.name, event))
    }

    private fun dedupeKey(calendarName: String, event: CalendarEventRecord): String =
        CalendarDedupe.key(calendarName, event.title, event.startMillis, event.endMillis, event.allDay)

    private fun timeZoneOf(event: CalendarEventRecord): String = when {
        event.allDay -> "UTC"
        event.timeZone.isNotBlank() -> event.timeZone
        else -> TimeZone.getDefault().id
    }

    /** 同名可写日历优先，否则本机第一个可写日历；判重与写入使用同一套解析，保证续跑不重复。 */
    private fun targetCalendar(event: CalendarEventRecord): CalendarRow? {
        val writable = rows().filter { it.accessLevel >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR }
        return writable.firstOrNull { it.name == event.calendarName } ?: writable.firstOrNull()
    }

    private fun rows(): List<CalendarRow> = calendars ?: queryCalendars().also { calendars = it }

    private fun queryCalendars(): List<CalendarRow> {
        val result = mutableListOf<CalendarRow>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        resolver.query(CalendarContract.Calendars.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    CalendarRow(
                        id = cursor.getLong(0),
                        name = cursor.getString(1).orEmpty(),
                        accessLevel = if (cursor.isNull(2)) 0 else cursor.getInt(2),
                    ),
                )
            }
        }
        return result
    }

    private fun existingKeys(): MutableSet<String> = existing ?: buildExistingKeys().also { existing = it }

    private fun buildExistingKeys(): MutableSet<String> {
        val names = rows().associate { it.id to it.name }
        val keys = mutableSetOf<String>()
        val projection = arrayOf(
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
        )
        resolver.query(CalendarContract.Events.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = names[cursor.getLong(0)].orEmpty()
                val title = cursor.getString(1).orEmpty()
                val start = if (cursor.isNull(2)) 0L else cursor.getLong(2)
                val end = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                val allDay = !cursor.isNull(4) && cursor.getInt(4) != 0
                keys.add(CalendarDedupe.key(name, title, start, end, allDay))
            }
        }
        return keys
    }

    private data class CalendarRow(val id: Long, val name: String, val accessLevel: Int)
}
