#include <jni.h>

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <unistd.h>
#include <fcntl.h>
#include <errno.h>
#include <sys/time.h>
#include <net/if.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <linux/can.h>
#include <linux/can/raw.h>

extern "C"
JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SocketCan_socketcanOpen(JNIEnv *env, jobject thiz, jstring canx) {
    int fd;
    struct ifreq ifr;
    struct sockaddr_can addr;

    /* 创建 SocketCAN 套接字 */
    if ((fd = socket(PF_CAN, SOCK_RAW, CAN_RAW)) < 0) {
        return -1;
    }

    const char *str = env->GetStringUTFChars(canx, nullptr);
    memset(&ifr, 0, sizeof(ifr));
    strncpy(ifr.ifr_name, str, IFNAMSIZ - 1);
    env->ReleaseStringUTFChars(canx, str);

    if (ioctl(fd, SIOCGIFINDEX, &ifr) < 0) {
        close(fd);
        return -2;   // 网口不存在（多半是没执行 ip link set up can0）
    }

    /* 接收超时 1s：让接收线程可以定期检查退出标志 */
    struct timeval tv;
    tv.tv_sec = 1;
    tv.tv_usec = 0;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    memset(&addr, 0, sizeof(addr));
    addr.can_family = AF_CAN;
    addr.can_ifindex = ifr.ifr_ifindex;

    if (bind(fd, (struct sockaddr *) &addr, sizeof(addr)) < 0) {
        close(fd);
        return -3;
    }
    return fd;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SocketCan_socketcanClose(JNIEnv *env, jobject thiz, jint fd) {
    return close(fd);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SocketCan_socketcanWrite(JNIEnv *env, jobject thiz, jint fd,
                                             jlong canid, jlong eff, jlong rtr,
                                             jint len, jbyteArray data) {
    struct can_frame frame;
    memset(&frame, 0, sizeof(frame));
    if (eff) frame.can_id |= CAN_EFF_FLAG;
    if (rtr) frame.can_id |= CAN_RTR_FLAG;
    frame.can_id |= (canid_t) (canid & 0x1FFFFFFF);
    frame.can_dlc = len > 8 ? 8 : len;

    jbyte *pdata = env->GetByteArrayElements(data, nullptr);
    for (int i = 0; i < frame.can_dlc; i++) {
        frame.data[i] = (uint8_t) pdata[i];
    }
    env->ReleaseByteArrayElements(data, pdata, JNI_ABORT);

    int ret = write(fd, &frame, sizeof(struct can_frame));
    return ret;
}

extern "C"
JNIEXPORT jlongArray JNICALL
Java_com_sr71_radar_driver_SocketCan_socketcanRead(JNIEnv *env, jobject thiz, jint fd) {
    struct can_frame frame;
    int nbytes = read(fd, &frame, sizeof(struct can_frame));
    if (nbytes <= 0) {
        /* 超时或出错：返回空数组，由 Java 层决定继续等待还是退出 */
        return env->NewLongArray(0);
    }

    jlongArray ret = env->NewLongArray(12);
    int64_t out[12];
    memset(out, 0, sizeof(out));
    out[0] = frame.can_id & CAN_EFF_MASK;
    out[1] = (frame.can_id & CAN_EFF_FLAG) ? 1 : 0;
    out[2] = (frame.can_id & CAN_RTR_FLAG) ? 1 : 0;
    out[3] = frame.can_dlc;
    for (int i = 0; i < frame.can_dlc && i < 8; i++) {
        out[i + 4] = frame.data[i];
    }
    env->SetLongArrayRegion(ret, 0, 12, out);
    return ret;
}
