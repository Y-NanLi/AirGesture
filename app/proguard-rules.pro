# 保留 Xposed 入口类，防止被混淆/裁剪
-keep class com.anc.airgesture.xposed.** { *; }
-keep class de.robv.android.xposed.** { *; }
-dontwarn de.robv.android.xposed.**
-dontwarn com.google.mediapipe.**