# Keep `Companion` object fields and serializers of kotlinx.serialization classes
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}

-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    public static ** INSTANCE;
}

# Keep EventBus @Subscribe methods & event models
-keepattributes *Annotation*
-keepclassmembers class * {
    @org.greenrobot.eventbus.Subscribe <methods>;
}
-keep enum org.greenrobot.eventbus.ThreadMode { *; }
-keep class com.biscphone.models.** { *; }

# Keep ViewPager.mScroller accessed via reflection in SwipeAwareViewPager
-keepclassmembers class androidx.viewpager.widget.ViewPager {
    android.widget.Scroller mScroller;
}

# Keep custom views & launcher activity aliases
-keep class com.biscphone.views.** { *; }
-keep class com.biscphone.activities.SplashActivity { *; }

# Strip debug/verbose/info logging in release builds to prevent PII leaks to logcat
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-assumenosideeffects class com.biscphone.commons.helpers.ConstantsKt {
    public static int mydebug(...);
}
