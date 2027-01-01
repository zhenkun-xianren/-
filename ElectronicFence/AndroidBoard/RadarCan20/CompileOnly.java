package com.sr71.radar;

// Type declarations used solely by javac. These classes are never packaged.
abstract class MainActivity extends android.app.Activity {
    static native void sr71AttachCan(MainActivity activity);
    static native boolean sr71ConfigureCan(MainActivity activity);
}
abstract class AppConfig {
    static AppConfig INSTANCE;
    abstract String getCanIface();
    abstract int getCanBitrate();
}
