package com.sr71.mobile

import java.io.DataInputStream
import java.io.InputStream

// All values in the WebView payload are numbers or booleans decoded from fixed-size fields.
fun FrameReader.Frame.asJson(): String {
    val rows = points.joinToString(",") {
        val extra = when {
            boardHold == null -> ""
            it.returned -> ",false,false,true"
            it.positionMotion -> ",false,true"
            else -> ",${it.held}"
        }
        "[${it.sensor},${it.id},${it.x},${it.y},${it.speed},${it.kind}$extra]"
    }
    val sync = if (boardHold == null) "" else ""","boardHold":$boardHold"""
    val debug = sources?.let { ""","sources":${it.json()}""" } ?: ""
    return """{"demo":$demo,"ids":$online,"pts":[$rows]$sync$debug}"""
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
