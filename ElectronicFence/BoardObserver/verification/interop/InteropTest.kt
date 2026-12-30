package com.sr71.observer
import com.sr71.mobile.FrameReader
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.*
import java.util.concurrent.TimeUnit

class InteropTest {
    @Test fun computerRelayAndDirectPhone() {
        val host=InetAddress.getByName("127.0.0.1")
        val single=Engine("demo")
        single.demo(0,0)
        val shot=single.shot(0)
        val mirror=RadarMirror(host) {shot.packet()}
        mirror.start()
        try {
            repeat(100){ if(mirror.state=="启动中") Thread.sleep(20) }
            assertEquals("等待连接",mirror.state)
            val proc=ProcessBuilder(System.getenv("OBSERVER_BRIDGE_TEST")).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            proc.outputStream.bufferedWriter().use{it.write(mirror.code);it.newLine()}
            assertTrue(proc.waitFor(6,TimeUnit.SECONDS))
            assertEquals(0,proc.exitValue())
            val reader=FrameReader()
            val binary=DataInputStream(proc.inputStream)
            repeat(3) { n->
                val part=reader.read(binary,100L*n)
                assertTrue(part.demo)
                assertEquals(listOf(1,2,3,4),part.online)
                val p=part.points.single { it.sensor==1 && it.id==7 }
                assertEquals(1,p.kind)
                assertEquals(-2.7,p.x,0.001)
                assertEquals(5.0,p.y,0.001)
            }
            assertEquals(-1,binary.read())
            Socket(host,38771).use { sock->
                sock.soTimeout=4000
                val input=DataInputStream(sock.getInputStream())
                assertTrue(reader.login(input,sock.getOutputStream(),mirror.code))
                assertTrue(reader.read(input,300L).demo)
            }
            /* 1.1.1 仅停车观测，暂存行车逻辑。
            for(mode in listOf("forward","reverse","turn")) {
                val src=Engine(mode)
                repeat(52){src.demo(it,it*100L)}
                val forklift=src.shot(5100)
                val parsed=FrameReader().read(DataInputStream(forklift.packet().inputStream()),5100)
                assertTrue(parsed.demo)
                assertEquals(listOf(1,2,3,4),parsed.online)
                assertEquals(forklift.samples.values.sumOf{it.hits.size},parsed.points.size)
            }
            */
            val raw=Engine("can0")
            val channel=shot.samples.getValue(1)
            raw.accept(0x61A,channel.header,0)
            channel.hits.forEach{raw.accept(0x61B,it.raw,0)}
            val live=reader.read(DataInputStream(raw.shot(1).packet().inputStream()),400L)
            assertFalse(live.demo)
            assertEquals(listOf(1),live.online)
            assertEquals(3,live.points.size)
            val off=reader.read(DataInputStream(raw.shot(1200).packet().inputStream()),1600L)
            assertTrue(off.online.isEmpty() && off.points.isEmpty())
        } finally {mirror.close()}
    }
}
