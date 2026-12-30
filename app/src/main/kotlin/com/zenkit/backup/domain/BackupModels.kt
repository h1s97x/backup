package com.zenkit.backup.domain

enum class DataType(val key: String) {
    CONTACTS("contacts"),
    SMS("sms"),
    CALL_LOGS("callLogs"),
    CALENDAR("calendar"),
    ;

    companion object {
        fun fromKey(key: String): DataType? = entries.firstOrNull { it.key == key }
    }
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    companion object {
        fun fromName(name: String?): ThemeMode = entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

enum class ExportStage {
    READING_CONTACTS,
    READING_SMS,
    READING_CALL_LOGS,
    READING_CALENDAR,
    PACKING,
    SAVING,
}

/** 各数据类型所需的运行时权限（与 AndroidManifest 中声明一致，无网络、无存储权限）。 */
object BackupPermissions {
    const val READ_CONTACTS = "android.permission.READ_CONTACTS"
    const val WRITE_CONTACTS = "android.permission.WRITE_CONTACTS"
    const val READ_SMS = "android.permission.READ_SMS"
    const val READ_CALL_LOG = "android.permission.READ_CALL_LOG"
    const val READ_CALENDAR = "android.permission.READ_CALENDAR"

    fun forType(type: DataType): List<String> = when (type) {
        DataType.CONTACTS -> listOf(READ_CONTACTS, WRITE_CONTACTS)
        DataType.SMS -> listOf(READ_SMS)
        DataType.CALL_LOGS -> listOf(READ_CALL_LOG)
        DataType.CALENDAR -> listOf(READ_CALENDAR)
    }
}

data class LabeledValue(val value: String, val type: String = "")

data class PostalAddress(
    val poBox: String = "",
    val extended: String = "",
    val street: String = "",
    val city: String = "",
    val region: String = "",
    val postalCode: String = "",
    val country: String = "",
    val type: String = "",
) {
    fun isBlank(): Boolean =
        poBox.isBlank() && extended.isBlank() && street.isBlank() && city.isBlank() &&
            region.isBlank() && postalCode.isBlank() && country.isBlank()
}

data class ContactRecord(
    val displayName: String,
    val givenName: String = "",
    val familyName: String = "",
    val phones: List<LabeledValue> = emptyList(),
    val emails: List<LabeledValue> = emptyList(),
    val addresses: List<PostalAddress> = emptyList(),
    val note: String = "",
    val organization: String = "",
    val jobTitle: String = "",
)

data class SmsRecord(
    val address: String,
    val date: Long,
    val type: Int,
    val body: String,
    val read: Boolean = true,
)

data class CallLogRecord(
    val number: String,
    val date: Long,
    val durationSeconds: Long = 0L,
    val type: Int = 0,
    val name: String = "",
)

data class CalendarEventRecord(
    val id: Long = 0L,
    val title: String = "",
    val startMillis: Long = 0L,
    val endMillis: Long = 0L,
    val allDay: Boolean = false,
    val timeZone: String = "",
    val rrule: String = "",
    val location: String = "",
    val description: String = "",
    val organizer: String = "",
    val calendarName: String = "",
)

data class BackupPayload(
    val contacts: List<ContactRecord> = emptyList(),
    val sms: List<SmsRecord> = emptyList(),
    val callLogs: List<CallLogRecord> = emptyList(),
    val calendarEvents: List<CalendarEventRecord> = emptyList(),
) {
    fun count(type: DataType): Int = when (type) {
        DataType.CONTACTS -> contacts.size
        DataType.SMS -> sms.size
        DataType.CALL_LOGS -> callLogs.size
        DataType.CALENDAR -> calendarEvents.size
    }

    fun counts(): BackupCounts = BackupCounts(contacts.size, sms.size, callLogs.size, calendarEvents.size)
}

/** 导出内容勾选项：四类数据均可独立选择，至少选择一类才能导出。 */
data class BackupSelection(
    val contacts: Boolean = true,
    val sms: Boolean = true,
    val callLogs: Boolean = true,
    val calendar: Boolean = true,
) {
    fun isSelected(type: DataType): Boolean = when (type) {
        DataType.CONTACTS -> contacts
        DataType.SMS -> sms
        DataType.CALL_LOGS -> callLogs
        DataType.CALENDAR -> calendar
    }

    fun with(type: DataType, enabled: Boolean): BackupSelection = when (type) {
        DataType.CONTACTS -> copy(contacts = enabled)
        DataType.SMS -> copy(sms = enabled)
        DataType.CALL_LOGS -> copy(callLogs = enabled)
        DataType.CALENDAR -> copy(calendar = enabled)
    }

    /** 是否至少勾选了一类数据。 */
    val hasAny: Boolean get() = contacts || sms || callLogs || calendar
}

data class BackupCounts(
    val contacts: Int = 0,
    val sms: Int = 0,
    val callLogs: Int = 0,
    val calendarEvents: Int = 0,
) {
    val total: Int get() = contacts + sms + callLogs + calendarEvents

    fun get(type: DataType): Int = when (type) {
        DataType.CONTACTS -> contacts
        DataType.SMS -> sms
        DataType.CALL_LOGS -> callLogs
        DataType.CALENDAR -> calendarEvents
    }
}

data class DeviceInfo(
    val manufacturer: String = "",
    val model: String = "",
    val sdkInt: Int = 0,
)

data class ManifestFile(
    val path: String,
    val type: DataType,
    val count: Int,
    val bytes: Long,
    val sha256: String,
)

data class BackupManifest(
    val format: String,
    val formatVersion: Int,
    val app: String,
    val appVersion: String,
    val createdAt: Long,
    val device: DeviceInfo,
    val counts: BackupCounts,
    val files: List<ManifestFile>,
    val payloadSha256: String,
)

data class BackupSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultContacts: Boolean = true,
    val defaultSms: Boolean = true,
    val defaultCallLogs: Boolean = true,
    val defaultCalendar: Boolean = true,
    /** 是否启用 Material You 动态取色（需要 Android 12 及以上，默认关闭保持暖橙主题）。 */
    val dynamicColor: Boolean = false,
) {
    fun defaultSelection(): BackupSelection = BackupSelection(
        contacts = defaultContacts,
        sms = defaultSms,
        callLogs = defaultCallLogs,
        calendar = defaultCalendar,
    )
}

data class ExportInfo(
    val fileName: String,
    val sizeBytes: Long,
    val checksum: String,
    val counts: BackupCounts,
    val createdAt: Long,
    val location: String,
    /** 是否使用用户密码加密导出（AES-256-CTR + HMAC-SHA256）。 */
    val encrypted: Boolean = false,
    /** 本次写入的条目清单（路径、条目数、大小与 SHA-256），用于生成备份校验信息。 */
    val files: List<ManifestFile> = emptyList(),
) {
    /** 备份校验信息：条目清单、大小与校验和，可在恢复前核对。 */
    val verification: BackupVerification get() = BackupVerification.fromExport(this)
}

sealed interface ExportResult {
    data class Success(val info: ExportInfo) : ExportResult
    data class Failure(val message: String) : ExportResult

