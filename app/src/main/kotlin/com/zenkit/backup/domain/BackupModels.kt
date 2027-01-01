package com.zenkit.backup.domain

enum class DataType(val key: String) {
    CONTACTS("contacts"),
    SMS("sms"),
    CALL_LOGS("callLogs"),
    CALENDAR("calendar"),
    MEDIA("media"),
    ;

    companion object {
        fun fromKey(key: String): DataType? = entries.firstOrNull { it.key == key }
    }

    /** 本版本是否支持把该类数据写回系统（短信与通话记录受系统权限限制，仅导出）。 */
    val restorable: Boolean
        get() = this == CONTACTS || this == CALENDAR || this == MEDIA

    /** 仅导出的类型给出的原因说明；可恢复的类型返回 null。 */
    val exportOnlyReason: String?
        get() = when (this) {
            SMS -> "写回短信需要成为系统默认短信应用，普通应用无法取得该角色"
            CALL_LOGS -> "写回通话记录需要系统级 WRITE_CALL_LOG 权限，普通应用无法申请"
            else -> null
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
    READING_MEDIA,
    PACKING,
    SAVING,
}

/**
 * 各数据类型所需的运行时权限（与 AndroidManifest 中声明一致，无网络权限）。
 * [forType] 是导出 / 读取所需权限，[forRestore] 额外包含写回系统所需的权限；
 * 照片 / 视频按系统版本区分：Android 13+ 用细分媒体权限，Android 10–12 用 READ_EXTERNAL_STORAGE，
 * Android 8–9 写回公共目录还需要 WRITE_EXTERNAL_STORAGE。
 */
object BackupPermissions {
    const val READ_CONTACTS = "android.permission.READ_CONTACTS"
    const val WRITE_CONTACTS = "android.permission.WRITE_CONTACTS"
    const val READ_SMS = "android.permission.READ_SMS"
    const val READ_CALL_LOG = "android.permission.READ_CALL_LOG"
    const val READ_CALENDAR = "android.permission.READ_CALENDAR"
    const val WRITE_CALENDAR = "android.permission.WRITE_CALENDAR"
    const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO"
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val WRITE_EXTERNAL_STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE"

    /** Android 13（API 33）起改用细分媒体权限。 */
    const val MEDIA_PERMISSION_SPLIT_SDK = 33

    /** Android 9（API 28）及以下写回公共媒体目录需要旧存储写入权限。 */
    const val LEGACY_STORAGE_WRITE_SDK = 28

    fun forType(type: DataType, sdkInt: Int = 0): List<String> = when (type) {
        DataType.CONTACTS -> listOf(READ_CONTACTS, WRITE_CONTACTS)
        DataType.SMS -> listOf(READ_SMS)
        DataType.CALL_LOGS -> listOf(READ_CALL_LOG)
        DataType.CALENDAR -> listOf(READ_CALENDAR)
        DataType.MEDIA -> mediaReadPermissions(sdkInt)
    }

    fun forRestore(type: DataType, sdkInt: Int = 0): List<String> = when (type) {
        DataType.CALENDAR -> listOf(READ_CALENDAR, WRITE_CALENDAR)
        DataType.MEDIA ->
            if (sdkInt in 1..LEGACY_STORAGE_WRITE_SDK) {
                mediaReadPermissions(sdkInt) + WRITE_EXTERNAL_STORAGE
            } else {
                mediaReadPermissions(sdkInt)
            }
        else -> forType(type, sdkInt)
    }

