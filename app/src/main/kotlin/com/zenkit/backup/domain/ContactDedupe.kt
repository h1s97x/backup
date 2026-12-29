package com.zenkit.backup.domain

import java.util.Locale

/**
 * 联系人去重身份：规范化后的姓名 + 规范化后的号码集合。
 * 纯 Kotlin 实现，不依赖 Android，便于单测覆盖。
 */
data class ContactIdentity(
    /** 小写、去首尾空白并移除所有空白后的姓名。 */
    val name: String,
    /** 仅保留数字、并去掉 +86 / 0086 前缀后的号码集合。 */
    val phones: Set<String>,
) {
    val isEmpty: Boolean get() = name.isEmpty() && phones.isEmpty()

    companion object {
        private val WHITESPACE = Regex("\\s+")

        fun from(contact: ContactRecord): ContactIdentity {
            val rawName = contact.displayName.trim().ifEmpty {
                listOf(contact.familyName, contact.givenName)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
            }
            return of(rawName, contact.phones.map { it.value })
        }

        fun of(name: String, phoneValues: Iterable<String>): ContactIdentity =
            ContactIdentity(
                name = normalizeName(name),
                phones = phoneValues
                    .map { normalizePhone(it) }
                    .filter { it.isNotEmpty() }
                    .toSet(),
            )

        fun normalizeName(name: String): String =
            name.trim().lowercase(Locale.ROOT).replace(WHITESPACE, "")

        /**
         * 号码规范化：只保留数字，统一去掉中国大陆国家码前缀（+86 / 0086 / 86），
         * 这样「+86 138-0000-0001」「138 0000 0001」「8613800000001」会被视为同一号码。
         */
        fun normalizePhone(phone: String): String {
            var digits = buildString(phone.length) {
                phone.forEach { ch -> if (ch in '0'..'9') append(ch) }
            }
            if (digits.isEmpty()) return ""
            digits = when {
                digits.length == 15 && digits.startsWith("0086") -> digits.substring(4)
                digits.length == 13 && digits.startsWith("86") -> digits.substring(2)
                else -> digits
            }
            return digits
        }
    }
}

/**
 * 恢复联系人时的判重器：
 * 1) 号码判重：任一方号码（规范化后）重合即视为已存在，和姓名无关；
 * 2) 姓名判重：姓名相同且至少一方没有号码时才视为已存在（同名不同号码视为不同联系人）。
 * 身份完全为空的条目（无姓名无号码）不参与判重，交由写入流程处理。
 */
class ContactDeduplicator(existing: List<ContactIdentity> = emptyList()) {
    private val entries = mutableListOf<ContactIdentity>()
    private val phones = mutableSetOf<String>()

    init {
        existing.forEach { remember(it) }
    }

    fun remember(contact: ContactRecord) = remember(ContactIdentity.from(contact))

    fun remember(identity: ContactIdentity) {
        if (identity.isEmpty) return
        entries.add(identity)
        phones.addAll(identity.phones)
    }

    fun isDuplicate(contact: ContactRecord): Boolean = isDuplicate(ContactIdentity.from(contact))

    fun isDuplicate(identity: ContactIdentity): Boolean {
        if (identity.isEmpty) return false
        if (identity.phones.any { it in phones }) return true
        if (identity.name.isEmpty()) return false
        return entries.any { entry ->
            entry.name == identity.name && (identity.phones.isEmpty() || entry.phones.isEmpty())
        }
    }
}
