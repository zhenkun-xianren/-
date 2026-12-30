#include <jni.h>
#include <unistd.h>
#include <cerrno>
#include <cstring>
#include <net/if.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <linux/can.h>
#include <linux/can/raw.h>
#include <poll.h>

// The OS owns link configuration. Receive only the eight standard object identifiers.
extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_observer_CanReader_openPort(JNIEnv*, jobject, jint index) {
    if(index != 0 && index != 1) return -EINVAL;
    int fd = socket(PF_CAN, SOCK_RAW|SOCK_CLOEXEC|SOCK_NONBLOCK, CAN_RAW);
    if(fd < 0) return -errno;
    auto fail = [fd](){int err=errno; close(fd); return -err;};
    ifreq req{};
    strcpy(req.ifr_name,index==0 ? "can0" : "can1");
    if(ioctl(fd,SIOCGIFFLAGS,&req)<0) return fail();
    if(!(req.ifr_flags & IFF_UP)){close(fd);return -ENETDOWN;}
    if(ioctl(fd,SIOCGIFINDEX,&req)<0) return fail();
    can_filter filters[8]{};
    for(int i=0;i<8;i++){
        filters[i].can_id=0x61A+(i/2)*0x10+(i%2);
        filters[i].can_mask=CAN_SFF_MASK|CAN_EFF_FLAG|CAN_RTR_FLAG;
    }
    if(setsockopt(fd,SOL_CAN_RAW,CAN_RAW_FILTER,filters,sizeof(filters))<0) return fail();
    sockaddr_can a{}; a.can_family=AF_CAN; a.can_ifindex=req.ifr_ifindex;
    if(bind(fd,reinterpret_cast<sockaddr*>(&a),sizeof(a))<0) return fail();
    return fd;
}
extern "C" JNIEXPORT jint JNICALL
Java_com_sr71_observer_CanReader_nextFrame(JNIEnv* env,jobject,jint fd,jbyteArray buffer) {
    if(env->GetArrayLength(buffer)!=8) return -EINVAL;
    pollfd p{fd,POLLIN,0};
    int r=poll(&p,1,180);
    if(r<0) return errno==EINTR ? 0 : -errno;
    if(!r) return 0;
    if(!(p.revents&POLLIN)) return -ENETDOWN;
    can_frame f{};
    ssize_t n=read(fd,&f,sizeof(f));
    if(n<0) return (errno==EAGAIN || errno==EINTR) ? 0 : -errno;
    if(n!=sizeof(f)||f.can_dlc!=8||(f.can_id & ~CAN_SFF_MASK)) return 0;
    env->SetByteArrayRegion(buffer,0,8,reinterpret_cast<jbyte*>(f.data));
    return f.can_id;
}
extern "C" JNIEXPORT void JNICALL
Java_com_sr71_observer_CanReader_closePort(JNIEnv*,jobject,jint fd) { close(fd); }
