package com.sr71.radar

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class DownloadSettingsTest {
    @Test fun directShortcutOnlyTargetsSystemPackage(){
        val received=mutableListOf<Intent>()
        val result=DownloadSettings.launch(30){ received.add(it) }
        assertEquals(DownloadSettings.Page.WIRELESS,result)
        val intent=received.single()
        assertEquals("com.android.settings",intent.`package`)
        assertEquals("android.settings.WIRELESS_DEBUGGING_SETTINGS",intent.action)
        assertNull(intent.extras)
        assertNull(intent.data)
    }
    @Test fun supportsDedicatedSettingsActivity(){
        val result=DownloadSettings.launch(33){
            if(it.component==null) throw ActivityNotFoundException()
            assertEquals("com.android.settings",it.component!!.packageName)
            assertTrue(it.component!!.className.endsWith("WirelessDebuggingActivity"))
            assertNull(it.extras)
        }
        assertEquals(DownloadSettings.Page.WIRELESS,result)
    }
    @Test fun fallsBackToDeveloperOptionsWithWirelessRowHint(){
        val result=DownloadSettings.launch(34){
            if(it.component!=null) throw SecurityException("not exported")
            if(it.action!=Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) throw ActivityNotFoundException()
            val key=":settings:fragment_args_key"
            assertEquals("toggle_adb_wireless",it.getStringExtra(key))
            assertEquals("toggle_adb_wireless",it.getBundleExtra(":settings:show_fragment_args")!!.getString(key))
            assertEquals(setOf(key,":settings:show_fragment_args"),it.extras!!.keySet())
        }
        assertEquals(DownloadSettings.Page.DEVELOPER,result)
    }
    @Test fun settingsOnlyOrNoSupportedScreen(){
        val result=DownloadSettings.launch(31){
            if(it.action!=Settings.ACTION_SETTINGS)throw ActivityNotFoundException()
        }
        assertEquals(DownloadSettings.Page.SETTINGS,result)
        assertEquals(DownloadSettings.Page.UNAVAILABLE,DownloadSettings.launch(30){throw SecurityException()})
        assertEquals(DownloadSettings.Page.UNAVAILABLE,DownloadSettings.launch(29){fail("No wireless pair page")})
    }
}
