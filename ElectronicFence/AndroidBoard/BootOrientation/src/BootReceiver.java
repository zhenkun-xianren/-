package com.sr71.bootorientation;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    static final String TAG="SR71Orientation";
    static final String TARGET="quarter";

    static SharedPreferences config(Context context) {
        return context.createDeviceProtectedStorageContext().getSharedPreferences("boot_display",Context.MODE_PRIVATE);
    }

    static RotationPolicy.Result apply(final Context context, int target) {
        final ContentResolver cr=context.getContentResolver();
        return RotationPolicy.apply(target, new RotationPolicy.Display() {
            public boolean allowed() { return Settings.System.canWrite(context); }
            public int quarter() { return Settings.System.getInt(cr,Settings.System.USER_ROTATION,0); }
            public int autoRotate() { return Settings.System.getInt(cr,Settings.System.ACCELEROMETER_ROTATION,0); }
            public boolean setQuarter(int value) { return Settings.System.putInt(cr,Settings.System.USER_ROTATION,value); }
            public boolean setAutoRotate(int value) { return Settings.System.putInt(cr,Settings.System.ACCELEROMETER_ROTATION,value); }
        });
    }

    @Override public void onReceive(Context context,Intent intent) {
        String action=intent.getAction();
        if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action) && !Intent.ACTION_BOOT_COMPLETED.equals(action)) return;
        SharedPreferences prefs=config(context);
        int target=prefs.getInt(TARGET,-1);
        if (!RotationPolicy.valid(target)) return;
        RotationPolicy.Result result=apply(context,target);
        Log.i(TAG,action+" target="+target*90+" result="+result);
        int boot=Settings.Global.getInt(context.getContentResolver(),Settings.Global.BOOT_COUNT,-1);
        prefs.edit().putString("result",result.name()).putInt("boot",boot).putInt("lastTarget",target).commit();
    }
}
