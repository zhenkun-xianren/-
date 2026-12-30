package com.sr71.mobile

import org.junit.*
import java.net.*
import java.io.*
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class AutoLinkTest {
    @Test fun desktopHotspot() {
        val exe = System.getenv("RADAR_AUTO_EXE")
        Assume.assumeNotNull(exe)
        val folder = Files.createTempDirectory("radar-link-test").toFile()
        try {
            ServerSocket(0,2,InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 9000
                var saved: HotspotReceiver.Pairing? = null
                var id = ""
                var received = 0
                fun incoming(pin: String, expected: HotspotReceiver.Pairing? = saved) {
                    server.accept().use { s ->
                        s.soTimeout = 5000
                        HotspotReceiver.receive(s,expected,id,pin,{ saved=it }) { input ->
                            val r = FrameReader()
                            repeat(3) {
                                val f = r.read(input,System.nanoTime()/1_000_000)
                                check(f.demo && f.points.isNotEmpty())
                                received++
                            }
                        }
                    }
                }
                fun pc(name: String, test: (String) -> Unit) {
                    val proc = ProcessBuilder(exe,"--auto",server.localPort.toString(),File(folder,name).absolutePath)
                        .redirectError(File(folder,"test.log")).start()
                    try {
                        val pin = proc.inputStream.bufferedReader().readLine() ?: error("Startup failed")
                        test(pin)
                    } catch (e: Throwable) {
                        System.err.println(File(folder,"test.log").readText().take(1500))
                        throw e
                    } finally {
                        runCatching { proc.outputStream.close() }
                        if (!proc.waitFor(3,TimeUnit.SECONDS)) proc.destroyForcibly()
                    }
                }
                pc("A") { pin ->
                    try { incoming(""); error("Must request confirmation") }
                    catch (e: HotspotReceiver.NeedPair) { id=e.identity; check(!e.rejected) }
                    try { incoming("00000000"); error("Bad code accepted") }
                    catch (e: HotspotReceiver.NeedPair) { check(e.rejected) }
                    check(saved==null && received==0)
                    incoming(pin)
                    check(saved?.identity==id && received==3)
                    incoming("")
                    check(received==6)
                }
                pc("A") {
                    incoming("")
                    check(received==9)
                    try { incoming("",null); error("Missing credentials accepted") }
                    catch (_: HotspotReceiver.ResetRequired) {}
                }
                pc("B") {
                    try { incoming(""); error("New PC trusted without reset") }
                    catch (_: HotspotReceiver.WrongPC) {}
                }
                check(received==9)
            }
        } finally { folder.deleteRecursively() }
    }
}
