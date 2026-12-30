package com.sr71.radar.ai

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer

/**
 * AI 视觉检测（安卓端）：ONNX Runtime Mobile + YOLOv8n（416 输入）。
 * 与 Win 版同一模型体系，行为一致：人员 / 车辆 / 异物三类，
 * 轨道（行车走廊）归一化多边形入侵判断。
 */

data class AiDet(
    val cls: Int,
    val cat: Int,            // 0=人员 1=车辆 2=异物
    val name: String,
    val conf: Float,
    var x1: Float, var y1: Float, var x2: Float, var y2: Float,  // 视频像素坐标
    var intruder: Boolean = false,
) {
    /** 取帧降采样后，把位图像素坐标放大回视频像素坐标 */
    fun scaleBy(sx: Float, sy: Float) {
        x1 *= sx; x2 *= sx; y1 *= sy; y2 *= sy
    }
}

/** 姿态估计结果：单人框 + 17 个关键点（视频像素坐标 + 可见度 0..1） */
data class PosePerson(
    var x1: Float, var y1: Float, var x2: Float, var y2: Float,
    val conf: Float,
    val kpts: FloatArray,   // 17×3：x,y,vis
) {
    /** 取帧降采样后，把骨骼坐标放大回视频像素坐标 */
    fun scaleKpts(sx: Float, sy: Float) {
        x1 *= sx; x2 *= sx; y1 *= sy; y2 *= sy
        for (i in 0 until 17) {
            kpts[i * 3] *= sx
            kpts[i * 3 + 1] *= sy
        }
    }
}

object PoseDefs {
    // COCO 17 关键点：0鼻 1左眼 2右眼 3左耳 4右耳 5左肩 6右肩 7左肘 8右肘
    // 9左腕 10右腕 11左髋 12右髋 13左膝 14右膝 15左踝 16右踝
    val BONES = arrayOf(
        5 to 6, 5 to 7, 7 to 9, 6 to 8, 8 to 10, 5 to 11, 6 to 12,
        11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
        0 to 1, 0 to 2, 1 to 3, 2 to 4)
    const val VIS_THR = 0.4f
}

object AiNames {
    val COCO = arrayOf(
        "人", "自行车", "汽车", "摩托车", "飞机", "巴士", "火车", "卡车", "船",
        "红绿灯", "消防栓", "停车标志", "停车计时器", "长椅", "鸟", "猫", "狗", "马",
        "羊", "牛", "大象", "熊", "斑马", "长颈鹿", "背包", "雨伞", "手提包", "领带",
        "手提箱", "飞盘", "滑雪板", "单板滑雪", "运动球", "风筝", "棒球棒", "棒球手套",
        "滑板", "冲浪板", "网球拍", "瓶子", "酒杯", "杯子", "叉子", "刀", "勺子", "碗",
        "香蕉", "苹果", "三明治", "橙子", "西兰花", "胡萝卜", "热狗", "披萨", "甜甜圈",
        "蛋糕", "椅子", "沙发", "盆栽", "床", "餐桌", "马桶", "电视", "笔记本电脑",
        "鼠标", "遥控器", "键盘", "手机", "微波炉", "烤箱", "烤面包机", "水槽", "冰箱",
        "书", "时钟", "花瓶", "剪刀", "泰迪熊", "吹风机", "牙刷")
    private val VEHICLES = setOf(1, 2, 3, 5, 6, 7)
    fun categorize(cls: Int) = when {
        cls == 0 -> 0
        cls in VEHICLES -> 1
        else -> 2
    }
    val CAT = arrayOf("人员", "车辆", "异物")