    private fun mediaReadPermissions(sdkInt: Int): List<String> =
        if (sdkInt >= MEDIA_PERMISSION_SPLIT_SDK) {
            listOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
        } else {
            listOf(READ_EXTERNAL_STORAGE)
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

/**
 * 照片 / 视频在备份中的索引条目。二进制内容单独存放在 `media/` 目录下，
 * 这里只记录路径、大小、SHA-256 与写回 MediaStore 所需的元数据（不含设备 URI）。
 */
data class MediaRecord(
    val path: String,
    val displayName: String,
    val kind: String = MediaKind.IMAGE,
    val mimeType: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val relativePath: String = "",
    val dateModifiedMillis: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val durationMillis: Long = 0L,
)

object MediaKind {
    const val IMAGE = "image"
    const val VIDEO = "video"

    fun fromMimeType(mimeType: String): String =
        if (mimeType.startsWith("video/")) VIDEO else IMAGE
}

data class BackupPayload(
    val contacts: List<ContactRecord> = emptyList(),
    val sms: List<SmsRecord> = emptyList(),
    val callLogs: List<CallLogRecord> = emptyList(),
    val calendarEvents: List<CalendarEventRecord> = emptyList(),
    val media: List<MediaRecord> = emptyList(),
) {
    fun count(type: DataType): Int = when (type) {
        DataType.CONTACTS -> contacts.size
        DataType.SMS -> sms.size
        DataType.CALL_LOGS -> callLogs.size
        DataType.CALENDAR -> calendarEvents.size
        DataType.MEDIA -> media.size
    }

    fun counts(): BackupCounts =
        BackupCounts(contacts.size, sms.size, callLogs.size, calendarEvents.size, media.size)
}

/**
 * 导出内容勾选项：五类数据均可独立选择，至少选择一类才能导出。
 * 照片 / 视频体积可能很大，默认不勾选，由用户显式开启。
 */
data class BackupSelection(
    val contacts: Boolean = true,
    val sms: Boolean = true,
    val callLogs: Boolean = true,
    val calendar: Boolean = true,
    val media: Boolean = false,
) {
    fun isSelected(type: DataType): Boolean = when (type) {
        DataType.CONTACTS -> contacts
        DataType.SMS -> sms
        DataType.CALL_LOGS -> callLogs
        DataType.CALENDAR -> calendar
        DataType.MEDIA -> media
    }

    fun with(type: DataType, enabled: Boolean): BackupSelection = when (type) {
        DataType.CONTACTS -> copy(contacts = enabled)
        DataType.SMS -> copy(sms = enabled)
        DataType.CALL_LOGS -> copy(callLogs = enabled)
        DataType.CALENDAR -> copy(calendar = enabled)
        DataType.MEDIA -> copy(media = enabled)
    }

    /** 是否至少勾选了一类数据。 */
    val hasAny: Boolean get() = contacts || sms || callLogs || calendar || media
}

data class BackupCounts(
    val contacts: Int = 0,
    val sms: Int = 0,
    val callLogs: Int = 0,
    val calendarEvents: Int = 0,
    val media: Int = 0,
) {
    val total: Int get() = contacts + sms + callLogs + calendarEvents + media

    fun get(type: DataType): Int = when (type) {
        DataType.CONTACTS -> contacts
        DataType.SMS -> sms
        DataType.CALL_LOGS -> callLogs
        DataType.CALENDAR -> calendarEvents
        DataType.MEDIA -> media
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
    /** 照片 / 视频默认不勾选（体积可能很大），由用户在设置或首页显式开启。 */
    val defaultMedia: Boolean = false,
    /** 是否启用 Material You 动态取色（需要 Android 12 及以上，默认关闭保持暖橙主题）。 */
    val dynamicColor: Boolean = false,
) {
    fun defaultSelection(): BackupSelection = BackupSelection(
        contacts = defaultContacts,
        sms = defaultSms,
        callLogs = defaultCallLogs,
        calendar = defaultCalendar,
        media = defaultMedia,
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
    /**
     * 照片 / 视频二进制内容来源。索引（[BackupPayload.media]）在读取阶段生成，
     * 打包阶段再按索引逐个流式读取设备文件并复核大小与 SHA-256；
     * 勾选了照片 / 视频且索引非空时必须提供，否则写入失败。
     */
    val mediaSource: MediaAssetSource? = null,
)

/**
 * 联系人之外的写回结果（日历事件、照片 / 视频）。
 * 这两类走独立的逐条写入通道：有进度与取消、按内容判重跳过，
 * 本版本不纳入联系人的预演 / 失败重试 / 回滚体系。
 */
data class AdditionalRestoreResult(
    val calendar: RestoreSummary? = null,
    val media: RestoreSummary? = null,
) {
    val hasAny: Boolean get() = calendar != null || media != null

    val cancelled: Boolean get() = calendar?.cancelled == true || media?.cancelled == true

    val failed: Int get() = (calendar?.failed ?: 0) + (media?.failed ?: 0)
}
