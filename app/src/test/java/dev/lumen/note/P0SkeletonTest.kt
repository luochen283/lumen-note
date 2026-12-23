package dev.lumen.note

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * P0 的验收测试：证明「这个 APK 装上去能起来」。
 *
 * 为什么必须有这层：本项目没有真机、没有模拟器（D-004 §4）。
 * 只跑 assembleDebug 只能证明「编译通过」，证明不了：
 *   - Application.onCreate 里的代码不会在启动瞬间抛异常；
 *   - 主题 XML 引用的 color/drawable 都真实存在（编译期不查这些）；
 *   - MainActivity 能走完 onCreate 并渲染出第一帧；
 *   - 资源 ID 在运行期能解析（非 ASCII 路径最可能坏在这一步）。
 * Robolectric 在 JVM 上跑真实 Android 运行时，能覆盖上述四点。
 *
 * 它不能证明的：真实设备上的字体、触摸、内存占用、系统版本差异。
 * 这些一律标「未验证（无设备）」，不要写成「已验证」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P0SkeletonTest {

    @Test
    fun `application 启动不抛异常`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertNotNull("Application 上下文为空", app)
        // 走一遍真实的 onCreate（Robolectric 默认不会替我们调）
        app.onCreate()
    }

    @Test
    fun `MainActivity 能走完 onCreate`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.setup().get()
        assertNotNull(activity)
        assertFalse("Activity 在 onCreate 后即被销毁", activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun `应用名与包名可解析`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val label = context.getString(R.string.app_name)
        assertTrue("应用名应为「拾光」，实际为 $label", label == "拾光")
        assertTrue(
            "包名应为 dev.lumen.note，实际为 ${context.packageName}",
            context.packageName == "dev.lumen.note",
        )
    }

    @Test
    fun `主题引用的资源全部存在`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // 这三个是 themes.xml 里直接引用的，任一缺失都会导致启动即崩
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_background))
        assertNotNull(context.getDrawable(R.drawable.ic_launcher_foreground))
        assertTrue(context.getColor(R.color.paper) != 0)
    }

    @Test
    fun `崩溃日志目录可写且能读回`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.filesDir, "crash")
        assertTrue("崩溃目录创建失败", dir.exists() || dir.mkdirs())
        val probe = File(dir, "probe.txt")
        probe.writeText("ok")
        assertTrue(probe.exists())
        assertTrue(probe.readText() == "ok")
        probe.delete()
    }
}
