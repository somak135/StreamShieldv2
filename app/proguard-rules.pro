# R8 rules for the optimized builds (the `fast` build type; `release` if it is ever minified).
# https://developer.android.com/topic/performance/app-optimization/enable-app-optimization
#
# Room, WorkManager, Media3, DataStore, OkHttp and Coil bring their own rules. When R8 reports
# missing classes, add a -dontwarn for exactly those classes here, with a comment saying why.

# Shrink and optimize, but keep class and method names: crash logs stay readable without a
# mapping file (personal-use app; the size saved by renaming does not matter).
-dontobfuscate

# The page -> app bridges (BrowserController.PageBridge, BrowsePageController.Bridge,
# ShortsPageController.Bridge): their methods are called only from the page's JavaScript, so R8
# would otherwise remove them.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipe Extractor. Rules from its README (Rhino, its JavaScript engine, is used through
# reflection) and from NewPipe's own app/proguard-rules.pro.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
# Its "x minutes ago" patterns are loaded by class name for each language.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

# The sync code scanner (Google's code scanner, ML Kit) builds its parts from class names listed in
# the manifest (ComponentRegistrar meta-data) and creates them with their no-argument constructor.
# R8 removed those constructors: in the fast build the scanner failed with "Could not instantiate
# com.google.mlkit.common.internal.CommonComponentRegistrar" (found on the owner's phone, December
# 2026; debug builds were fine).
-keep class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }
