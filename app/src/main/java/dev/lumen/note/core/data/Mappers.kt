package dev.lumen.note.core.data

import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.Category
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind

/**
 * 实体 ↔ 领域模型的翻译层。
 *
 * 原则：**读路径不抛异常**。库里出现脏值（人工改库、旧版本残留）时给出可用的兜底，
 * 而不是让列表页整页崩掉——崩溃在这里等于「用户所有存档打不开」。
 * 所有 `toModel` 都遵守这一条。
 */

fun ItemEntity.toModel(): Item = Item(
    id = id,
    kind = ItemKind.fromDb(kind),
    title = title,
    body = body,
    url = url,
    siteName = siteName,
    excerpt = excerpt,
    snapshotFile = snapshotFile,
    snapshotSha256 = snapshotSha256,
    captureState = CaptureState.fromDb(captureState),
    errorCode = errorCode,
    errorMessage = errorMessage,
    categoryId = categoryId,
    pinned = pinned,
    archived = archived,
    deletedAt = deletedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
    capturedAt = capturedAt,
    publishedAt = publishedAt,
    sourceApp = sourceApp,
    traceId = traceId,
)

fun Item.toEntity(): ItemEntity = ItemEntity(
    id = id,
    kind = kind.name,
    title = title,
    body = body,
    url = url,
    siteName = siteName,
    excerpt = excerpt,
    snapshotFile = snapshotFile,
    snapshotSha256 = snapshotSha256,
    captureState = captureState.name,
    errorCode = errorCode,
    errorMessage = errorMessage,
    categoryId = categoryId,
    pinned = pinned,
    archived = archived,
    deletedAt = deletedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
    capturedAt = capturedAt,
    publishedAt = publishedAt,
    sourceApp = sourceApp,
    traceId = traceId,
)

fun CategoryEntity.toModel(): Category = Category(
    id = id,
    name = name,
    colorKey = colorKey,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

fun Category.toEntity(): CategoryEntity = CategoryEntity(
    id = id,
    name = name,
    colorKey = colorKey,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

fun CaptureAttemptEntity.toModel(): CaptureAttempt = CaptureAttempt(
    id = id,
    itemId = itemId,
    traceId = traceId,
    stage = stage.ifBlank { AttemptStage.ENQUEUED },
    status = status.ifBlank { AttemptStatus.FAILED },
    message = message,
    httpStatus = httpStatus,
    bytes = bytes,
    startedAt = startedAt,
    durationMs = durationMs,
)

fun CaptureAttempt.toEntity(): CaptureAttemptEntity = CaptureAttemptEntity(
    id = id,
    itemId = itemId,
    traceId = traceId,
    stage = stage,
    status = status,
    message = message,
    httpStatus = httpStatus,
    bytes = bytes,
    startedAt = startedAt,
    durationMs = durationMs,
)
