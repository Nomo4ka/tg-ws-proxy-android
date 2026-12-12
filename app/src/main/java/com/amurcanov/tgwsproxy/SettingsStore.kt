package com.amurcanov.tgwsproxy

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "proxy_settings")

class SettingsStore(private val context: Context) {

    companion object {
        const val DEFAULT_DIRECT_DC2_IP = "149.154.167.220"
        const val DEFAULT_DIRECT_DC4_IP = "149.154.167.220"
        private const val LEGACY_DIRECT_DC_IP = "149.154.167.220"
        const val DEFAULT_LOG_SHOW_INFO = true
        const val DEFAULT_LOG_SHOW_ERROR = false
        private val edits = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        @Volatile private var pendingEdit: Job? = null
    }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val IS_DYNAMIC_COLOR = booleanPreferencesKey("is_dynamic_color")
        val THEME_PALETTE = stringPreferencesKey("theme_palette")
        val IS_DC_AUTO = booleanPreferencesKey("is_dc_auto")
        val DC1 = stringPreferencesKey("dc1")
        val DC2 = stringPreferencesKey("dc2")
        val DC3 = stringPreferencesKey("dc3")
        val DC4 = stringPreferencesKey("dc4")
        val PORT = stringPreferencesKey("port")
        val BIND_IP = stringPreferencesKey("bind_ip")
        val POOL_SIZE = intPreferencesKey("pool_size")
        val CFPROXY_ENABLED = booleanPreferencesKey("cfproxy_enabled")
        val CUSTOM_CF_DOMAIN_ENABLED = booleanPreferencesKey("custom_cf_domain_enabled")
        val CUSTOM_CF_DOMAIN = stringPreferencesKey("custom_cf_domain")
        val AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val ENERGY_SAVING = booleanPreferencesKey("energy_saving")
        val SECRET_KEY = stringPreferencesKey("secret_key")
        val LOG_SHOW_DEBUG = booleanPreferencesKey("log_show_debug")
        val LOG_SHOW_INFO = booleanPreferencesKey("log_show_info")
        val LOG_SHOW_ERROR = booleanPreferencesKey("log_show_error")
        val LOG_SHOW_NULL = booleanPreferencesKey("log_show_null")
        val IS_EXPERIMENTAL_MODE = booleanPreferencesKey("is_experimental_mode")
        val UPDATE_LAST_CHECK_AT = longPreferencesKey("update_last_check_at")
        val UPDATE_LATEST_VERSION = stringPreferencesKey("update_latest_version")
        val UPDATE_LAST_ERROR = stringPreferencesKey("update_last_error")
        val UPDATE_CHECK_INTERVAL_HOURS = intPreferencesKey("update_check_interval_hours")
        val UPDATE_POSTPONE_UNTIL = longPreferencesKey("update_postpone_until")
        val UPDATE_POSTPONE_VERSION = stringPreferencesKey("update_postpone_version")
        val UPDATE_DIALOG_LAST_SHOWN_VERSION = stringPreferencesKey("update_dialog_last_shown_version")
        val UPDATE_DIALOG_LAST_SHOWN_AT = longPreferencesKey("update_dialog_last_shown_at")
        val UPDATE_DIALOG_LAST_ACTION_VERSION = stringPreferencesKey("update_dialog_last_action_version")
        val UPDATE_DIALOG_LAST_ACTION = stringPreferencesKey("update_dialog_last_action")
        val UPDATE_DIALOG_LAST_ACTION_AT = longPreferencesKey("update_dialog_last_action_at")
        val DIRECT_DC_DEFAULTS_MIGRATED = booleanPreferencesKey("direct_dc_defaults_migrated")
        val DIRECT_DC_DEFAULTS_V2_MIGRATED = booleanPreferencesKey("direct_dc_defaults_v2_migrated")
    }

    val isReady: Flow<Boolean> = context.dataStore.data.map { true }
    val isExperimentalMode: Flow<Boolean> = context.dataStore.data.map { it[Keys.IS_EXPERIMENTAL_MODE] ?: false }
    val themeMode: Flow<String> = context.dataStore.data.map { it[Keys.THEME_MODE] ?: "system" }
    val isDynamicColor: Flow<Boolean> = context.dataStore.data.map { it[Keys.IS_DYNAMIC_COLOR] ?: true }
    val themePalette: Flow<String> = context.dataStore.data.map { it[Keys.THEME_PALETTE] ?: "indigo" }
    val isDcAuto: Flow<Boolean> = context.dataStore.data.map { it[Keys.IS_DC_AUTO] ?: true }
    val dc1: Flow<String> = context.dataStore.data.map { it[Keys.DC1] ?: "" }
    val dc2: Flow<String> = context.dataStore.data.map { it[Keys.DC2] ?: DEFAULT_DIRECT_DC2_IP }
    val dc3: Flow<String> = context.dataStore.data.map { it[Keys.DC3] ?: "" }
    val dc4: Flow<String> = context.dataStore.data.map { it[Keys.DC4] ?: DEFAULT_DIRECT_DC4_IP }
    val dc5: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc5")] ?: "" }
    val dc203: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc203")] ?: "" }
    val dc1m: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc1m")] ?: "" }
    val dc2m: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc2m")] ?: "" }
    val dc3m: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc3m")] ?: "" }
    val dc4m: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc4m")] ?: "" }
    val dc5m: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc5m")] ?: "" }
    val dc203m: Flow<String> = context.dataStore.data.map { it[stringPreferencesKey("dc203m")] ?: "" }
    val port: Flow<String> = context.dataStore.data.map { it[Keys.PORT] ?: "1443" }
    val bindIp: Flow<String> = context.dataStore.data.map { it[Keys.BIND_IP] ?: "127.0.0.1" }
    val poolSize: Flow<Int> = context.dataStore.data.map { it[Keys.POOL_SIZE] ?: 4 }
    val cfproxyEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.CFPROXY_ENABLED] ?: true }
    val customCfDomainEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.CUSTOM_CF_DOMAIN_ENABLED] ?: false }
    val customCfDomain: Flow<String> = context.dataStore.data.map { it[Keys.CUSTOM_CF_DOMAIN] ?: "" }
    val autoStartOnBoot: Flow<Boolean> = context.dataStore.data.map { it[Keys.AUTO_START_ON_BOOT] ?: false }
    val energySaving: Flow<Boolean> = context.dataStore.data.map { it[Keys.ENERGY_SAVING] ?: false }
    val secretKey: Flow<String> = context.dataStore.data.map { it[Keys.SECRET_KEY] ?: "" }

    val logShowDebug: Flow<Boolean> = context.dataStore.data.map { it[Keys.LOG_SHOW_DEBUG] ?: false }
    val logShowInfo: Flow<Boolean> = context.dataStore.data.map { it[Keys.LOG_SHOW_INFO] ?: DEFAULT_LOG_SHOW_INFO }
    val logShowError: Flow<Boolean> = context.dataStore.data.map { it[Keys.LOG_SHOW_ERROR] ?: DEFAULT_LOG_SHOW_ERROR }
    val logShowNull: Flow<Boolean> = context.dataStore.data.map { it[Keys.LOG_SHOW_NULL] ?: false }
    val updateLatestVersion: Flow<String> = context.dataStore.data.map { it[Keys.UPDATE_LATEST_VERSION] ?: "" }
    val updateLastError: Flow<String> = context.dataStore.data.map { it[Keys.UPDATE_LAST_ERROR] ?: "" }
    internal val updateSchedule: Flow<UpdateSchedule> = context.dataStore.data.map {
        UpdateSchedule(
            it[Keys.UPDATE_CHECK_INTERVAL_HOURS] ?: DEFAULT_UPDATE_CHECK_INTERVAL_HOURS,
            it[Keys.UPDATE_LAST_CHECK_AT] ?: 0L,
            !it[Keys.UPDATE_LAST_ERROR].isNullOrBlank()
        )
    }
    val updatePostponeUntil: Flow<Long> = context.dataStore.data.map { it[Keys.UPDATE_POSTPONE_UNTIL] ?: 0L }
    val updatePostponeVersion: Flow<String> = context.dataStore.data.map { it[Keys.UPDATE_POSTPONE_VERSION] ?: "" }
    val updateDialogLastShownVersion: Flow<String> = context.dataStore.data.map { it[Keys.UPDATE_DIALOG_LAST_SHOWN_VERSION] ?: "" }
    val updateDialogLastShownAt: Flow<Long> = context.dataStore.data.map { it[Keys.UPDATE_DIALOG_LAST_SHOWN_AT] ?: 0L }
    val updateDialogLastActionVersion: Flow<String> = context.dataStore.data.map { it[Keys.UPDATE_DIALOG_LAST_ACTION_VERSION] ?: "" }
    val updateDialogLastAction: Flow<String> = context.dataStore.data.map { it[Keys.UPDATE_DIALOG_LAST_ACTION] ?: "" }
    val updateDialogLastActionAt: Flow<Long> = context.dataStore.data.map { it[Keys.UPDATE_DIALOG_LAST_ACTION_AT] ?: 0L }

    suspend fun saveEnergySaving(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENERGY_SAVING] = enabled }
    }

    suspend fun ensureSecretKey(regenerate: Boolean = false): String =
        checkNotNull(withSecret(regenerate)[Keys.SECRET_KEY])

    private suspend fun withSecret(regenerate: Boolean): Preferences =
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.SECRET_KEY].orEmpty().trim()
            prefs[Keys.SECRET_KEY] = if (!regenerate && current.matches(Regex("[0-9a-fA-F]{32}"))) {
                current
            } else {
                val bytes = ByteArray(16)
                java.security.SecureRandom().nextBytes(bytes)
                bytes.joinToString("") { "%02x".format(it) }
            }
        }

    // Read one immutable snapshot for the whole start command, including widgets.
    internal suspend fun launchSettings(): LaunchSettings {
        pendingEdit?.join()
        val prefs = withSecret(false)
        val cf = prefs[Keys.CFPROXY_ENABLED] ?: true
        val dcs = buildList {
            if (prefs[Keys.IS_DC_AUTO] == false) {
                val ids = if (prefs[Keys.IS_EXPERIMENTAL_MODE] == true)
                    listOf(1, 2, 3, 4, 5, 203, -1, -2, -3, -4, -5, -203)
                else listOf(1, 2, 3, 4)
                for (id in ids) {
                    val key = if (id > 0) "dc$id" else "dc${-id}m"
                    val ip = prefs[stringPreferencesKey(key)]?.trim().orEmpty()
                    if (ip.isNotEmpty()) add("$id:$ip")
                }
            }
        }
        return LaunchSettings(
            host = prefs[Keys.BIND_IP]?.trim().orEmpty().ifEmpty { "127.0.0.1" },
            port = (prefs[Keys.PORT] ?: "1443").toIntOrNull() ?: 0,
            ips = dcs.joinToString(","),
            poolSize = (prefs[Keys.POOL_SIZE] ?: 4).coerceIn(0, 16),
            cfEnabled = cf,
            cfDomain = if (cf && prefs[Keys.CUSTOM_CF_DOMAIN_ENABLED] == true)
                prefs[Keys.CUSTOM_CF_DOMAIN].orEmpty().trim() else "",
            secret = checkNotNull(prefs[Keys.SECRET_KEY])
        )
    }

    internal class LaunchSettings(
        val host: String, val port: Int, val ips: String, val poolSize: Int,
        val cfEnabled: Boolean, val cfDomain: String, val secret: String
    )

    suspend fun saveThemeMode(mode: String) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun saveDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.IS_DYNAMIC_COLOR] = enabled }
    }

    suspend fun saveThemePalette(palette: String) {
        context.dataStore.edit { it[Keys.THEME_PALETTE] = palette }
    }

    suspend fun saveLogFilters(debug: Boolean, info: Boolean, error: Boolean, isNull: Boolean) {
        context.dataStore.edit {
            it[Keys.LOG_SHOW_DEBUG] = debug
            it[Keys.LOG_SHOW_INFO] = info
            it[Keys.LOG_SHOW_ERROR] = error
            it[Keys.LOG_SHOW_NULL] = isNull
        }
    }

    suspend fun saveUpdateState(lastCheckAt: Long, latestVersion: String, error: String) {
        context.dataStore.edit {
            it[Keys.UPDATE_LAST_CHECK_AT] = lastCheckAt
            if (latestVersion.isNotBlank()) it[Keys.UPDATE_LATEST_VERSION] = latestVersion
            it[Keys.UPDATE_LAST_ERROR] = error
        }
    }

    suspend fun saveUpdateCheckIntervalHours(hours: Int) {
        context.dataStore.edit { it[Keys.UPDATE_CHECK_INTERVAL_HOURS] = hours }
    }

    suspend fun saveAutoStartOnBoot(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_START_ON_BOOT] = enabled }
    }

    suspend fun saveUpdatePostpone(version: String, until: Long) {
        context.dataStore.edit {
            it[Keys.UPDATE_POSTPONE_VERSION] = version
            it[Keys.UPDATE_POSTPONE_UNTIL] = until
        }
    }

    suspend fun saveUpdateDialogShown(version: String, shownAt: Long) {
        context.dataStore.edit {
            it[Keys.UPDATE_DIALOG_LAST_SHOWN_VERSION] = version
            it[Keys.UPDATE_DIALOG_LAST_SHOWN_AT] = shownAt
        }
    }

    suspend fun saveUpdateDialogAction(version: String, action: String, actedAt: Long) {
        context.dataStore.edit {
            it[Keys.UPDATE_DIALOG_LAST_ACTION_VERSION] = version
            it[Keys.UPDATE_DIALOG_LAST_ACTION] = action
            it[Keys.UPDATE_DIALOG_LAST_ACTION_AT] = actedAt
        }
    }

    suspend fun migrateLegacyDefaults() {
        context.dataStore.edit {
            if (it[Keys.DIRECT_DC_DEFAULTS_V2_MIGRATED] == true) return@edit

            val dc2 = it[Keys.DC2].orEmpty().trim()
            if (dc2.isBlank() || dc2 == LEGACY_DIRECT_DC_IP) {
                it[Keys.DC2] = DEFAULT_DIRECT_DC2_IP
            }

            val dc4 = it[Keys.DC4].orEmpty().trim()
            if (dc4.isBlank() || dc4 == LEGACY_DIRECT_DC_IP) {
                it[Keys.DC4] = DEFAULT_DIRECT_DC4_IP
            }

            it[Keys.DIRECT_DC_DEFAULTS_MIGRATED] = true
            it[Keys.DIRECT_DC_DEFAULTS_V2_MIGRATED] = true
        }
    }

    // Capture the values now. A tab change must not cancel the pending write.
    fun scheduleSave(isDcAuto: Boolean, dc1: String, dc2: String, dc3: String, dc4: String, dc5: String, dc203: String,
                        dc1m: String, dc2m: String, dc3m: String, dc4m: String, dc5m: String, dc203m: String,
                        isExperimental: Boolean, bindIp: String, port: String, poolSize: Int,
                        cfproxyEnabled: Boolean, customCfDomainEnabled: Boolean, customCfDomain: String) {
        val store = context.dataStore
        pendingEdit?.cancel()
        pendingEdit = edits.launch {
            delay(200)
            store.edit {
                it[Keys.IS_DC_AUTO] = isDcAuto
                it[Keys.DC1] = dc1
                it[Keys.DC2] = dc2
                it[Keys.DC3] = dc3
                it[Keys.DC4] = dc4
                it[stringPreferencesKey("dc5")] = dc5
                it[stringPreferencesKey("dc203")] = dc203
                it[stringPreferencesKey("dc1m")] = dc1m
                it[stringPreferencesKey("dc2m")] = dc2m
                it[stringPreferencesKey("dc3m")] = dc3m
                it[stringPreferencesKey("dc4m")] = dc4m
                it[stringPreferencesKey("dc5m")] = dc5m
                it[stringPreferencesKey("dc203m")] = dc203m
                it[Keys.IS_EXPERIMENTAL_MODE] = isExperimental
                it[Keys.BIND_IP] = bindIp
                it[Keys.PORT] = port
                it[Keys.POOL_SIZE] = poolSize
                it[Keys.CFPROXY_ENABLED] = cfproxyEnabled
                it[Keys.CUSTOM_CF_DOMAIN_ENABLED] = customCfDomainEnabled
                it[Keys.CUSTOM_CF_DOMAIN] = customCfDomain
            }
        }
    }
}
