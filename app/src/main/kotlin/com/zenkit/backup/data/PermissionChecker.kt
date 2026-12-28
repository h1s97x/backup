package com.zenkit.backup.data

import android.content.Context
import android.content.pm.PackageManager

interface PermissionChecker {
    fun isGranted(permission: String): Boolean
}

class AndroidPermissionChecker(private val context: Context) : PermissionChecker {
    override fun isGranted(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
