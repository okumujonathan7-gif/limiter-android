package com.limiter.app

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * Device admin with no special powers. Its only job: Android won't uninstall Limiter
 * until this is switched off first, which adds one more deliberate step.
 */
class LimiterAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Switching this off makes Limiter easy to remove. Sure you want to?"
}
