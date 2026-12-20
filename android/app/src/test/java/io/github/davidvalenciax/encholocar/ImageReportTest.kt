package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageReportTest {
    private val texts = listOf(
        ImageReport.OPEN, ImageReport.TITLE, ImageReport.INTRO, ImageReport.PRIVACY_NOTE, ImageReport.CANCEL,
        ImageReport.SENT, ImageReport.NOT_SENT,
    ) + ImageReport.Choice.entries.flatMap { listOf(it.label, it.detail) }

    @Test
    fun `reportar el fondo avisa solo del fondo de ese nivel`() {
        assertEquals(listOf("stages/7/background/report"), ImageReport.paths(7, ImageReport.Choice.BACKGROUND))
        assertEquals(emptyList<Material>(), ImageReport.materials(ImageReport.Choice.BACKGROUND))
    }

    @Test
    fun `reportar los materiales avisa de los tres, cada uno a su ruta`() {
        assertEquals(
            listOf(
                "stages/7/textures/wood/report",
                "stages/7/textures/rubber/report",
                "stages/7/textures/metal/report",
            ),
            ImageReport.paths(7, ImageReport.Choice.TEXTURES),
        )
        assertEquals(Material.entries, ImageReport.materials(ImageReport.Choice.TEXTURES))
    }

    @Test
    fun `las rutas son las mismas que acepta el backend para el stage pedido`() {
        val route = Regex("^stages/\\d+/(background|textures/(wood|rubber|metal))/report$")
        for (stage in listOf(1, 40, 2171)) {
            ImageReport.Choice.entries.flatMap { ImageReport.paths(stage, it) }.forEach {
                assertTrue(it, route.matches(it))
                assertTrue(it, it.startsWith("stages/$stage/"))
            }
        }
    }

    @Test
    fun `al jugador se le habla de nivel, sin detalles internos`() {
        for (text in texts) {
            for (word in listOf("stage", "backend", "FLUX", "Cloudflare", "Workers", "R2", "prompt")) {
                assertFalse("«$text» no debe decir $word", text.contains(word, ignoreCase = true))
            }
        }
        assertTrue(ImageReport.INTRO.contains("nivel"))
    }

    @Test
    fun `dice que las imagenes son de IA, que se ocultan y que se revisaran`() {
        assertTrue(ImageReport.INTRO.contains("inteligencia artificial"))
        assertTrue(ImageReport.INTRO.contains("ocultaremos"))
        assertTrue(ImageReport.INTRO.contains("revisaremos"))
        assertTrue(ImageReport.PRIVACY_NOTE.contains("Ningún dato tuyo"))
    }

    @Test
    fun `el aviso final dice si se pudo enviar, y en los dos casos que ya esta oculta`() {
        assertEquals(ImageReport.SENT, ImageReport.result(true))
        assertEquals(ImageReport.NOT_SENT, ImageReport.result(false))
        assertNotEquals(ImageReport.result(true), ImageReport.result(false))
        listOf(true, false).forEach { assertTrue(ImageReport.result(it).contains("ocultado")) }
    }
}