    /** 用户取消或任务被中断：已完成的条目保留在检查点里，可下次续传。 */
    data class Cancelled(val message: String) : ExportResult
}

data class ImportPreview(
    val fileName: String,
    val createdAt: Long,
    val sizeBytes: Long,
    val manifest: BackupManifest,
    val payload: BackupPayload,
    /** 来源备份是否为密码加密文件（已解密并通过 HMAC 校验）。 */
    val encrypted: Boolean = false,
) {
    val counts: BackupCounts get() = payload.counts()
}

sealed interface InspectResult {
    data class Success(val preview: ImportPreview) : InspectResult
    data class Failure(val message: String) : InspectResult

    /** 备份已加密，需要用户输入密码后重新校验。 */
    data object NeedsPassword : InspectResult
}

/** 恢复联系人时对「本机已存在联系人」的处理方式。 */
enum class RestoreStrategy {
    /** 跳过已存在的联系人（默认，不会修改本机数据）。 */
    SKIP_EXISTING,

    /** 用备份中的字段覆盖更新已存在的联系人。 */
    OVERWRITE_EXISTING,
}

data class RestoreOptions(
    val strategy: RestoreStrategy = RestoreStrategy.SKIP_EXISTING,
)

data class RestoreSummary(
    val total: Int,
    val succeeded: Int,
    val failed: Int,
    val failures: List<String> = emptyList(),
    /** 本机已存在而跳过的条数（按规范化姓名与号码判重，不做合并或覆盖）。 */
    val skipped: Int = 0,
    /** 覆盖更新已存在联系人成功的条数（仅「覆盖已存在」策略下可能大于 0）。 */
    val updated: Int = 0,
    /** 是否因用户取消而提前结束（未处理的条目不计入失败）。 */
    val cancelled: Boolean = false,
)

data class HistoryEntry(
    val id: String,
    val fileName: String,
    val createdAt: Long,
    val sizeBytes: Long,
    val counts: BackupCounts?,
    val checksum: String?,
)

data class UiMessage(val id: Long, val text: String)

data class BackupArchiveBuildRequest(
    val payload: BackupPayload,
    val selection: BackupSelection,
    val appVersion: String,
    val createdAt: Long,
    val device: DeviceInfo = DeviceInfo(),
)
