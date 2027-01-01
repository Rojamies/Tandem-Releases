package app.tandem.player

import app.tandem.player.iptv.Guide
import app.tandem.player.iptv.Program
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideTest {
    private val m = 60_000L
    private fun show(title: String, start: Long, stop: Long) = Program(title, "", start * m, stop * m)
    private fun shape(blocks: List<Guide.Block>) = blocks.map { Triple(it.program?.title, it.start / m, it.stop / m) }

    @Test fun rowHasNoHoles() {
        val row = Guide.blocks(listOf(show("a", 10, 45), show("b", 60, 90)), 0, 120 * m, 20 * m)
        assertEquals(listOf(Triple("a", 0L, 45L), Triple(null, 45L, 60L), Triple("b", 60L, 90L), Triple(null, 90L, 120L)), shape(row))
    }

    @Test fun laterShowKeepsItsStart() {
        val row = Guide.blocks(listOf(show("a", 40, 70)), 0, 60 * m, 20 * m)
        assertEquals(listOf(Triple(null, 0L, 40L), Triple("a", 40L, 60L)), shape(row))
    }

    @Test fun overlapsAreTrimmed() {
        val row = Guide.blocks(listOf(show("a", 0, 40), show("b", 30, 60), show("c", 35, 40)), 0, 60 * m, 0)
        assertEquals(listOf(Triple("a", 0L, 40L), Triple("b", 40L, 60L)), shape(row))
    }

    @Test fun emptyRowIsOneBlock() {
        assertEquals(listOf(Triple(null, 0L, 60L)), shape(Guide.blocks(emptyList(), 0, 60 * m, 0)))
    }

    @Test fun picksByTimeAndScrolls() {
        val row = Guide.blocks(listOf(show("a", 0, 30), show("b", 30, 60)), 0, 60 * m, 0)
        assertEquals(0, Guide.at(row, 29 * m))
        assertEquals(1, Guide.at(row, 30 * m))
        assertEquals(1, Guide.at(row, 500 * m))
        val span = 120 * m
        assertEquals(0L, Guide.scrolled(0, 60 * m, 0, span))
        assertEquals(90 * m, Guide.scrolled(0, 100 * m, 0, span))
        assertEquals(60 * m, Guide.scrolled(120 * m, 70 * m, 0, span))
    }
}
