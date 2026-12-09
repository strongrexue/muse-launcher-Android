# 保留本应用全部类与成员，确保 @JavascriptInterface、反射及异常堆栈清晰可靠；
# R8 主要裁剪 appcompat / core / kotlin-stdlib 等依赖库中未使用的类与资源，显著降低安装包体积与运行时 DEX 内存。
-keep class com.seekstars.muselauncher.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.caverock.androidsvg.** { *; }
-dontwarn com.caverock.androidsvg.**

# WebViewUpgrade 靠运行时注解（@ClassType/@ClassName/@Method…）+ 反射驱动 hook，
# 库自带的 proguard.txt 是空的，不加 keep 规则 R8 会把它的类混淆掉（a0.a 这类名字），
# 注解在运行时读不到，升级时直接抛 NullPointerException（Mate 60 实测 2026-12-09）。
# 必须整包保留原名 + 注解。
-keep class com.norman.webviewup.** { *; }
-keepattributes *Annotation*
