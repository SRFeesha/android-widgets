# Add project specific ProGuard rules here.
-dontwarn org.eclipse.paho.**
-keep class org.eclipse.paho.** { *; }

# Glance instantiates the tap callback by class name, so R8 can't see its constructor. Without this, keys do nothing in release.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { public <init>(); }
