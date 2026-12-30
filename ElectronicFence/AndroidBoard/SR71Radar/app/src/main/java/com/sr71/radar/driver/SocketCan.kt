package com.sr71.radar.driver

/**
 * SocketCAN JNI 接口（Linux 内核 PF_CAN 原生接口）。
 * RK3568 平板的 CAN 口为原生 SocketCAN 设备 can0。
 *
 * 使用前需先配置并启用网口（需要 root）：
 *   ip link set can0 type can bitrate 500000
 *   ip link set up can0
 */
class SocketCan {

    companion object {
        init {
            System.loadLibrary("sr71_socketcan")
        }
    }

    /** 打开 CAN 设备（如 "can0"），返回 fd；失败返回负数 */
    external fun socketcanOpen(canx: String): Int

    /** 关闭，返回 0 为成功 */
    external fun socketcanClose(fd: Int): Int

    /**
     * 发送一帧。
     * canid: 帧 ID（标准帧低 11 位）；eff: 0 标准帧 1 扩展帧；rtr: 远程帧标志
     * 返回写入字节数，失败返回负数
     */
    external fun socketcanWrite(fd: Int, canid: Long, eff: Long, rtr: Long,
                                len: Int, data: ByteArray): Int

    /**
     * 接收一帧（带 1s 超时，超时返回空数组，便于线程退出）。
     * 返回 long[12]：0:id  1:eff  2:rtr  3:len  4~11:data
     */
    external fun socketcanRead(fd: Int): LongArray
}
