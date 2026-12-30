package com.zenkit.backup.domain

/** 联系人显示名（预演、恢复与失败明细共用，避免各处各写一份）。 */
object ContactLabels {
    fun displayLabel(contact: ContactRecord): String =
        contact.displayName.trim().ifEmpty {
            contact.phones.firstOrNull { it.value.isNotBlank() }?.value ?: "未命名联系人"
        }
}

/** 本机已有联系人（预演与任务化恢复共用）。 */
data class DeviceContact(
    val identity: ContactIdentity,
    val rawId: Long? = null,
    val accountName: String = "",
    val accountType: String = "",
    val snapshot: ContactSnapshot? = null,
) {
    val accountLabel: String get() = accountName.ifBlank { "本机通讯录" }
}

/** 恢复预演中单个条目的处理方式。 */
enum class RestoreAction {
    /** 本机没有同名或同号码联系人，将新增。 */
    ADD,

    /** 本机已存在且策略为覆盖，将按字段合并更新（不删除任何原有数据）。 */
    UPDATE,

    /** 不做修改（已存在且跳过、备份内重复、或本机字段已与备份一致）。 */
    SKIP,

    /** 无法安全处理（定位不到本机联系人或读不到字段），需用户确认后再执行。 */
    CONFLICT,
}

data class RestorePlanItem(
    val index: Int,
    val label: String,
    val action: RestoreAction,
    val reason: String = "",
    val matchedRawId: Long? = null,
    val changedFields: List<String> = emptyList(),
    val addedPhones: List<String> = emptyList(),
    val addedEmails: List<String> = emptyList(),
    val addedAddresses: List<String> = emptyList(),
    val accountLabel: String = "",
) {
    val writes: Boolean get() = action == RestoreAction.ADD || action == RestoreAction.UPDATE
}

/**
 * 恢复预演结果：逐条列出将新增 / 覆盖 / 跳过 / 冲突的联系人，以及受影响的账户与应用，
 * 供用户确认后再执行。[available] 为 false 表示当前环境无法预演（例如读不到本机联系人）。
 */
data class RestorePlan(
    val items: List<RestorePlanItem> = emptyList(),
    val available: Boolean = true,
    val unavailableReason: String = "",
) {
    val total: Int get() = items.size

    val toAdd: List<RestorePlanItem> get() = items.filter { it.action == RestoreAction.ADD }

    val toUpdate: List<RestorePlanItem> get() = items.filter { it.action == RestoreAction.UPDATE }

    val toSkip: List<RestorePlanItem> get() = items.filter { it.action == RestoreAction.SKIP }

    val conflicts: List<RestorePlanItem> get() = items.filter { it.action == RestoreAction.CONFLICT }

    val writeCount: Int get() = items.count { it.writes }

    val affectedApps: List<String> get() = if (writeCount > 0) listOf("系统联系人") else emptyList()

    val affectedAccounts: List<String>
        get() = items.filter { it.writes }.map { it.accountLabel }.filter { it.isNotBlank() }.distinct()

    /** 存在覆盖更新时必须二次确认。 */
    val requiresOverwriteConfirm: Boolean get() = toUpdate.isNotEmpty()

    fun describe(): String =
        "新增 ${toAdd.size} 项 · 覆盖 ${toUpdate.size} 项 · 跳过 ${toSkip.size} 项 · 冲突 ${conflicts.size} 项"

    companion object {
        fun unavailable(total: Int, reason: String): RestorePlan = RestorePlan(
            items = (0 until total).map { index ->
                RestorePlanItem(index, "联系人 #${index + 1}", RestoreAction.SKIP, reason)
            },
            available = false,
            unavailableReason = reason,
        )
    }
}

/**
 * 恢复预演（纯 Kotlin）：只读计算每条备份联系人将如何处理，不写入任何数据。
 * 判定规则与实际恢复流程保持一致（同一套判重器与字段合并），
 * 因此预演结果与执行结果在数据未变化时一一对应。
 */
object RestorePlanner {

