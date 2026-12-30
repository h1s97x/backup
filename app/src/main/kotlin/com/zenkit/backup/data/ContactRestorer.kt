package com.zenkit.backup.data

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import com.zenkit.backup.domain.ContactDeduplicator
import com.zenkit.backup.domain.ContactFieldMerger
import com.zenkit.backup.domain.ContactIdentity
import com.zenkit.backup.domain.ContactLabels
import com.zenkit.backup.domain.ContactRecord
import com.zenkit.backup.domain.ContactSnapshot
import com.zenkit.backup.domain.DeviceContact
import com.zenkit.backup.domain.LabeledValue
import com.zenkit.backup.domain.PostalAddress
import com.zenkit.backup.domain.RestoreAction
import com.zenkit.backup.domain.RestoreItemStatus
import com.zenkit.backup.domain.RestoreJournal
import com.zenkit.backup.domain.RestoreOptions
import com.zenkit.backup.domain.RestorePlan
import com.zenkit.backup.domain.RestorePlanner
import com.zenkit.backup.domain.RestoreStrategy
import com.zenkit.backup.domain.RestoreSummary
import com.zenkit.backup.domain.RestoreTaskRequest
import com.zenkit.backup.domain.RestoreTaskResult
import com.zenkit.backup.domain.RollbackOp
import com.zenkit.backup.domain.RollbackSummary
import com.zenkit.backup.domain.UndoEntry
import com.zenkit.backup.domain.UndoRowInsert
import com.zenkit.backup.domain.UndoRowUpdate
import java.io.IOException

interface ContactRestorer {
    fun restore(
        contacts: List<ContactRecord>,
        options: RestoreOptions = RestoreOptions(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): RestoreSummary

    /** 恢复预演：只读列出每条备份联系人将如何处理，不写入任何数据。 */
    fun plan(contacts: List<ContactRecord>, options: RestoreOptions = RestoreOptions()): RestorePlan =
        RestorePlan.unavailable(contacts.size, "当前环境不支持恢复预演")

    /** 任务化恢复：按预演计划执行，逐条记录结果并采集回滚日志（默认退化为一次性恢复）。 */
    fun restoreTask(request: RestoreTaskRequest): RestoreTaskResult = RestoreTaskResult(
        summary = restore(request.contacts, request.options, request.onProgress, request.isCancelled),
        journal = request.journal ?: RestoreJournal.fresh(request.contacts.size),
        undoLog = request.undoLog,
    )

    /** 执行回滚操作：删除本次新增的联系人与数据行，还原被改写的数据行。 */
    fun rollback(ops: List<RollbackOp>, isCancelled: () -> Boolean = { false }): RollbackSummary =
        RollbackSummary(
            failed = ops.size,
            failures = listOf("当前环境不支持回滚"),
            supported = false,
            message = "当前环境不支持回滚",
        )
}

class AndroidContactRestorer(context: Context) : ContactRestorer {
    private val resolver = context.applicationContext.contentResolver

    override fun restore(
        contacts: List<ContactRecord>,
        options: RestoreOptions,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ): RestoreSummary {
        var succeeded = 0
        var updated = 0
        var skipped = 0
        var processed = 0
        var cancelled = false
        val failures = mutableListOf<String>()
        onProgress(0, contacts.size)
        // 先读取本机已有联系人构建判重器；读取失败时退化为不去重，不阻断恢复。
        val existing = loadDeviceContacts()
        val dedupe = ContactDeduplicator(existing.map { it.identity })
        val overwrite = options.strategy == RestoreStrategy.OVERWRITE_EXISTING
        val updatedIndices = mutableSetOf<Int>()
        for (contact in contacts) {
            if (isCancelled()) {
                cancelled = true
                break
            }
            processed++
            try {
                val matchIndex = dedupe.findMatchIndex(contact)
                if (matchIndex >= 0) {
                    if (!overwrite) {
                        skipped++
                        continue
                    }
                    val target = existing.getOrNull(matchIndex)
                    if (target == null || matchIndex in updatedIndices) {
                        // 与本次批次前面新增或更新过的条目重复，跳过以免产生重复联系人。
                        skipped++
                        continue
                    }
                    val rawId = target.rawId
                    if (rawId == null) {
                        failures.add("${ContactLabels.displayLabel(contact)}: 无法定位本机已有联系人，未更新")
                        continue
                    }
                    try {
                        updateContactWithUndo(rawId, contact)
                        dedupe.replace(matchIndex, ContactIdentity.from(contact))
                        updatedIndices.add(matchIndex)
                        updated++
                    } catch (e: Exception) {
                        failures.add("${ContactLabels.displayLabel(contact)}: ${e.message ?: "更新失败"}")
                    }
                    continue
                }
                try {
                    insertContactReturningId(contact)
                    dedupe.remember(contact)
                    succeeded++
                } catch (e: Exception) {
                    failures.add("${ContactLabels.displayLabel(contact)}: ${e.message ?: "写入失败"}")
                }
            } finally {
                onProgress(processed, contacts.size)
            }
        }
        return RestoreSummary(
            total = contacts.size,
            succeeded = succeeded,
            failed = processed - succeeded - skipped - updated,
            failures = failures.take(MAX_FAILURES),
            skipped = skipped,
            updated = updated,
            cancelled = cancelled,
        )
    }

