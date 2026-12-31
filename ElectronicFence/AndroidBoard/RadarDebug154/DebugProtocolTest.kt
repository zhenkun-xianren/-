package com.sr71.radar

import com.sr71.mobile.FrameReader
import java.io.DataInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

class DebugProtocolTest {
    private val loop=InetAddress.getByName("127.0.0.1") as Inet4Address
    private val time=AtomicLong(6000)
    private fun waitUntil(check:()->Boolean){
        repeat(250){ if(check())return; Thread.sleep(20) }
        fail("LAN session did not reach expected state")
    }
    private fun open():RadarDebugLink {
        val service=RadarDebugLink({loop},time::get,0)
        service.start()
        waitUntil { service.phase==DebugPhase.WAITING }
        return service
    }
    private fun socket(link:RadarDebugLink)=Socket(loop,link.localPort).apply { soTimeout=1800 }
    private fun read(socket:Socket,link:RadarDebugLink):Pair<FrameReader,DataInputStream>{
        val input=DataInputStream(socket.getInputStream())
        val reader=FrameReader()
        assertTrue(reader.login(input,socket.getOutputStream(),link.code))
        return reader to input
    }
    @Test fun actualMobileLoginWrongCodeReconnectAndStop() {
        open().use { link ->
            assertTrue(link.code.matches(Regex("[0-9]{8}")))
            socket(link).use { s ->
                assertFalse(FrameReader().login(DataInputStream(s.getInputStream()),s.getOutputStream(),"00000000"))
            }
            socket(link).use { s ->
                val (reader,input)=read(s,link)
                val blank=reader.read(input,time.get())
                assertFalse(blank.demo)
                assertTrue(blank.points.isEmpty() && blank.online.isEmpty())
                assertEquals(DebugPhase.CONNECTED,link.phase)
            }
            waitUntil { link.phase==DebugPhase.WAITING }
            socket(link).use { s ->
                val (reader,input)=read(s,link)
                reader.read(input,time.get())
                link.close()
                assertEquals(DebugPhase.CLOSED,link.phase)
                assertTrue(link.code.isEmpty())
                assertTrue(runCatching { repeat(10){ reader.read(input,time.get()) } }.isFailure)
            }
        }
    }
    @Test fun phoneReceivesFourDirectionsEmptyLostAndRestored() {
        open().use { link ->
            val data=byteArrayOf(2,0x9D.toByte(),0x34,0x1D,0x47,0xA0.toByte(),0,0x80.toByte())
            for (id in 1..4) {
                val header=ByteArray(8).apply{this[0]=1;this[2]=1}
                link.frames.receive(id,true,header,time.get())
                link.frames.receive(id,false,data,time.get())
            }
            socket(link).use { s ->
                val (reader,input)=read(s,link)
                fun next()=reader.read(input,time.get())
                val live=next()
                assertFalse(live.demo)
                assertEquals(listOf(1,2,3,4),live.online)
                assertEquals(live.online,live.points.map{it.sensor})
                for (point in live.points) {
                    assertEquals(2,point.id)
                    assertEquals(3.0,point.y,0.0001)
                    assertEquals(2.9,point.x,0.0001)
                }
                link.frames.receive(2,true,ByteArray(8).apply{this[2]=2},time.get())
                link.frames.reset(4)
                val reduced=generateSequence {next()}.take(6).first { it.online.size==3 }
                assertEquals(listOf(1,2,3),reduced.online)
                assertEquals(listOf(1,3),reduced.points.map{it.sensor})
                time.addAndGet(1201)
                val stale=generateSequence{next()}.take(6).first{it.online.isEmpty()}
                assertTrue(stale.points.isEmpty())
                link.frames.receive(3,true,ByteArray(8).apply{this[2]=3},time.get())
                assertEquals(listOf(3),generateSequence{next()}.take(6).first{it.online.isNotEmpty()}.online)
            }
        }
    }
    @Test fun stopsOnLostAddressAndNoListeningWithoutAPrivateAddress() {
        RadarDebugLink({null},time::get).use {
            it.start()
            waitUntil {it.phase==DebugPhase.OFFLINE}
            assertEquals(-1,it.localPort)
            assertEquals("",it.code)
        }
        val available=java.util.concurrent.atomic.AtomicBoolean(true)
        RadarDebugLink({if(available.get())loop else null},time::get,0).use { link ->
            link.start()
            waitUntil { link.phase==DebugPhase.WAITING }
            socket(link).use { s ->
                read(s,link)
                available.set(false)
                time.addAndGet(1100)
                waitUntil { link.phase==DebugPhase.OFFLINE && link.code.isEmpty() }
            }
        }
    }
    @Test fun stopDuringHandshakeAndNoRestartOfClosedLink(){
        val link=open()
        link.use {
            socket(link).use { s ->
                val input=DataInputStream(s.getInputStream())
                input.readFully(ByteArray(16))
                link.close()
                link.start()
                assertEquals(DebugPhase.CLOSED,link.phase)
                assertTrue(link.code.isEmpty())
                assertEquals(-1,input.read())
            }
        }
    }
}
