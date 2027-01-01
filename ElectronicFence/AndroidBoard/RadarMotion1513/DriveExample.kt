package com.sr71.observer

import com.sr71.radar.Sr71Protocol as P
import kotlin.math.*

/** Synthetic returns only. Integrate a constant body twist, transform world landmarks
 * to four different mounts, then quantise exactly like the incoming CAN protocol. */
internal enum class DriveExample(val caption:String, val speed:Double,val yaw:Double) {
    FORWARD("前进",0.9,0.0), REVERSE("倒车",-0.9,0.0),
    TURN_LEFT("左转",0.65,-0.19), TURN_RIGHT("右转",0.65,0.19);

    fun render(engine:Engine,index:Int,now:Long) {
        require(engine.source=="demo")
        val n=index%44
        for(sid in 1..4) {
            val rows=if(n<42) targets(sid,(n-21)*0.1) else emptyList()
            val h=ByteArray(8)
            h[0]=rows.size.toByte()
            P.insertSignal(h,16,16,(index and 65535).toLong())
            engine.accept(P.msgId(P.MSG_OBJ_STATUS,sid),h,now)
            for(row in rows) engine.accept(P.msgId(P.MSG_OBJ_GENERAL,sid),row,now)
        }
    }

    fun targets(sid:Int,t:Double,walk:Boolean=true,reverseMount:Boolean=false):List<ByteArray> {
        val angle=yaw*t
        val c=cos(angle)
        val s=sin(angle)
        val origin=if(yaw==0.0) Vec(speed*t,0.0) else Vec(speed*s/yaw,speed*(1-c)/yaw)
        val mount=when(sid) {
            1 -> Vec(1.25,0.1)
            2 -> Vec(-1.0,-0.15)
            3 -> Vec(-0.35,-0.8)
            else -> Vec(-0.35,0.8)
        }
        val axis=when(sid) { 1->0.0; 2->PI; 3->-PI/2; else->PI/2 } +
            if(reverseMount) PI else 0.0
        fun rotate(p:Vec,a:Double)=Vec(p.f*cos(a)-p.r*sin(a),p.f*sin(a)+p.r*cos(a))
        val landmarks=listOf(Vec(3.9,-1.7),Vec(4.8,1.6),Vec(7.5,-2.6),
            Vec(7.8,2.7),Vec(9.7,0.1),Vec(6.1,-0.3))
        val rows=mutableListOf<ByteArray>()
        for((i,point) in landmarks.withIndex()) {
            val moving=walk && i==landmarks.lastIndex
            val travel=if(moving) Vec(0.0,1.1) else Vec(0.0,0.0)
            val world=mount+rotate(point+Vec(travel.f*t,travel.r*t),axis)
            val body=rotate(world-origin,-angle)
            val local=rotate(body-mount,-axis)
            if(local.f<=0.3 || abs(local.r)>local.f*1.73) continue
            val relative=rotate(travel,axis-angle)-Vec(speed,0.0)-Vec(-yaw*body.r,yaw*body.f)
            val v=rotate(relative,-axis)
            rows.add(ByteArray(8).also { p ->
                p[0]=(i+1).toByte()
                P.insertSignal(p,19,13,5000L+(local.f*10).roundToInt())
                P.insertSignal(p,24,11,1024L+(local.r*10).roundToInt())
                P.insertSignal(p,46,10,512L+(v.f*4).roundToInt())
                P.insertSignal(p,53,9,256L+(v.r*4).roundToInt())
                P.insertSignal(p,48,3,if(v.norm>0.3) 3L else 0L)
                P.insertSignal(p,56,8,if(moving) 140L else 166L)
            })
        }
        return rows
    }
}