    override fun plan(contacts: List<ContactRecord>, options: RestoreOptions): RestorePlan {
        if (contacts.isEmpty()) return RestorePlan()
        val existing = loadDeviceContacts(strict = true)
        val snapshots = HashMap<Long, ContactSnapshot?>()
        return RestorePlanner.plan(contacts, existing, options) { device -> snapshotOf(device, snapshots) }
    }

    override fun restoreTask(request: RestoreTaskRequest): RestoreTaskResult {
        val contacts = request.contacts
        val total = contacts.size
        var journal = request.journal?.takeIf { it.total == total } ?: RestoreJournal.fresh(total)
        var undo = request.undoLog
        if (total == 0) return RestoreTaskResult(journal.summary(), journal, undo)
        val existing = loadDeviceContacts(strict = true)
        val snapshots = HashMap<Long, ContactSnapshot?>()
        val plan = RestorePlanner.plan(contacts, existing, request.options) { device ->
            snapshotOf(device, snapshots)
        }
        // 续跑处理未完成条目与失败条目；重试失败项时只处理失败条目，已完成部分不重做。
        val targets = if (request.retryFailedOnly) {
            journal.failedIndices
        } else {
            (journal.pendingIndices + journal.failedIndices).sorted()
        }
        var cancelled = false
        var sinceCheckpoint = 0
        request.onProgress(journal.processedCount, total)
        for (index in targets) {
            if (request.isCancelled()) {
                cancelled = true
                break
            }
            val item = plan.items.getOrNull(index) ?: continue
            val contact = contacts.getOrNull(index) ?: continue
            journal = when (item.action) {
                RestoreAction.ADD -> try {
                    val rawId = insertContactReturningId(contact)
                    undo = undo.plus(UndoEntry.InsertedContact(rawId, item.label))
                    journal.record(index, RestoreItemStatus.ADDED)
                } catch (e: Exception) {
                    journal.record(index, RestoreItemStatus.FAILED, "${item.label}: ${e.message ?: "写入失败"}")
                }
                RestoreAction.UPDATE -> {
                    val rawId = item.matchedRawId
                    if (rawId == null) {
                        journal.record(index, RestoreItemStatus.FAILED, "${item.label}: 无法定位本机已有联系人，未更新")
                    } else {
                        try {
                            val entry = updateContactWithUndo(rawId, contact)
                            if (entry == null) {
                                journal.record(index, RestoreItemStatus.SKIPPED, "本机字段已与备份一致")
                            } else {
                                undo = undo.plus(entry)
                                journal.record(index, RestoreItemStatus.UPDATED)
                            }
                        } catch (e: Exception) {
                            journal.record(index, RestoreItemStatus.FAILED, "${item.label}: ${e.message ?: "更新失败"}")
                        }
                    }
                }
                RestoreAction.SKIP -> journal.record(index, RestoreItemStatus.SKIPPED, item.reason)
                RestoreAction.CONFLICT -> journal.record(index, RestoreItemStatus.FAILED, "${item.label}: ${item.reason}")
            }
            request.onProgress(journal.processedCount, total)
            sinceCheckpoint++
            if (sinceCheckpoint >= CHECKPOINT_INTERVAL) {
                request.onCheckpoint(journal, undo)
                sinceCheckpoint = 0
            }
        }
        request.onCheckpoint(journal, undo)
        return RestoreTaskResult(journal.summary(cancelled, MAX_FAILURES), journal, undo)
    }

