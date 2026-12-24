package dev.lumen.note.core.auth

/**
 * 捕获写入的调用方身份（P7 的「鉴权，简单做一下」）。
 *
 * 这个应用没有账号、没有网络服务，谈不上 OAuth 那套；要挡的是一件事：
 * **只有我们自己知道的入口可以往库里写**——
 * 界面（快捷捕获）、系统分享（`MainActivity`）、便签编辑器（`NoteEditorViewModel`），
 * 以及 1.1.0 新增的缓冲区「存下」与划词菜单（都是用户显式动作）。
 * 别的代码路径想写，必须发明一个调用方身份，[CaptureAuth.isAllowed] 会直接拒。
 */
enum class CaptureCaller {
    /** 应用内界面：快捷捕获 / FAB。 */
    UI,

    /** 系统分享 `ACTION_SEND` 进来的文本。 */
    SHARE,

    /** 便签编辑器的保存。 */
    EDITOR,

    /** 1.1.0：缓冲区里用户点「存下」（缓冲区 → 正式条目，用户显式动作）。 */
    BUFFER,

    /** 1.1.0：划词菜单 `ACTION_PROCESS_TEXT`（系统选中文字后「丢进拾光」）。 */
    SELECTION,

    /** 测试用：代表「来路不明的调用方」，默认拒绝。 */
    UNKNOWN,
}

/**
 * 简单鉴权：白名单（默认拒绝）。
 *
 * 为什么不做 token：同一个进程里的代码没有秘密可守，token 只会让「谁发的」更难查。
 * 白名单的价值是**默认拒绝**——新增一条写出路时，必须显式说出自己是哪个调用方，
 * 否则 `CaptureService` 会返回 [dev.lumen.note.core.capture.CaptureService.Result.Failed]。
 */
object CaptureAuth {

    private val ALLOWED: Set<CaptureCaller> = setOf(
        CaptureCaller.UI,
        CaptureCaller.SHARE,
        CaptureCaller.EDITOR,
        CaptureCaller.BUFFER,
        CaptureCaller.SELECTION,
    )

    fun isAllowed(caller: CaptureCaller): Boolean = caller in ALLOWED
}
