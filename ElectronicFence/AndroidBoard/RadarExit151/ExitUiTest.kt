package com.sr71.radar

import android.app.Dialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ExitUiTest {
    private val folder = File(requireNotNull(System.getProperty("proofDir"))).apply { mkdirs() }

    private fun nodes(v: View): List<View> =
        listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { nodes(v.getChildAt(it)) } else emptyList()
    private fun button(root: View, text: String) = nodes(root).filterIsInstance<Button>().single { it.text.toString()==text }
    private fun layout(root: View, w: Int, h: Int) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        root.layout(0,0,w,h)
    }
    private fun snap(root: View, name: String, modal: Dialog?=null) {
        layout(root,1280,800)
        val bitmap = Bitmap.createBitmap(1280,800,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        root.draw(canvas)
        if(modal!=null) {
            canvas.drawColor(Color.argb(145,0,0,0))
            val card=modal.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            card.measure(View.MeasureSpec.makeMeasureSpec(490,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(600,View.MeasureSpec.AT_MOST))
            val height=card.measuredHeight
            card.layout(0,0,490,height)
            canvas.translate(395f,(800-height)/2f)
            card.draw(canvas)
        }
        File(folder,name+".png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        bitmap.recycle()
    }
    private fun dialog(activity: MainActivity): Dialog {
        val f=MainActivity::class.java.getDeclaredField("exitDialog")
        f.isAccessible=true
        return f.get(activity) as Dialog
    }
    @Test fun actualControlsInIsolatedActivity() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        val root=a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        shadowOf(Looper.getMainLooper()).idle()
        val exit=button(root,"退出")
        val settings=button(root,"设置")
        for (width in listOf(1280,800)) {
            layout(root,width,800)
            assertTrue("Exit must fit the row at "+width,exit.left>settings.right && exit.right<=(exit.parent as View).width)
            assertTrue(exit.width>=80 && exit.height>=44 && exit.isShown)
        }
        snap(root,"main")
        assertTrue(exit.performClick())
        val first=dialog(a)
        val content=first.window!!.decorView
        val field=nodes(content).filterIsInstance<EditText>().single()
        snap(root,"password",first)
        assertTrue(first.isShowing && !field.isSaveEnabled)
        exit.performClick()
        assertSame(first,dialog(a))
        val confirm=button(content,"确认退出")
        for (bad in listOf("", " ", AppConfig.adminPw+" ", AppConfig.adminPw.uppercase())) {
            field.setText(bad)
            confirm.performClick()
            assertTrue("Invalid input keeps the session",first.isShowing && !a.isFinishing && field.text.isEmpty())
            assertFalse(WatchdogService.isManualExit(a))
        }
        snap(root,"incorrect",first)
        button(content,"取消").performClick()
        assertFalse(first.isShowing)
        assertFalse(a.isFinishing || WatchdogService.isManualExit(a))
        exit.performClick()
        val again=dialog(a)
        val controls=again.window!!.decorView
        val password=nodes(controls).filterIsInstance<EditText>().single()
        assertTrue(password.text.isEmpty())
        password.setText(AppConfig.adminPw)
        button(controls,"确认退出").performClick()
        assertTrue("No desktop keeps monitoring",again.isShowing && !a.isFinishing && !WatchdogService.isManualExit(a))
        val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        fun launcher(pkg:String):ResolveInfo {
            return ResolveInfo().apply {
                isDefault=true
                activityInfo=ActivityInfo().apply {
                    packageName=pkg; name=pkg+".TestHome"
                    enabled=true; exported=true
                    applicationInfo=ApplicationInfo().apply { packageName=pkg; flags=ApplicationInfo.FLAG_SYSTEM }
                }
            }
        }
        shadowOf(a.packageManager).addResolveInfoForIntent(home,launcher(a.packageName))
        shadowOf(a.packageManager).addResolveInfoForIntent(home,launcher("com.android.launcher3"))
        assertEquals("com.android.launcher3",ExitControls.desktop(a)?.component?.packageName)
        password.setText(AppConfig.adminPw)
        button(controls,"确认退出").performClick()
        assertFalse(again.isShowing)
        assertTrue(WatchdogService.isManualExit(a))
        assertEquals("com.android.launcher3",shadowOf(a).nextStartedActivity.component?.packageName)
        assertTrue("Radar task must finish", a.isFinishing)
        controller.pause().stop().destroy()
        assertTrue(WatchdogService.isManualExit(a))
    }
}
