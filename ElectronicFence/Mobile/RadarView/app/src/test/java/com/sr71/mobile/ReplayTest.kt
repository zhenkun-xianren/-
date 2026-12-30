package com.sr71.mobile

import org.junit.Test
import org.junit.Assert.*
import java.io.*

class ReplayTest {
    @Test fun fourScenarios() {
        val outputs = (0..3).map { n ->
            val source = File("src/main/assets/scene$n.sr71")
            val r = FrameReader()
            source.inputStream().buffered().use { stream ->
                val data = DataInputStream(stream)
                repeat(120) { i ->
                    val f = r.read(data, 100L*i)
                    assertTrue(f.demo)
                    assertEquals(if (n == 3) 0 else 4, f.online.size)
                    val expected = when(n) { 0 -> listOf(1); 2 -> listOf(2,3); else -> emptyList<Int>() }
                    assertEquals(expected, f.points.filter { it.kind == 1 }.map { it.sensor })
                    if (n == 1 || n == 3) assertTrue(f.points.isEmpty())
                }
                assertEquals(-1, data.read())
            }
            source.inputStream().use { replay(it) }
        }
        val result = File("build/test-output/demo.json")
        requireNotNull(result.parentFile).mkdirs()
        result.writeText(outputs.joinToString(",", "[", "]"))
    }
}
