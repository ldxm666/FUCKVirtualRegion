# Keep module entry and hook classes by name (minifyEnabled is false by default).
-keep class com.crola.vrvip.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn io.github.libxposed.**