    /** 射线法：归一化坐标点是否在多边形内 */
    fun normInPoly(nx: Float, ny: Float, poly: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val (xi, yi) = poly[i]
            val (xj, yj) = poly[j]
            if ((yi > ny) != (yj > ny) &&
                nx < (xj - xi) * (ny - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}

class AiEngine(ctx: Context, modelAsset: String = "yolov8n_416.onnx") {
    private val imgSize = 416
    private val appCtx = ctx.applicationContext
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    private var inputName = ""

    // RKNN NPU 后端（优先）；null 则退回 ONNX Runtime CPU
    private var rknn: RknnEngine? = null
    private var rknnPose: RknnEngine? = null

    // 姿态估计（yolov8n-pose，416 输入，输出 [1,56,N]）懒加载
    private var poseSession: OrtSession? = null
    private var poseInputName = ""
    @Volatile var poseReady = false
        private set

    @Volatile var lastMs = 0L
        private set
    @Volatile private var closed = false
    @Volatile private var loggedShape = false
    private var dbgN = 0

    init {
        // 优先 RKNN NPU（assets 内 .rknn 模型存在且运行时可用时）
        try {
            val b = ctx.assets.open("yolov8n_416_rk3568_fp16.rknn").readBytes()
            val e = RknnEngine(b)
            if (e.available) {
                rknn = e
                android.util.Log.i("SR71AI", "RKNN NPU 就绪（检测模型）")
            } else {
                e.release()
            }
        } catch (t: Throwable) {
            android.util.Log.w("SR71AI", "RKNN 检测模型不可用：${t.message}")
        }
        if (rknn == null) {
            val bytes = ctx.assets.open(modelAsset).readBytes()
            val opts = OrtSession.SessionOptions().apply {
                // 只开 2 线程：给两路 RTSP 解码留 CPU 余量，避免视频卡顿
                setIntraOpNumThreads(2)
                try {
                    addNnapi()          // RK3568 NPU/GPU 可用则大幅提速
                    android.util.Log.i("SR71AI", "已请求 NNAPI 加速")
                } catch (t: Throwable) {
                    android.util.Log.w("SR71AI", "NNAPI 不可用，退回 CPU")
                }
            }
            session = env.createSession(bytes, opts)
            inputName = session!!.inputNames.first()
            android.util.Log.i("SR71AI", "引擎就绪：输入=$inputName " +
                "输入集=${session!!.inputNames} 输出集=${session!!.outputNames}")
        }
    }

    fun close() {
        if (!closed) {
            closed = true
            try { session?.close() } catch (_: Throwable) {}
            try { poseSession?.close() } catch (_: Throwable) {}
            try { rknn?.release() } catch (_: Throwable) {}
            try { rknnPose?.release() } catch (_: Throwable) {}
        }
    }

    /** 懒加载姿态模型（首次检测到人员时调用，避免拖慢启动） */
    private fun ensurePose(): OrtSession? {
        poseSession?.let { return it }
        return try {
            val bytes = appCtx.assets.open("yolov8n_pose_416.onnx").readBytes()
            val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
            val s = env.createSession(bytes, opts)
            poseInputName = s.inputNames.first()
            poseSession = s
            poseReady = true
            android.util.Log.i("SR71AI", "姿态模型就绪：输入=$poseInputName")
            s
        } catch (t: Throwable) {
            android.util.Log.e("SR71AI", "姿态模型加载失败", t)
            null
        }
    }

    /** letterbox 预处理：等比缩放 + 114 灰边，返回 (CHW 数据, 缩放比 r) */
    private fun letterbox(src: Bitmap, s: Int): Pair<FloatArray, Float> {
        val vw = src.width.toFloat()
        val vh = src.height.toFloat()
        val r = minOf(s / vw, s / vh)
        val nw = (vw * r).toInt().coerceAtLeast(1)
        val nh = (vh * r).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createScaledBitmap(src, nw, nh, true)
        val area = s * s
        val chw = FloatArray(3 * area)
        // 114 灰底
        java.util.Arrays.fill(chw, 0, area, 114 / 255f)
        java.util.Arrays.fill(chw, area, 2 * area, 114 / 255f)
        java.util.Arrays.fill(chw, 2 * area, 3 * area, 114 / 255f)
        val px = IntArray(nw * nh)
        bmp.getPixels(px, 0, nw, 0, 0, nw, nh)
        if (bmp !== src) bmp.recycle()
        for (y in 0 until nh) {
            val rowOff = y * nw
            for (x in 0 until nw) {
                val p = px[rowOff + x]
                val i = y * s + x
                chw[i] = (p shr 16 and 0xFF) / 255f
                chw[area + i] = (p shr 8 and 0xFF) / 255f
                chw[2 * area + i] = (p and 0xFF) / 255f
            }
        }
        return chw to r
    }

    /** RKNN 姿态模型懒加载 */
    private fun ensurePoseRknn(): RknnEngine? {
        rknnPose?.let { return it }
        return try {
            val b = appCtx.assets.open("yolov8n_pose_416_rk3568_fp16.rknn").readBytes()
            val e = RknnEngine(b)
            if (e.available) {
                rknnPose = e
                poseReady = true
                android.util.Log.i("SR71AI", "RKNN NPU 就绪（姿态模型）")
                e
            } else {
                e.release()
                null
            }
        } catch (t: Throwable) {
            android.util.Log.w("SR71AI", "RKNN 姿态模型不可用：${t.message}")
            null
        }
    }

    /** 姿态估计：返回每个人的骨骼关键点（视频像素坐标）。非线程安全，已内置同步。 */
    @Synchronized
    fun detectPose(src: Bitmap, confThr: Float): List<PosePerson> {
        if (closed) return emptyList()
        val rk = ensurePoseRknn()
        if (rk != null) return detectPoseRknn(rk, src, confThr)
        val sess = ensurePose() ?: return emptyList()
        val s = imgSize
        val vw = src.width.toFloat()
        val vh = src.height.toFloat()
        val (chw, r) = letterbox(src, s)
        val t0 = SystemClock.elapsedRealtime()
        val persons = mutableListOf<PosePerson>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(chw),
            longArrayOf(1, 3, s.toLong(), s.toLong())).use { tensor ->
            sess.run(mapOf(poseInputName to tensor)).use { result ->
                val out = result[0] as OnnxTensor
                val shape = out.info.shape          // [1,56,N]
                val fb = out.floatBuffer
                val chFirst = shape[1] == 56L
                val n = (if (chFirst) shape[2] else shape[1]).toInt()
                fun at(c: Int, i: Int): Float =
                    fb.get(if (chFirst) c * n + i else i * 56 + c)
                // 候选（与过滤后行同序保存，避免 NMS 索引错位）
                data class Cand(val cx: Float, val cy: Float, val bw: Float,
                                val bh: Float, val conf: Float, val idx: Int)
                val cands = mutableListOf<Cand>()
                for (i in 0 until n) {
                    val cf = at(4, i)
                    if (cf < confThr) continue
                    cands.add(Cand(at(0, i) / r, at(1, i) / r,
                                   at(2, i) / r, at(3, i) / r, cf, i))
                }
                // NMS
                cands.sortByDescending { it.conf }
                val removed = BooleanArray(cands.size)
                var kept = 0
                for (i in cands.indices) {
                    if (removed[i]) continue
                    val a = cands[i]
                    kept++
                    if (kept > 5) break
                    val kpts = FloatArray(51)
                    for (k in 0 until 17) {
                        kpts[k * 3] = at(5 + k * 3, a.idx) / r
                        kpts[k * 3 + 1] = at(6 + k * 3, a.idx) / r
                        kpts[k * 3 + 2] = at(7 + k * 3, a.idx)
                    }
                    persons.add(PosePerson(
                        x1 = (a.cx - a.bw / 2).coerceIn(0f, vw),
                        y1 = (a.cy - a.bh / 2).coerceIn(0f, vh),
                        x2 = (a.cx + a.bw / 2).coerceIn(0f, vw),
                        y2 = (a.cy + a.bh / 2).coerceIn(0f, vh),
                        conf = a.conf, kpts = kpts))
                    for (j in i + 1 until cands.size) {
                        if (removed[j]) continue
                        val b = cands[j]
                        val ix1 = maxOf(a.cx - a.bw / 2, b.cx - b.bw / 2)
                        val iy1 = maxOf(a.cy - a.bh / 2, b.cy - b.bh / 2)
                        val ix2 = minOf(a.cx + a.bw / 2, b.cx + b.bw / 2)
                        val iy2 = minOf(a.cy + a.bh / 2, b.cy + b.bh / 2)
                        val iw = ix2 - ix1; val ih = iy2 - iy1
                        if (iw > 0 && ih > 0) {
                            val inter = iw * ih
                            if (inter / (a.bw * a.bh + b.bw * b.bh - inter) > 0.45f)
                                removed[j] = true
                        }
                    }
                }
            }
        }
        android.util.Log.i("SR71AI",
            "pose 耗时 ${SystemClock.elapsedRealtime() - t0}ms，人数 ${persons.size}")
        return persons
    }

    /** RKNN NPU 姿态路径：输出 [1,56,N] 与 ONNX 相同 */
    private fun detectPoseRknn(rk: RknnEngine, src: Bitmap,
                               confThr: Float): List<PosePerson> {
        val t0 = SystemClock.elapsedRealtime()
        val vw = src.width.toFloat()
        val vh = src.height.toFloat()
        val res = rk.run(src, 56, 3549) ?: return emptyList()
        val (fb, got, r) = res
        val n = 3549
        if (got < 56 * n) {
            android.util.Log.e("SR71AI", "RKNN pose 输出长度异常：$got")
            return emptyList()
        }
        fun at(c: Int, i: Int) = fb[c * n + i]
        data class Cand(val cx: Float, val cy: Float, val bw: Float,
                        val bh: Float, val conf: Float, val idx: Int)
        val cands = mutableListOf<Cand>()
        for (i in 0 until n) {
            val cf = at(4, i)
            if (cf < confThr) continue
            cands.add(Cand(at(0, i) / r, at(1, i) / r,
                           at(2, i) / r, at(3, i) / r, cf, i))
        }
        cands.sortByDescending { it.conf }
        val removed = BooleanArray(cands.size)
        val persons = mutableListOf<PosePerson>()
        var kept = 0
        for (i in cands.indices) {
            if (removed[i]) continue
            val a = cands[i]
            kept++
            if (kept > 5) break
            val kpts = FloatArray(51)
            for (k in 0 until 17) {
                kpts[k * 3] = at(5 + k * 3, a.idx) / r
                kpts[k * 3 + 1] = at(6 + k * 3, a.idx) / r
                kpts[k * 3 + 2] = at(7 + k * 3, a.idx)
            }
            persons.add(PosePerson(
                x1 = (a.cx - a.bw / 2).coerceIn(0f, vw),
                y1 = (a.cy - a.bh / 2).coerceIn(0f, vh),
                x2 = (a.cx + a.bw / 2).coerceIn(0f, vw),
                y2 = (a.cy + a.bh / 2).coerceIn(0f, vh),
                conf = a.conf, kpts = kpts))
            for (j in i + 1 until cands.size) {
                if (removed[j]) continue
                val b = cands[j]
                val ix1 = maxOf(a.cx - a.bw / 2, b.cx - b.bw / 2)
                val iy1 = maxOf(a.cy - a.bh / 2, b.cy - b.bh / 2)
                val ix2 = minOf(a.cx + a.bw / 2, b.cx + b.bw / 2)
                val iy2 = minOf(a.cy + a.bh / 2, b.cy + b.bh / 2)
                val iw = ix2 - ix1; val ih = iy2 - iy1
                if (iw > 0 && ih > 0) {
                    val inter = iw * ih
                    if (inter / (a.bw * a.bh + b.bw * b.bh - inter) > 0.45f)
                        removed[j] = true
                }
            }
        }
        android.util.Log.i("SR71AI",
            "RKNN pose 耗时 ${SystemClock.elapsedRealtime() - t0}ms，人数 ${persons.size}")
        return persons
    }

    /** 检测一帧（视频原始分辨率位图），返回视频像素坐标的检测框。非线程安全，已内置同步。 */
    @Synchronized
    fun detect(src: Bitmap, confThr: Float): List<AiDet> {
        if (closed) return emptyList()
        val rk = rknn
        if (rk != null) return detectRknn(rk, src, confThr)
        val sess = session ?: return emptyList()
        val s = imgSize
        val vw = src.width.toFloat()
        val vh = src.height.toFloat()
        val bmp = Bitmap.createScaledBitmap(src, s, s, true)
        val px = IntArray(s * s)
        bmp.getPixels(px, 0, s, 0, 0, s, s)
        if (bmp !== src) bmp.recycle()
        val chw = FloatArray(3 * s * s)
        val area = s * s
        for (i in 0 until area) {
            val p = px[i]
            chw[i] = (p shr 16 and 0xFF) / 255f
            chw[area + i] = (p shr 8 and 0xFF) / 255f
            chw[2 * area + i] = (p and 0xFF) / 255f
        }
        val t0 = SystemClock.elapsedRealtime()
        val dets = mutableListOf<AiDet>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(chw),
            longArrayOf(1, 3, s.toLong(), s.toLong())).use { tensor ->
            sess.run(mapOf(inputName to tensor)).use { result ->
                val out = result[0] as OnnxTensor
                val shape = out.info.shape            // [1,84,N] 或 [1,N,84]
                if (!loggedShape) {
                    loggedShape = true
                    android.util.Log.i("SR71AI", "输出形状=${shape.contentToString()}")
                }
                val fb = out.floatBuffer
                val chFirst = shape[1] == 84L
                val n = (if (chFirst) shape[2] else shape[1]).toInt()
                fun at(c: Int, i: Int): Float =
                    fb.get(if (chFirst) c * n + i else i * 84 + c)
                for (i in 0 until n) {
                    var bestC = -1
                    var bestV = 0f
                    for (c in 0 until 80) {
                        val v = at(4 + c, i)
                        if (v > bestV) { bestV = v; bestC = c }
                    }
                    if (bestC < 0 || bestV < confThr) continue
                    val cx = at(0, i) * vw / s
                    val cy = at(1, i) * vh / s
                    val bw = at(2, i) * vw / s
                    val bh = at(3, i) * vh / s
                    dets.add(AiDet(
                        cls = bestC, cat = AiNames.categorize(bestC),
                        name = AiNames.COCO[bestC], conf = bestV,
                        x1 = (cx - bw / 2).coerceIn(0f, vw),
                        y1 = (cy - bh / 2).coerceIn(0f, vh),
                        x2 = (cx + bw / 2).coerceIn(0f, vw),
                        y2 = (cy + bh / 2).coerceIn(0f, vh)))
                }
            }
        }
        lastMs = SystemClock.elapsedRealtime() - t0
        if (dbgN < 10) {
            dbgN++
            android.util.Log.i("SR71AI", "detect #$dbgN 耗时 ${lastMs}ms，原始候选 ${dets.size}")
        }
        return nms(dets, 0.45f)
    }

    /** RKNN NPU 检测路径：letterbox + uint8 NHWC，输出布局 [1,84,N] 与 ONNX 相同 */
    private fun detectRknn(rk: RknnEngine, src: Bitmap, confThr: Float): List<AiDet> {
        val t0 = SystemClock.elapsedRealtime()
        val vw = src.width.toFloat()
        val vh = src.height.toFloat()
        val res = rk.run(src, 84, 3549) ?: return emptyList()
        val (fb, got, r) = res
        val n = 3549
        if (got < 84 * n) {
            android.util.Log.e("SR71AI", "RKNN 输出长度异常：$got")
            return emptyList()
        }
        val dets = mutableListOf<AiDet>()
        for (i in 0 until n) {
            var bestC = -1
            var bestV = 0f
            val base = i
            for (c in 0 until 80) {
                val v = fb[(4 + c) * n + base]
                if (v > bestV) { bestV = v; bestC = c }
            }
            if (bestC < 0 || bestV < confThr) continue
            val cx = fb[0 * n + base] / r
            val cy = fb[1 * n + base] / r
            val bw = fb[2 * n + base] / r
            val bh = fb[3 * n + base] / r
            dets.add(AiDet(
                cls = bestC, cat = AiNames.categorize(bestC),
                name = AiNames.COCO[bestC], conf = bestV,
                x1 = (cx - bw / 2).coerceIn(0f, vw),
                y1 = (cy - bh / 2).coerceIn(0f, vh),
                x2 = (cx + bw / 2).coerceIn(0f, vw),
                y2 = (cy + bh / 2).coerceIn(0f, vh)))
        }
        lastMs = SystemClock.elapsedRealtime() - t0
        if (dbgN < 10) {
            dbgN++
            android.util.Log.i("SR71AI",
                "RKNN detect #$dbgN 耗时 ${lastMs}ms，原始候选 ${dets.size}")
        }
        return nms(dets, 0.45f)
    }

    private fun iou(a: AiDet, b: AiDet): Float {
        val ix1 = maxOf(a.x1, b.x1); val iy1 = maxOf(a.y1, b.y1)
        val ix2 = minOf(a.x2, b.x2); val iy2 = minOf(a.y2, b.y2)
        val iw = ix2 - ix1; val ih = iy2 - iy1
        if (iw <= 0 || ih <= 0) return 0f
        val inter = iw * ih
        val areaA = (a.x2 - a.x1) * (a.y2 - a.y1)
        val areaB = (b.x2 - b.x1) * (b.y2 - b.y1)
        return inter / (areaA + areaB - inter)
    }

    private fun nms(src: MutableList<AiDet>, thr: Float): List<AiDet> {
        src.sortByDescending { it.conf }
        val out = mutableListOf<AiDet>()
        val removed = BooleanArray(src.size)
        for (i in src.indices) {
            if (removed[i]) continue
            out.add(src[i])
            if (out.size >= 30) break
            for (j in i + 1 until src.size) {
                if (!removed[j] && iou(src[i], src[j]) > thr) removed[j] = true
            }
        }
        return out
    }
}
