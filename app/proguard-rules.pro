# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}
-adaptclassstrings
-adaptresourcefilecontents
-keepattributes SourceFile,LineNumberTable
-repackageclasses 'org.cosmicide.internal'

-keep class org.cosmicide.plugin.api.** { *; }
-keep class org.cosmicide.plugin.runtime.** { *; }
-keep class org.cosmicide.editor.** { *; }
-keep class org.cosmicide.project.** { *; }
-keep class org.cosmicide.command.** { *; }
-keep class org.cosmicide.ui.** { *; }
-keep class org.cosmicide.vcs.** { *; }
-keep class org.cosmicide.workspace.** { *; }
-keep class org.cosmicide.mcp.** { *; }
-keep class org.cosmicide.plugins.** { *; }
-keep class org.cosmicide.core.editor.** { *; }
-keep class org.cosmicide.core.markdown.** { *; }
-keep class org.cosmicide.util.** { *; }

-keep class com.github.luben.zstd.** { *; }

-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn org.gradle.internal.impldep.com.google.j2objc.annotations.*
-dontwarn org.gradle.internal.impldep.org.jetbrains.annotations.Contract

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile