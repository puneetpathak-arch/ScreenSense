package com.screensense.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.time.YearMonth

/**
 * Keystore-backed encrypted preferences for Phase 1 settings:
 * - app allowlist (banking/payment apps excluded by default)
 * - global pause toggle
 * - monthly cloud call quota counter
 */
class EncryptedSettingsStore(context: Context) {
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        PREFS_NAME,
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun getAllowlist(): Set<String> {
        return prefs.getStringSet(KEY_ALLOWLIST, DEFAULT_ALLOWLIST)?.toSet() ?: DEFAULT_ALLOWLIST
    }

    fun setAllowlist(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_ALLOWLIST, packages).apply()
    }

    fun isPaused(): Boolean = prefs.getBoolean(KEY_PAUSED, false)

    fun setPaused(paused: Boolean) {
        prefs.edit().putBoolean(KEY_PAUSED, paused).apply()
    }

    fun isPrivateModeOnly(): Boolean = prefs.getBoolean(KEY_PRIVATE_MODE_ONLY, false)

    fun setPrivateModeOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PRIVATE_MODE_ONLY, enabled).apply()
    }

    fun getPowerModeName(): String = prefs.getString(KEY_POWER_MODE, "ON_DEMAND") ?: "ON_DEMAND"

    fun setPowerModeName(modeName: String) {
        prefs.edit().putString(KEY_POWER_MODE, modeName).apply()
    }

    fun getMonthlyCloudQuota(): Int = prefs.getInt(KEY_MONTHLY_QUOTA, DEFAULT_MONTHLY_QUOTA)

    fun setMonthlyCloudQuota(quota: Int) {
        prefs.edit().putInt(KEY_MONTHLY_QUOTA, quota.coerceAtLeast(0)).apply()
    }

    fun getCurrentMonthCloudCalls(): Int {
        val currentMonth = YearMonth.now().toString()
        val savedMonth = prefs.getString(KEY_QUOTA_MONTH, currentMonth)
        return if (savedMonth == currentMonth) {
            prefs.getInt(KEY_QUOTA_USED, 0)
        } else {
            0
        }
    }

    fun recordCloudCall(): Boolean {
        val currentMonth = YearMonth.now().toString()
        val used = getCurrentMonthCloudCalls() + 1
        prefs.edit()
            .putString(KEY_QUOTA_MONTH, currentMonth)
            .putInt(KEY_QUOTA_USED, used)
            .apply()
        return used <= getMonthlyCloudQuota()
    }

    fun hasCloudQuotaRemaining(): Boolean {
        return getCurrentMonthCloudCalls() < getMonthlyCloudQuota()
    }

    fun getPreferredUpiPackage(): String? = prefs.getString(KEY_PREFERRED_UPI_PKG, null)?.takeIf { it.isNotBlank() }

    fun setPreferredUpiPackage(packageName: String?) {
        if (packageName.isNullOrBlank()) {
            prefs.edit().remove(KEY_PREFERRED_UPI_PKG).apply()
        } else {
            prefs.edit().putString(KEY_PREFERRED_UPI_PKG, packageName).apply()
        }
    }

    fun isPreferCloudForNotifications(): Boolean = prefs.getBoolean(KEY_PREFER_CLOUD_NOTIF, true)

    fun setPreferCloudForNotifications(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PREFER_CLOUD_NOTIF, enabled).apply()
    }

    companion object {
        private const val PREFS_NAME = "screensense_encrypted_prefs"
        private const val KEY_ALLOWLIST = "allowlist_packages"
        private const val KEY_PAUSED = "global_paused"
        private const val KEY_PRIVATE_MODE_ONLY = "private_mode_only"
        private const val KEY_POWER_MODE = "power_mode"
        private const val KEY_MONTHLY_QUOTA = "monthly_cloud_quota"
        private const val KEY_QUOTA_MONTH = "quota_month"
        private const val KEY_QUOTA_USED = "quota_used"
        private const val KEY_PREFERRED_UPI_PKG = "preferred_upi_package"
        private const val KEY_PREFER_CLOUD_NOTIF = "prefer_cloud_for_notifications"
        const val DEFAULT_MONTHLY_QUOTA = 500

        /**
         * Conservative default allowlist: messaging apps only.
         * Banking/UPI/payment apps are strictly excluded by default (RULES.md §4.6).
         */
        val DEFAULT_ALLOWLIST: Set<String> = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "com.google.android.apps.messaging"
        )
    }
}
