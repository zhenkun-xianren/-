package com.sr71.radar.ai

import android.graphics.Bitmap

/**
 * RKNN NPU 推理引擎（RK3568）：dlopen 设备 librknnrt.so。
 * 输入 uint8 NHWC RGB（letterbox 到 416×416），输出 float32，与 ONNX 输出布局一致。
 */
class RknnEngine(modelBytes: ByteArray, val imgSize: Int = 416) {

    companion object {
        init {
            System.loadLibrary("rknn_jni")
        }
        /** 探测设备是否有可用 RKNN 运行时 */
        @JvmStatic external fun nativeInit(model: ByteArray): Long
        @JvmStatic external fun nativeRun(ctx: Long, rgb: ByteArray,
                                          w: Int, h: Int, out: FloatArray): Int
        @JvmStatic external fun nativeRelease(ctx: Long)
    }

    private var ctx: Long = nativeInit(modelBytes)
    val available get() = ctx != 0L

    /** 输出缓冲（复用，避免每帧分配）：[1, outCh, N] 展平 */
    private var outBuf = FloatArray(0)
    /** 预处理复用缓冲：高频推理下每帧新建会引发 GC 抖动（视频卡顿来源之一） */
    private var pxBuf = IntArray(0)
    private var rgbBuf = ByteArray(0)
    private var lbBmp: Bitmap? = null
    private val lbCanvas = android.graphics.Canvas()

    /**
     * 对位图做 letterbox + uint8 NHWC 推理。
     * 返回 (输出float数组, 有效float数, letterbox缩放比r)，失败返回 null。
     * 输出布局与 ONNX 相同：[1, outCh, N] 通道在前。
     */
    fun run(src: Bitmap, outCh: Int, n: Int): Triple<FloatArray, Int, Float>? {
        if (ctx == 0L) return null
        val s = imgSize
        val vw = src.width.toFloat()
        val vh = src.height.toFloat()
        val r = minOf(s / vw, s / vh)
        val nw = (vw * r).toInt().coerceAtLeast(1)
        val nh = (vh * r).toInt().coerceAtLeast(1)
        // 缩放绘制进复用位图（替代 createScaledBitmap，不再每次堆分配）
        var bmp = lbBmp
        if (bmp == null || bmp.width != nw || bmp.height != nh) {
            try { bmp?.recycle() } catch (_: Throwable) {}
            bmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
            lbBmp = bmp
        }
        lbCanvas.setBitmap(bmp)
        lbCanvas.drawBitmap(src, null, android.graphics.Rect(0, 0, nw, nh), null)
        if (pxBuf.size < nw * nh) pxBuf = IntArray(nw * nh)
        bmp.getPixels(pxBuf, 0, nw, 0, 0, nw, nh)
        if (rgbBuf.size != s * s * 3) rgbBuf = ByteArray(s * s * 3)
        val rgb = rgbBuf
        java.util.Arrays.fill(rgb, 114.toByte())
        for (y in 0 until nh) {
            val rowOff = y * nw
            val outRow = y * s * 3
            for (x in 0 until nw) {
                val p = pxBuf[rowOff + x]
                val o = outRow + x * 3
                rgb[o] = (p shr 16 and 0xFF).toByte()
                rgb[o + 1] = (p shr 8 and 0xFF).toByte()
                rgb[o + 2] = (p and 0xFF).toByte()
            }
        }
        val need = outCh * n
        if (outBuf.size < need) outBuf = FloatArray(need)
        val got = nativeRun(ctx, rgb, s, s, outBuf)
        if (got <= 0) return null
        return Triple(outBuf, got, r)
    }

    fun release() {
        if (ctx != 0L) {
            nativeRelease(ctx)
            ctx = 0
        }
        try { lbBmp?.recycle() } catch (_: Throwable) {}
        lbBmp = null
    }
}
