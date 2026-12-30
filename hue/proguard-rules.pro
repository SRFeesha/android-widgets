# OkHttp and kotlinx.serialization bring their own rules.
# Glance creates a widget's tap action by its class name; without this R8 drops the constructor and taps do nothing.
-keep class * extends androidx.glance.appwidget.action.ActionCallback { <init>(); }