    fun plan(
        contacts: List<ContactRecord>,
        existing: List<DeviceContact>,
        options: RestoreOptions = RestoreOptions(),
        snapshotOf: (DeviceContact) -> ContactSnapshot? = { it.snapshot },
    ): RestorePlan {
        val dedupe = ContactDeduplicator(existing.map { it.identity })
        val overwrite = options.strategy == RestoreStrategy.OVERWRITE_EXISTING
        val updatedIndices = mutableSetOf<Int>()
        val items = ArrayList<RestorePlanItem>(contacts.size)
        contacts.forEachIndexed { index, contact ->
            val label = ContactLabels.displayLabel(contact)
            val matchIndex = dedupe.findMatchIndex(contact)
            if (matchIndex < 0) {
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.ADD,
                        reason = "本机没有同名或同号码联系人",
                        accountLabel = "本机通讯录",
                    ),
                )
                dedupe.remember(contact)
                return@forEachIndexed
            }
            val target = existing.getOrNull(matchIndex)
            if (target == null) {
                // 命中的是本次批次里前面刚新增的联系人，避免产生重复条目
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.SKIP,
                        reason = "备份内重复条目，已由前面的条目处理",
                    ),
                )
                return@forEachIndexed
            }
            val accountLabel = target.accountLabel
            if (!overwrite) {
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.SKIP,
                        reason = "本机已存在，按「跳过已存在」不修改",
                        matchedRawId = target.rawId,
                        accountLabel = accountLabel,
                    ),
                )
                return@forEachIndexed
            }
            if (matchIndex in updatedIndices) {
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.SKIP,
                        reason = "同一联系人已在本次恢复中更新过",
                        matchedRawId = target.rawId,
                        accountLabel = accountLabel,
                    ),
                )
                return@forEachIndexed
            }
            val rawId = target.rawId
            if (rawId == null) {
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.CONFLICT,
                        reason = "无法定位本机已有联系人，未更新",
                        accountLabel = accountLabel,
                    ),
                )
                return@forEachIndexed
            }
            val snapshot = snapshotOf(target)
            if (snapshot == null) {
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.CONFLICT,
                        reason = "无法读取本机联系人字段，未更新",
                        matchedRawId = rawId,
                        accountLabel = accountLabel,
                    ),
                )
                return@forEachIndexed
            }
            val merge = ContactFieldMerger.merge(snapshot, contact)
            if (merge.isEmpty) {
                items.add(
                    RestorePlanItem(
                        index = index,
                        label = label,
                        action = RestoreAction.SKIP,
                        reason = "本机字段已与备份一致",
                        matchedRawId = rawId,
                        accountLabel = accountLabel,
                    ),
                )
                return@forEachIndexed
            }
            val fields = mergeFields(merge)
            items.add(
                RestorePlanItem(
                    index = index,
                    label = label,
                    action = RestoreAction.UPDATE,
                    reason = "将合并更新 ${fields.size} 类字段",
                    matchedRawId = rawId,
                    changedFields = fields,
                    addedPhones = merge.addedPhones.map { it.value },
                    addedEmails = merge.addedEmails.map { it.value },
                    addedAddresses = merge.addedAddresses.map { addressLabel(it) },
                    accountLabel = accountLabel,
                ),
            )
            dedupe.replace(matchIndex, ContactIdentity.from(contact))
            updatedIndices.add(matchIndex)
        }
        return RestorePlan(items)
    }

    private fun mergeFields(merge: ContactMergePlan): List<String> = buildList {
        if (merge.name != null) add("姓名")
        if (merge.addedPhones.isNotEmpty()) add("号码")
        if (merge.addedEmails.isNotEmpty()) add("邮箱")
        if (merge.organization != null) add("单位/职位")
        if (merge.addedAddresses.isNotEmpty()) add("地址")
        if (merge.note != null) add("备注")
    }

    private fun addressLabel(address: PostalAddress): String {
        val parts = listOf(address.country, address.region, address.city, address.street)
            .filter { it.isNotBlank() }
        return parts.joinToString(" ").ifBlank { address.postalCode }
    }
}
