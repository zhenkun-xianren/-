#include <jni.h>

#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdint.h>
#include <string.h>
#include <termios.h>
#include <unistd.h>

static speed_t baud_constant(jint baud) {
    switch (baud) {
        case 9600: return B9600;
        case 19200: return B19200;
        default: return 0;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SerialPort_nativeOpen(JNIEnv *env, jobject, jstring device, jint baud) {
    speed_t speed = baud_constant(baud);
    if (!speed) return -EINVAL;

    const char *path = env->GetStringUTFChars(device, nullptr);
    int fd = open(path, O_RDWR | O_NOCTTY | O_NONBLOCK);
    env->ReleaseStringUTFChars(device, path);
    if (fd < 0) return -errno;
    fcntl(fd, F_SETFL, 0);

    struct termios tio;
    if (tcgetattr(fd, &tio) != 0) {
        int e = errno; close(fd); return -e;
    }
    cfmakeraw(&tio);
    tio.c_cflag &= ~(CSIZE | CSTOPB | PARODD);
    tio.c_cflag |= CS8 | PARENB | CLOCAL | CREAD;  // 8 data, even parity, 1 stop
#ifdef CRTSCTS
    tio.c_cflag &= ~CRTSCTS;
#endif
    tio.c_cc[VMIN] = 0;
    tio.c_cc[VTIME] = 0;
    cfsetispeed(&tio, speed);
    cfsetospeed(&tio, speed);
    if (tcsetattr(fd, TCSANOW, &tio) != 0) {
        int e = errno; close(fd); return -e;
    }
    tcflush(fd, TCIOFLUSH);
    return fd;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SerialPort_nativeRead(JNIEnv *env, jobject, jint fd,
                                          jbyteArray data, jint timeoutMs) {
    jsize size = env->GetArrayLength(data);
    if (size <= 0) return 0;
    struct pollfd pfd{};
    pfd.fd = fd;
    pfd.events = POLLIN;
    int pr = poll(&pfd, 1, timeoutMs);
    if (pr == 0) return 0;
    if (pr < 0) return -errno;
    jbyte *buf = env->GetByteArrayElements(data, nullptr);
    ssize_t n = read(fd, buf, (size_t) size);
    int e = errno;
    env->ReleaseByteArrayElements(data, buf, 0);
    return n >= 0 ? (jint) n : -e;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SerialPort_nativeWrite(JNIEnv *env, jobject, jint fd, jbyteArray data) {
    jsize size = env->GetArrayLength(data);
    jbyte *buf = env->GetByteArrayElements(data, nullptr);
    jsize done = 0;
    int result = 0;
    while (done < size) {
        ssize_t n = write(fd, buf + done, (size_t) (size - done));
        if (n > 0) { done += n; continue; }
        if (n < 0 && errno == EINTR) continue;
        result = n < 0 ? -errno : -EIO;
        break;
    }
    if (result == 0 && tcdrain(fd) != 0) result = -errno;
    env->ReleaseByteArrayElements(data, buf, JNI_ABORT);
    return result == 0 ? done : result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SerialPort_nativeFlushInput(JNIEnv *, jobject, jint fd) {
    return tcflush(fd, TCIFLUSH) == 0 ? 0 : -errno;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_radar_driver_SerialPort_nativeClose(JNIEnv *, jobject, jint fd) {
    return close(fd) == 0 ? 0 : -errno;
}
