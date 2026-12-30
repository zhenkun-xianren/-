package com.sr71.mobile

import java.io.DataInputStream
import java.io.InputStream

// All values in the WebView payload are numbers or booleans decoded from fixed-size fields.
fun FrameReader.Frame.asJson(): String {
    val rows = points.joinToString(",") {
        "[${it.sensor},${it.id},${it.x},${it.y},${it.speed},${it.kind}]"
    }
    return """{"demo":$demo,"ids":$online,"pts":[$rows]}"""
}

// Desktop-generated samples exercise the same parser and per-sensor tracker as live data.
fun replay(stream: InputStream): String {
    val input = DataInputStream(stream.buffered())
    val reader = FrameReader()
    val frames = List(120) { index ->
        val f = reader.read(input, index * 100L)
        require(f.demo)
        f.asJson()
    }
    require(input.read() == -1)
    return frames.joinToString(",", "[", "]")
}
