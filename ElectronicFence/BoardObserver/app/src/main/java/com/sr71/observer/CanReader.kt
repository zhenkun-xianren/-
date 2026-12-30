package com.sr71.observer

import android.os.SystemClock
import kotlin.concurrent.thread

internal class CanReader(private val port: Int, private val engine: Engine) {
    private external fun openPort(index: Int): Int
    private external fun nextFrame(fd: Int, buffer: ByteArray): Int
    private external fun closePort(fd: Int)
    @Volatile private var running = true
    @Volatile var status = "正在打开 can" + port
        private set
    private fun error(n: Int) = when (-n) {
        100 -> "接口未启用"
        1,13 -> "系统拒绝访问"
        19,6 -> "未找到接口"
        else -> "读取失败 " + n
    }
    fun start() {
        thread(isDaemon=true, name="ObserverCAN") {
            try {
                System.loadLibrary("observer")
                val frame=ByteArray(8)
                while(running) {
                    val fd=openPort(port)
                    if(fd>=0) {
                        status="已打开，等待目标报文"
                        try {
                            while(running) {
                                val id=nextFrame(fd,frame)
                                if(id<0) { status=error(id); break }
                                if(id>0 && running) {
                                    engine.accept(id,frame,SystemClock.elapsedRealtime())
                                    status="只读采集"
                                }
                            }
                        } finally { closePort(fd) }
                    } else status=error(fd)
                    if(running) Thread.sleep(1200)
                }
            } catch(_: UnsatisfiedLinkError) { status="此设备不支持 CAN 驱动" }
        }
    }
    fun stop(){running=false}
}
