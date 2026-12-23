package dev.lumen.note.core.data

/**
 * 快照限额（P7：设置里可配，默认 4 MiB 单文件 / 200 MiB 总量）。
 *
 * [maxBytes] 是**单个快照**的字节上限（原来写死 `SnapshotStore.MAX_SNAPSHOT_BYTES`）；
 * [quotaBytes] 是**全部快照**的总额（原来写死 `SnapshotStore.QUOTA_BYTES`）。
 * 用户的话：*「200 兆或者 4 兆，不是二选一，你可以在设置里面配置嘛，默认的话就是 4m」*——
 * 两个都做成偏好，默认值保持原样（4 MiB / 200 MiB）。
 */
data class SnapshotLimits(
    val maxBytes: Long = SnapshotStore.MAX_SNAPSHOT_BYTES,
    val quotaBytes: Long = SnapshotStore.QUOTA_BYTES,
)
