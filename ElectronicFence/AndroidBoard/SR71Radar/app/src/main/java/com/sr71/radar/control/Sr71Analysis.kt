package com.sr71.radar.control

import com.sr71.radar.protocol.Sr71Protocol

import java.util.ArrayDeque
import kotlin.math.hypot

/**
 * SR71 应用层分析模块（与 Win 端 analysis.py 逻辑一致）
 * =====================================================
 * 路线1：行为模式推断——按目标 ID 维护 2 秒轨迹历史，
 *        用瞬时合速度 + 轨迹位移速度打行为标签
 * 路线2：点簇大小估计——相邻目标点并查集聚类成簇，
 *        簇横向跨度即物体近似宽度
 *
 * 判断依据（SR71 固件不提供物体分类，以下为应用层启发式规则）：
 * - 合速度 < 0.3 m/s        → 固定物
 * - 0.3 ~ 2.0 m/s           → 疑似人（步行速度范围）
 * - > 2.0 m/s               → 疑似车（超出步行速度）
 * - 簇宽：人 < 1m，汽车 1.7~2m，卡车/墙 > 2.5m
 */
object Sr71Analysis {

    // ---- 阈值（与 Win 端一致，可调） ----
    const val SPEED_STATIC = 0.3       // m/s 以下视为固定物
    const val SPEED_PERSON_MAX = 2.0   // m/s 步行上限
    const val CLUSTER_GAP = 1.2        // m，点间距小于此值归为一簇
    const val HISTORY_LEN = 100        // 每目标历史帧数（40ms/帧 → 4s，用于轨迹拖尾）
    const val CLASSIFY_WINDOW_MS = 1000L // 行为分类只用最近 1 秒轨迹位移复核
    const val TRAIL_JUMP_GATE = 1.0    // m，相邻帧跳变超过此值视为 ID 复用/野值
    const val SPEED_DISP_MIN = 0.5     // m/s，雷达判静止目标靠轨迹复核的从严门槛
    const val LOST_TIMEOUT_MS = 3000L  // 目标消失超时

    const val LABEL_STATIC = "固定物"
    const val LABEL_PERSON = "疑似人"
    const val LABEL_CAR = "疑似车"
    const val LABEL_UNKNOWN = "目标"

    data class TrackPoint(
        val tMs: Long,
        val distLong: Double, val distLat: Double,
        val vrelLong: Double, val vrelLat: Double
    )

    class TargetTracker {
        private val history = HashMap<Int, ArrayDeque<TrackPoint>>()
        private val lastSeen = HashMap<Int, Long>()

        /** 传入一个测量周期的目标列表，返回 {objId: (标签, 合速度)} */
        fun update(targets: List<Sr71Protocol.RadarTarget>,
                   nowMs: Long = System.currentTimeMillis()
        ): Map<Int, Pair<String, Double>> {
            val result = HashMap<Int, Pair<String, Double>>()
            for (t in targets) {
                val h = history.getOrPut(t.objId) { ArrayDeque() }
                h.addLast(TrackPoint(tMs = nowMs, distLong = t.distLong,
                                     distLat = t.distLat, vrelLong = t.vrelLong,
                                     vrelLat = t.vrelLat))
                while (h.size > HISTORY_LEN) h.removeFirst()
                lastSeen[t.objId] = nowMs
                result[t.objId] = classify(t.objId, t) to speed(t)
            }
            // 清理超时未出现的目标
            val dead = lastSeen.filterValues { nowMs - it > LOST_TIMEOUT_MS }.keys
            for (oid in dead) {
                history.remove(oid)
                lastSeen.remove(oid)
            }
            return result
        }

        private fun speed(t: Sr71Protocol.RadarTarget): Double =
            hypot(t.vrelLong, t.vrelLat)

