package dev.lumen.note.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 主题模式（[[D-005]] §3.6）。
 *
 * 存的是名字而不是序号：以后插入新枚举值（比如 `AUTO_DARK_BY_CLOCK`）时，
 * 序号会整体错位，名字不会。
 */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    companion object {
        /** 库里读到未知值或 null 时回落 SYSTEM，不因为脏值崩在启动路径上。 */
        fun fromDb(raw: String?): ThemeMode = entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

/**
 * 用户偏好的只读快照。
 *
 * 注意：**业务数据不放这里**（[[D-005]] §3.6）。便签、链接、盒子都在 Room 里，
 * DataStore 只装「打开应用第一个要读的几个开关」。
 */
data class UserPrefs(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val firstLaunchDone: Boolean = false,
    val defaultCategoryId: String? = null,
    val lastExportAt: Long? = null,
    /** 单个快照的字节上限（P7：设置里可配，默认 4 MiB）。 */
    val snapshotMaxBytes: Long = SnapshotStore.MAX_SNAPSHOT_BYTES,
    /** 全部快照的总额上限（P7：设置里可配，默认 200 MiB）。 */
    val snapshotQuotaBytes: Long = SnapshotStore.QUOTA_BYTES,
    /** P17 · B3：上一只访客的「停栖开始」时刻；没有记录为 null。 */
    val birdLastVisitAt: Long? = null,
    /** P17 · B3：下一只访客的「停栖开始」时刻（绝对毫秒）；null = 还没排过。 */
    val birdNextVisitAt: Long? = null,
)

/**
 * DataStore Preferences 包装（[[D-005]] §3.6）。
 *
 * 为什么用 DataStore 而不是 SharedPreferences：
 * - SharedPreferences 的 `apply()` 异步落盘、`commit()` 阻塞主线程，两者都不好；
 * - DataStore 给的是 `Flow`，主题切换能直接驱动重组，不需要额外监听器；
 * - 它没有 ANR 面（写操作在 IO 线程，且不会在主线程读整个文件）。
 *
 * [dataStore] 由外面注入而不是在这里用 `by preferencesDataStore` 扩展属性：
 * 单元测试要能塞一个临时目录的实例，扩展属性是单例、没法替换。
 */
class PrefsStore(private val dataStore: DataStore<Preferences>) {

    val flow: Flow<UserPrefs> = dataStore.data.map { prefs ->
        UserPrefs(
            themeMode = ThemeMode.fromDb(prefs[KEY_THEME_MODE]),
            firstLaunchDone = prefs[KEY_FIRST_LAUNCH_DONE] ?: false,
            defaultCategoryId = prefs[KEY_DEFAULT_CATEGORY_ID],
            lastExportAt = prefs[KEY_LAST_EXPORT_AT],
            // P17：原值读回，不再 coerceAtLeast(1024) 夹紧。PrefsStore 只存与读，不做业务判断；
            // 合法性由 SettingsViewModel 在写入前用 validateLimits 判，缺省回落默认值。
            snapshotMaxBytes = prefs[KEY_SNAPSHOT_MAX_BYTES] ?: SnapshotStore.MAX_SNAPSHOT_BYTES,
            snapshotQuotaBytes = prefs[KEY_SNAPSHOT_QUOTA_BYTES] ?: SnapshotStore.QUOTA_BYTES,
            birdLastVisitAt = prefs[KEY_BIRD_LAST_VISIT_AT],
            birdNextVisitAt = prefs[KEY_BIRD_NEXT_VISIT_AT],
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setFirstLaunchDone(done: Boolean = true) {
        dataStore.edit { it[KEY_FIRST_LAUNCH_DONE] = done }
    }

    /** 传 null 表示取消默认盒子，所以要先 remove 再判断是否写回。 */
    suspend fun setDefaultCategoryId(categoryId: String?) {
        dataStore.edit { prefs ->
            if (categoryId == null) {
                prefs.remove(KEY_DEFAULT_CATEGORY_ID)
            } else {
                prefs[KEY_DEFAULT_CATEGORY_ID] = categoryId
            }
        }
    }

    suspend fun setLastExportAt(epochMillis: Long) {
        dataStore.edit { it[KEY_LAST_EXPORT_AT] = epochMillis }
    }

    /**
     * P17：单快照上限。**原值写入**，不再 coerceAtLeast(1024)——
     * PrefsStore 只存与读，不做业务判断；上下限/比例由调用方写前用 [validateLimits] 判。
     */
    suspend fun setSnapshotMaxBytes(bytes: Long) {
        dataStore.edit { it[KEY_SNAPSHOT_MAX_BYTES] = bytes }
    }

    /** P17：快照总量配额。原值写入（同 [setSnapshotMaxBytes]）。 */
    suspend fun setSnapshotQuotaBytes(bytes: Long) {
        dataStore.edit { it[KEY_SNAPSHOT_QUOTA_BYTES] = bytes }
    }

    /** P17 · B3：把下一只访客的排期写回 DataStore（重启不重置）。 */
    suspend fun setBirdVisit(lastVisitAt: Long?, nextVisitAt: Long?) {
        dataStore.edit { prefs ->
            if (lastVisitAt == null) prefs.remove(KEY_BIRD_LAST_VISIT_AT) else prefs[KEY_BIRD_LAST_VISIT_AT] = lastVisitAt
            if (nextVisitAt == null) prefs.remove(KEY_BIRD_NEXT_VISIT_AT) else prefs[KEY_BIRD_NEXT_VISIT_AT] = nextVisitAt
        }
    }

    private companion object {
        val KEY_THEME_MODE = stringPreferencesKey("themeMode")
        val KEY_FIRST_LAUNCH_DONE = booleanPreferencesKey("firstLaunchDone")
        val KEY_DEFAULT_CATEGORY_ID = stringPreferencesKey("defaultCategoryId")
        val KEY_LAST_EXPORT_AT = longPreferencesKey("lastExportAt")
        val KEY_SNAPSHOT_MAX_BYTES = longPreferencesKey("snapshotMaxBytes")
        val KEY_SNAPSHOT_QUOTA_BYTES = longPreferencesKey("snapshotQuotaBytes")
        val KEY_BIRD_LAST_VISIT_AT = longPreferencesKey("birdLastVisitAt")
        val KEY_BIRD_NEXT_VISIT_AT = longPreferencesKey("birdNextVisitAt")
    }
}