    override fun rollback(ops: List<RollbackOp>, isCancelled: () -> Boolean): RollbackSummary {
        var removedContacts = 0
        var revertedRows = 0
        var removedRows = 0
        var failed = 0
        val failures = mutableListOf<String>()
        for (op in ops) {
            if (isCancelled()) break
            try {
                when (op) {
                    is RollbackOp.DeleteRawContact -> {
                        val uri = ContentUris.withAppendedId(ContactsContract.RawContacts.CONTENT_URI, op.rawId)
                        if (resolver.delete(uri, null, null) > 0) {
                            removedContacts++
                        } else {
                            failed++
                            failures.add("${op.label}: 联系人已不存在或无法删除")
                        }
                    }
                    is RollbackOp.DeleteRow -> {
                        val deleted = resolver.delete(
                            ContactsContract.Data.CONTENT_URI,
                            "${ContactsContract.Data._ID}=?",
                            arrayOf(op.rowId.toString()),
                        )
                        if (deleted > 0) {
                            removedRows++
                        } else {
                            failed++
                            failures.add("${op.label}: 数据行已不存在或无法删除")
                        }
                    }
                    is RollbackOp.UpdateRow -> {
                        val values = ContentValues()
                        for ((column, value) in op.values) values.put(column, value)
                        val updated = resolver.update(
                            ContactsContract.Data.CONTENT_URI,
                            values,
                            "${ContactsContract.Data._ID}=?",
                            arrayOf(op.rowId.toString()),
                        )
                        if (updated > 0) {
                            revertedRows++
                        } else {
                            failed++
                            failures.add("${op.label}: 数据行已不存在或无法还原")
                        }
                    }
                }
            } catch (e: Exception) {
                failed++
                failures.add("${op.label}: ${e.message ?: "回滚失败"}")
            }
        }
        return RollbackSummary(
            removedContacts = removedContacts,
            revertedRows = revertedRows,
            removedRows = removedRows,
            failed = failed,
            failures = failures.take(MAX_FAILURES),
            supported = true,
        )
    }

    private class RawContactInfo(
        val rawId: Long,
        val accountName: String,
        val accountType: String,
    )

