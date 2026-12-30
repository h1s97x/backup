package com.zenkit.backup.domain

/** 备份校验信息中的单个条目（路径、类型、条目数、大小与 SHA-256）。 */
data class VerificationEntry(
    val path: String,
    val type: DataType,
    val count: Int,
    val bytes: Long,
    val sha256: String,
)

/**
 * 备份校验信息：条目清单、大小与校验和。
 * 备份完成后生成，恢复前可据此核对；[verified] 表示是否已通过校验。
 */
data class BackupVerification(
    val fileName: String,
    val sizeBytes: Long,
    val payloadSha256: String,
    val entries: List<VerificationEntry>,
    val encrypted: Boolean = false,
    val verified: Boolean = true,
    val message: String = "",
) {
    val totalCount: Int get() = entries.sumOf { it.count }

    val totalBytes: Long get() = entries.sumOf { it.bytes }

    companion object {

        fun fromManifest(
            fileName: String,
            sizeBytes: Long,
            manifest: BackupManifest,
            encrypted: Boolean = false,
            verified: Boolean = true,
            message: String = "",
        ): BackupVerification = BackupVerification(
            fileName = fileName,
            sizeBytes = sizeBytes,
            payloadSha256 = manifest.payloadSha256,
            entries = manifest.files.map { VerificationEntry(it.path, it.type, it.count, it.bytes, it.sha256) },
            encrypted = encrypted,
            verified = verified,
            message = message,
        )

        /** 恢复前校验：导入预览已通过逐条目 SHA-256 与清单一致性校验。 */
        fun fromPreview(preview: ImportPreview): BackupVerification = fromManifest(
            fileName = preview.fileName,
            sizeBytes = preview.sizeBytes,
            manifest = preview.manifest,
            encrypted = preview.encrypted,
            verified = true,
            message = if (preview.encrypted) "已解密并通过 SHA-256 校验" else "SHA-256 校验通过",
        )

        /** 备份完成：按写入的条目清单生成校验信息，供恢复前核对。 */
        fun fromExport(info: ExportInfo): BackupVerification = BackupVerification(
            fileName = info.fileName,
            sizeBytes = info.sizeBytes,
            payloadSha256 = BackupFormat.payloadDigest(info.files),
            entries = info.files.map { VerificationEntry(it.path, it.type, it.count, it.bytes, it.sha256) },
            encrypted = info.encrypted,
            verified = true,
            message = if (info.encrypted) "已加密并写入校验信息" else "已写入校验信息",
        )
    }
}
