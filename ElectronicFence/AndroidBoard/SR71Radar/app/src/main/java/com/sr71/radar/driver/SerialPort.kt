package com.sr71.radar.driver

/** 原生 termios 串口：PPI 必须显式使用 9600、8E1，不能沿用系统默认 8N1。 */
object SerialPort {
    init { System.loadLibrary("sr71_serial") }

    external fun nativeOpen(dev: String, baud: Int): Int
    external fun nativeRead(fd: Int, buffer: ByteArray, timeoutMs: Int): Int
    external fun nativeWrite(fd: Int, data: ByteArray): Int
    external fun nativeFlushInput(fd: Int): Int
    external fun nativeClose(fd: Int): Int
}