    /**
     * 读取本机联系人的姓名、号码（联系人表与电话表）以及 RawContacts 行号与账户（覆盖更新与预演用）。
     * 身份为空（无姓名无号码）的条目被过滤，保证返回顺序与判重器下标一一对应。
     * [strict] 为 true 时读取失败直接抛出（预演与任务化恢复需要如实报告），否则退化为空列表。
     */
    private fun loadDeviceContacts(strict: Boolean = false): List<DeviceContact> = try {
        val rawContacts = try {
            queryRawContacts()
        } catch (e: Exception) {
            if (strict) throw e
            emptyMap()
        }
        val names = mutableMapOf<Long, String>()
        val phoneNumbers = mutableMapOf<Long, MutableList<String>>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                names[cursor.getLong(idIndex)] = cursor.getString(nameIndex) ?: ""
            }
        }
        resolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.CONTACT_ID, Phone.NUMBER),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val numberIndex = cursor.getColumnIndexOrThrow(Phone.NUMBER)
            while (cursor.moveToNext()) {
                val number = cursor.getString(numberIndex) ?: continue
                phoneNumbers.getOrPut(cursor.getLong(idIndex)) { mutableListOf() }.add(number)
            }
        }
        val result = mutableListOf<DeviceContact>()
        names.forEach { (id, name) ->
            val identity = ContactIdentity.of(name, phoneNumbers[id].orEmpty())
            if (!identity.isEmpty) {
                val raw = rawContacts[id]
                result.add(
                    DeviceContact(
                        identity = identity,
                        rawId = raw?.rawId,
                        accountName = raw?.accountName.orEmpty(),
                        accountType = raw?.accountType.orEmpty(),
                    ),
                )
            }
        }
        result
    } catch (e: Exception) {
        if (strict) throw e
        emptyList()
    }

    /** 查询未删除的 RawContacts：联系人 id -> 第一条 RawContact（行号与所属账户）。 */
    private fun queryRawContacts(): Map<Long, RawContactInfo> {
        val result = mutableMapOf<Long, RawContactInfo>()
        resolver.query(
            ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(
                ContactsContract.RawContacts._ID,
                ContactsContract.RawContacts.CONTACT_ID,
                ContactsContract.RawContacts.ACCOUNT_NAME,
                ContactsContract.RawContacts.ACCOUNT_TYPE,
            ),
            "${ContactsContract.RawContacts.DELETED}=0",
            null,
            "${ContactsContract.RawContacts._ID} ASC",
        )?.use { cursor ->
            val rawIndex = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts._ID)
            val contactIndex = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.CONTACT_ID)
            val accountNameIndex = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.ACCOUNT_NAME)
            val accountTypeIndex = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.ACCOUNT_TYPE)
            while (cursor.moveToNext()) {
                val contactId = cursor.getLong(contactIndex)
                if (contactId !in result) {
                    result[contactId] = RawContactInfo(
                        rawId = cursor.getLong(rawIndex),
                        accountName = cursor.getString(accountNameIndex).orEmpty(),
                        accountType = cursor.getString(accountTypeIndex).orEmpty(),
                    )
                }
            }
        }
        return result
    }

    private fun snapshotOf(device: DeviceContact, cache: MutableMap<Long, ContactSnapshot?>): ContactSnapshot? {
        val rawId = device.rawId ?: return null
        if (cache.containsKey(rawId)) return cache[rawId]
        val snapshot = runCatching { loadRawContactSnapshot(rawId).snapshot }.getOrNull()
        cache[rawId] = snapshot
        return snapshot
    }

    /** 新增联系人并返回 RawContact 行号（回滚时整条删除）。 */
    private fun insertContactReturningId(contact: ContactRecord): Long {
        val rawValues = ContentValues().apply {
            put(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
            put(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
        }
        val rawUri = resolver.insert(ContactsContract.RawContacts.CONTENT_URI, rawValues)
            ?: throw IOException("无法创建联系人")
        val rawId = ContentUris.parseId(rawUri)
        try {
            resolver.applyBatch(ContactsContract.AUTHORITY, ArrayList(buildDataOps(rawId, contact)))
        } catch (e: Exception) {
            try {
                resolver.delete(rawUri, null, null)
            } catch (_: Exception) {
                // 回滚失败不覆盖原始错误
            }
            throw e
        }
        return rawId
    }

    /**
     * 覆盖更新已存在联系人：读取第一条 RawContact 上由本应用管理的字段快照，
     * 通过 [ContactFieldMerger] 做字段级合并后只提交必要的更新与新增操作。
     * 备份中为空白的字段保留本机原值，号码 / 邮箱 / 地址只追加去重后的新条目，
     * 不删除任何原有数据行，头像、分组等未管理字段保持不动；仅修改第一条 RawContact。
     *
     * 返回本次写入的回滚记录（被更新行的原值 + 新增行号）；无需任何写入时返回 null。
     */
    private fun updateContactWithUndo(rawId: Long, contact: ContactRecord): UndoEntry.UpdatedContact? {
        val existing = loadRawContactSnapshot(rawId)
        val plan = ContactFieldMerger.merge(existing.snapshot, contact)
        if (plan.isEmpty) return null
        val ops = ArrayList<ContentProviderOperation>()
        val insertedRows = mutableListOf<Pair<Int, String>>()
        val rowUpdates = mutableListOf<UndoRowUpdate>()
        plan.name?.let { name ->
            val rowId = existing.nameRowId
            if (name.insert || rowId == null) {
                ops.add(buildNameInsert(rawId, name.displayName, name.givenName, name.familyName))
                insertedRows.add(ops.lastIndex to StructuredName.CONTENT_ITEM_TYPE)
            } else {
                val columns = buildList {
                    add(StructuredName.DISPLAY_NAME)
                    if (name.givenName.isNotBlank()) add(StructuredName.GIVEN_NAME)
                    if (name.familyName.isNotBlank()) add(StructuredName.FAMILY_NAME)
                }
                val previous = loadRowValues(rowId, columns)
                val builder = ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID}=?", arrayOf(rowId.toString()))
                    .withValue(StructuredName.DISPLAY_NAME, name.displayName)
                if (name.givenName.isNotBlank()) builder.withValue(StructuredName.GIVEN_NAME, name.givenName)
                if (name.familyName.isNotBlank()) builder.withValue(StructuredName.FAMILY_NAME, name.familyName)
                ops.add(builder.build())
                rowUpdates.add(UndoRowUpdate(rowId, StructuredName.CONTENT_ITEM_TYPE, previous))
            }
        }
        for (phone in plan.addedPhones) {
            ops.add(buildPhoneInsert(rawId, phone))
            insertedRows.add(ops.lastIndex to Phone.CONTENT_ITEM_TYPE)
        }
        for (email in plan.addedEmails) {
            ops.add(buildEmailInsert(rawId, email))
            insertedRows.add(ops.lastIndex to Email.CONTENT_ITEM_TYPE)
        }
        plan.organization?.let { org ->
            val rowId = existing.organizationRowId
            if (org.insert || rowId == null) {
                ops.add(buildOrganizationInsert(rawId, org.organization, org.jobTitle))
                insertedRows.add(ops.lastIndex to Organization.CONTENT_ITEM_TYPE)
            } else {
                val columns = buildList {
                    if (org.organization.isNotBlank()) add(Organization.COMPANY)
                    if (org.jobTitle.isNotBlank()) add(Organization.TITLE)
                }
                val previous = loadRowValues(rowId, columns)
                val builder = ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID}=?", arrayOf(rowId.toString()))
                if (org.organization.isNotBlank()) builder.withValue(Organization.COMPANY, org.organization)
                if (org.jobTitle.isNotBlank()) builder.withValue(Organization.TITLE, org.jobTitle)
                ops.add(builder.build())
                rowUpdates.add(UndoRowUpdate(rowId, Organization.CONTENT_ITEM_TYPE, previous))
            }
        }
        for (address in plan.addedAddresses) {
            ops.add(buildAddressInsert(rawId, address))
            insertedRows.add(ops.lastIndex to StructuredPostal.CONTENT_ITEM_TYPE)
        }
        plan.note?.let { note ->
            val rowId = existing.noteRowId
            if (note.insert || rowId == null) {
                ops.add(buildNoteInsert(rawId, note.note))
                insertedRows.add(ops.lastIndex to Note.CONTENT_ITEM_TYPE)
            } else {
                val previous = loadRowValues(rowId, listOf(Note.NOTE))
                ops.add(
                    ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                        .withSelection("${ContactsContract.Data._ID}=?", arrayOf(rowId.toString()))
                        .withValue(Note.NOTE, note.note)
                        .build(),
                )
                rowUpdates.add(UndoRowUpdate(rowId, Note.CONTENT_ITEM_TYPE, previous))
            }
        }
        if (ops.isEmpty()) return null
        val results = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        val rowInserts = mutableListOf<UndoRowInsert>()
        for ((index, mimeType) in insertedRows) {
            val uri = results.getOrNull(index)?.uri ?: continue
            val rowId = runCatching { ContentUris.parseId(uri) }.getOrNull() ?: continue
            if (rowId > 0L) rowInserts.add(UndoRowInsert(rowId, mimeType))
        }
        return UndoEntry.UpdatedContact(
            rawId = rawId,
            label = ContactLabels.displayLabel(contact),
            rowUpdates = rowUpdates,
            rowInserts = rowInserts,
        )
    }

    /** 读取指定数据行在更新前的原始值（回滚时原样写回，未改动列为 null）。 */
    private fun loadRowValues(rowId: Long, columns: List<String>): Map<String, String?> {
        val values = LinkedHashMap<String, String?>()
        if (columns.isEmpty()) return values
        val projection = (listOf(ContactsContract.Data._ID) + columns).toTypedArray()
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            "${ContactsContract.Data._ID}=?",
            arrayOf(rowId.toString()),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                columns.forEachIndexed { index, column ->
                    values[column] = if (cursor.isNull(index + 1)) null else cursor.getString(index + 1)
                }
            }
        }
        return values
    }

    private class RawContactSnapshot(
        val snapshot: ContactSnapshot,
        val nameRowId: Long? = null,
        val organizationRowId: Long? = null,
        val noteRowId: Long? = null,
    )

    /** 读取指定 RawContact 上本应用管理的字段行与行号（用于字段级合并与就地更新）。 */
    private fun loadRawContactSnapshot(rawId: Long): RawContactSnapshot {
        var nameRowId: Long? = null
        var displayName = ""
        var givenName = ""
        var familyName = ""
        val phones = mutableListOf<LabeledValue>()
        val emails = mutableListOf<LabeledValue>()
        var organizationRowId: Long? = null
        var organization = ""
        var jobTitle = ""
        val addresses = mutableListOf<PostalAddress>()
        var noteRowId: Long? = null
        var note = ""
        val projection = arrayOf(
            ContactsContract.Data._ID,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
            ContactsContract.Data.DATA4,
            ContactsContract.Data.DATA5,
            ContactsContract.Data.DATA6,
            ContactsContract.Data.DATA7,
            ContactsContract.Data.DATA8,
            ContactsContract.Data.DATA9,
            ContactsContract.Data.DATA10,
        )
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            projection,
            "${ContactsContract.Data.RAW_CONTACT_ID}=?",
            arrayOf(rawId.toString()),
            "${ContactsContract.Data._ID} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val rowId = cursor.getLong(0)
                val mime = cursor.getString(1) ?: continue
                when (mime) {
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        if (nameRowId == null) {
                            nameRowId = rowId
                            displayName = cursor.getString(2).orEmpty().trim()
                            givenName = cursor.getString(3).orEmpty().trim()
                            familyName = cursor.getString(4).orEmpty().trim()
                        }
                    }
                    Phone.CONTENT_ITEM_TYPE -> {
                        val number = cursor.getString(2).orEmpty().trim()
                        if (number.isNotEmpty()) {
                            val type = cursor.getString(3)?.toIntOrNull() ?: Phone.TYPE_OTHER
                            phones.add(LabeledValue(number, phoneTypeToVCard(type)))
                        }
                    }
                    Email.CONTENT_ITEM_TYPE -> {
                        val address = cursor.getString(2).orEmpty().trim()
                        if (address.isNotEmpty()) {
                            val type = cursor.getString(3)?.toIntOrNull() ?: Email.TYPE_OTHER
                            emails.add(LabeledValue(address, emailTypeToVCard(type)))
                        }
                    }
                    Organization.CONTENT_ITEM_TYPE -> {
                        if (organizationRowId == null) {
                            organizationRowId = rowId
                            organization = cursor.getString(2).orEmpty().trim()
                            jobTitle = cursor.getString(6).orEmpty().trim()
                        }
                    }
                    StructuredPostal.CONTENT_ITEM_TYPE -> {
                        val type = cursor.getString(3)?.toIntOrNull() ?: StructuredPostal.TYPE_OTHER
                        val postalType = addressTypeToVCard(type)
                        val address = PostalAddress(
                            poBox = cursor.getString(6).orEmpty().trim(),
                            street = cursor.getString(5).orEmpty().trim(),
                            city = cursor.getString(8).orEmpty().trim(),
                            region = cursor.getString(9).orEmpty().trim(),
                            postalCode = cursor.getString(10).orEmpty().trim(),
                            country = cursor.getString(11).orEmpty().trim(),
                            type = postalType,
                        )
                        if (address.isBlank()) {
                            val formatted = cursor.getString(2).orEmpty().trim()
                            if (formatted.isNotEmpty()) {
                                addresses.add(PostalAddress(street = formatted, type = postalType))
                            }
                        } else {
                            addresses.add(address)
                        }
                    }
                    Note.CONTENT_ITEM_TYPE -> {
                        if (noteRowId == null) {
                            noteRowId = rowId
                            note = cursor.getString(2).orEmpty()
                        }
                    }
                }
            }
        }
        val snapshot = ContactSnapshot(
            hasNameRow = nameRowId != null,
            displayName = displayName,
            givenName = givenName,
            familyName = familyName,
            phones = phones,
            emails = emails,
            hasOrganizationRow = organizationRowId != null,
            organization = organization,
            jobTitle = jobTitle,
            addresses = addresses,
            hasNoteRow = noteRowId != null,
            note = note,
        )
        return RawContactSnapshot(snapshot, nameRowId, organizationRowId, noteRowId)
    }

    private fun buildNameInsert(
        rawId: Long,
        displayName: String,
        givenName: String,
        familyName: String,
    ): ContentProviderOperation {
        val nameBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
            .withValue(StructuredName.DISPLAY_NAME, displayName)
        if (givenName.isNotBlank()) nameBuilder.withValue(StructuredName.GIVEN_NAME, givenName)
        if (familyName.isNotBlank()) nameBuilder.withValue(StructuredName.FAMILY_NAME, familyName)
        return nameBuilder.build()
    }

    private fun buildPhoneInsert(rawId: Long, phone: LabeledValue): ContentProviderOperation =
        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
            .withValue(Phone.NUMBER, phone.value)
            .withValue(Phone.TYPE, vCardToPhoneType(phone.type))
            .build()

    private fun buildEmailInsert(rawId: Long, email: LabeledValue): ContentProviderOperation =
        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
            .withValue(Email.ADDRESS, email.value)
            .withValue(Email.TYPE, vCardToEmailType(email.type))
            .build()

    private fun buildOrganizationInsert(rawId: Long, organization: String, jobTitle: String): ContentProviderOperation {
        val orgBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Organization.CONTENT_ITEM_TYPE)
        if (organization.isNotBlank()) orgBuilder.withValue(Organization.COMPANY, organization)
        if (jobTitle.isNotBlank()) orgBuilder.withValue(Organization.TITLE, jobTitle)
        return orgBuilder.build()
    }

    private fun buildAddressInsert(rawId: Long, address: PostalAddress): ContentProviderOperation {
        val formatted = formatAddress(address)
        return ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, StructuredPostal.CONTENT_ITEM_TYPE)
            .withValue(StructuredPostal.FORMATTED_ADDRESS, formatted)
            .withValue(StructuredPostal.STREET, address.street.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.POBOX, address.poBox.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.CITY, address.city.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.REGION, address.region.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.POSTCODE, address.postalCode.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.COUNTRY, address.country.takeIf { it.isNotBlank() })
            .withValue(StructuredPostal.TYPE, vCardToAddressType(address.type))
            .build()
    }

    private fun buildNoteInsert(rawId: Long, note: String): ContentProviderOperation =
        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
            .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
            .withValue(ContactsContract.Data.MIMETYPE, Note.CONTENT_ITEM_TYPE)
            .withValue(Note.NOTE, note)
            .build()

    private fun buildDataOps(rawId: Long, contact: ContactRecord): List<ContentProviderOperation> {
        val ops = ArrayList<ContentProviderOperation>()
        ops.add(buildNameInsert(rawId, contact.displayName, contact.givenName, contact.familyName))
        for (phone in contact.phones) {
            if (phone.value.isBlank()) continue
            ops.add(buildPhoneInsert(rawId, phone))
        }
        for (email in contact.emails) {
            if (email.value.isBlank()) continue
            ops.add(buildEmailInsert(rawId, email))
        }
        if (contact.organization.isNotBlank() || contact.jobTitle.isNotBlank()) {
            ops.add(buildOrganizationInsert(rawId, contact.organization, contact.jobTitle))
        }
        for (address in contact.addresses) {
            if (address.isBlank()) continue
            ops.add(buildAddressInsert(rawId, address))
        }
        if (contact.note.isNotBlank()) {
            ops.add(buildNoteInsert(rawId, contact.note))
        }
        return ops
    }

    private fun formatAddress(address: PostalAddress): String {
        val parts = listOf(address.country, address.region, address.city, address.street)
            .filter { it.isNotBlank() }
        return parts.joinToString(" ").ifBlank { address.postalCode }
    }

    private companion object {
        /** 每处理多少条写一次检查点，兼顾落盘开销与进程被回收时的损失。 */
        const val CHECKPOINT_INTERVAL = 25
        const val MAX_FAILURES = 20
    }
}
