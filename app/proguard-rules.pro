# 拾光 — R8 / ProGuard 规则
#
# 现状（P5）：release 已开 `isMinifyEnabled = true` + `isShrinkResources = true`，
# `:app:assembleRelease` 实测通过（R8 把约 40 MB 的 debug 包压到约 4 MB）。
# 下面只放**有明确依据**的规则：没依据的 keep 会吃掉 R8 的收益，还会掩盖真问题。
#
# 这里**故意没有 Room 的规则**：`ShiguangDatabase_Impl` 等代码由 KSP 生成，且被
# `ShiguangDatabase.open()` 直接引用（不是反射查找），R8 的静态分析足以保住它。
# 再写一条 `-keep class * extends RoomDatabase { *; }` 只会让整个数据层免于裁剪，收益为零。

# ---- kotlinx.serialization ----
# 生成的 `$$serializer` 是通过伴生对象的 `serializer()` 找到的，这条查找对 R8 不透明
# （走的是返回类型 + 生成类名约定）。不 keep 的话，release 包可能在**导出那一刻**才抛
# `SerializationException: Serializer for class ... not found`，而编译期与 debug 包都看不出来。
# 依据：kotlinx.serialization 官方 Android 章节给出的 R8 full mode 规则集。
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-dontnote kotlinx.serialization.SerializationKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class dev.lumen.note.**$$serializer { *; }
-keepclassmembers class dev.lumen.note.** {
    *** Companion;
}
-keepclasseswithmembers class dev.lumen.note.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- 未验证的部分（写清楚，别当成已验证）----
# 上述规则能否真的让 release 包的「导出」跑通，**没有设备可验**（[[D-004]] §6）。
# 编译期能证明的只有「R8 不报错」。真机清单见 docs/DEVICE_TEST.md 的「导出」一节。
