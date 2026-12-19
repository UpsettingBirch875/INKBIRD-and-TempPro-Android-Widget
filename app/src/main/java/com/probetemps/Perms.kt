package com.probetemps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Bluetooth permission, wherever it's checked. The app targets Android 11 (see
 * app/build.gradle.kts), so the phone treats it like an Android 11 app: Bluetooth comes
 * with the install and nothing has to be asked for at run time. The newer "Nearby
 * devices" permission is still handled in case the target is ever raised.
 */
internal fun Context.newPermissionModel(): Boolean =
    Build.VERSION.SDK_INT >= 31 && applicationInfo.targetSdkVersion >= 31

internal fun Context.bluetoothAllowed(): Boolean =
    !newPermissionModel() || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** Permissions still to ask for. */
internal fun Context.missingPermissions(): List<String> = buildList {
    if (newPermissionModel()) add(Manifest.permission.BLUETOOTH_CONNECT)
    if (Build.VERSION.SDK_INT >= 33 && applicationInfo.targetSdkVersion >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