        private fun classify(oid: Int, t: Sr71Protocol.RadarTarget): String {
            val spd = speed(t)
            if (spd >= SPEED_PERSON_MAX) return LABEL_CAR
            if (spd >= SPEED_STATIC) return LABEL_PERSON

            // 瞬时速度低。雷达自己的 DynProp 说在动（靠近/远离/横穿）→ 信任雷达
            if (t.dynProp != 0) return LABEL_PERSON

            // 雷达也说静止：最近 1 秒轨迹位移复核，加"跳变门"——
            // 相邻帧位移 > 1m 视为 ID 复用/测量跳变，该窗口作废
            val h = history[oid]
            if (h != null && h.size >= 10) {
                val tEnd = h.last().tMs
                val pts = h.filter { it.tMs >= tEnd - CLASSIFY_WINDOW_MS }
                if (pts.size >= 10) {
                    val jump = pts.zipWithNext().any { (a, b) ->
                        hypot(b.distLong - a.distLong, b.distLat - a.distLat) >
                            TRAIL_JUMP_GATE
                    }
                    if (!jump) {
                        val dtSec = (pts.last().tMs - pts.first().tMs) / 1000.0
                        if (dtSec > 0.5) {
                            val disp = hypot(
                                pts.last().distLong - pts.first().distLong,
                                pts.last().distLat - pts.first().distLat) / dtSec
                            if (disp >= SPEED_PERSON_MAX) return LABEL_CAR
                            if (disp >= SPEED_DISP_MIN) return LABEL_PERSON
                        }
                    }
                }
            }
            return LABEL_STATIC
        }

        /**
         * 返回 {objId: [段, ...]}，每段是 [(distLong, distLat), ...]。
         * 相邻帧跳变超过 jump 米（ID 复用/丢失重捕获）时断开重画。
         */
        fun getTrails(jump: Double = 2.0): Map<Int, List<List<Pair<Double, Double>>>> {
            val trails = HashMap<Int, List<List<Pair<Double, Double>>>>()
            for ((oid, h) in history) {
                val segs = mutableListOf<List<Pair<Double, Double>>>()
                val cur = mutableListOf<Pair<Double, Double>>()
                var prev: Pair<Double, Double>? = null
                for (p in h) {
                    val pt = p.distLong to p.distLat
                    val pv = prev
                    if (pv != null &&
                        hypot(pt.first - pv.first, pt.second - pv.second) > jump) {
                        if (cur.size >= 2) segs.add(cur.toList())
                        cur.clear()
                    }
                    cur.add(pt)
                    prev = pt
                }
                if (cur.size >= 2) segs.add(cur.toList())
                trails[oid] = segs
            }
            return trails
        }
    }

    class Cluster(val points: List<Sr71Protocol.RadarTarget>) {
        val width: Double
        val depth: Double
        val cxLong: Double
        val cxLat: Double

        init {
            val lats = points.map { it.distLat }
            val longs = points.map { it.distLong }
            if (points.size > 1) {
                width = (lats.max() - lats.min())
                depth = (longs.max() - longs.min())
            } else {
                // 单点目标给一个默认人体尺寸
                width = 0.5
                depth = 0.5
            }
            cxLong = longs.average()
            cxLat = lats.average()
        }
    }

    /** 简单并查集聚类：两点距离 < gap 归为同一物体，按簇中心距离由近及远排序 */
    fun clusterTargets(targets: List<Sr71Protocol.RadarTarget>,
                       gap: Double = CLUSTER_GAP): List<Cluster> {
        val n = targets.size
        val parent = IntArray(n) { it }

        fun find(i0: Int): Int {
            var i = i0
            while (parent[i] != i) {
                parent[i] = parent[parent[i]]
                i = parent[i]
            }
            return i
        }

        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val d = hypot(targets[i].distLong - targets[j].distLong,
                              targets[i].distLat - targets[j].distLat)
                if (d < gap) {
                    parent[find(i)] = find(j)
                }
            }
        }

        val groups = HashMap<Int, MutableList<Sr71Protocol.RadarTarget>>()
        for (i in 0 until n) {
            groups.getOrPut(find(i)) { mutableListOf() }.add(targets[i])
        }
        return groups.values.map { Cluster(it) }
            .sortedBy { hypot(it.cxLong, it.cxLat) }
    }

    /** 根据簇宽给出物体尺寸描述 */
    fun clusterSizeText(c: Cluster): String {
        val w = maxOf(c.width, 0.3)
        return when {
            w < 1.0 -> "约%.1fm宽（人体量级）".format(w)
            w < 2.5 -> "约%.1fm宽（汽车量级）".format(w)
            else -> "约%.1fm宽（大型物体/墙面）".format(w)
        }
    }
}
