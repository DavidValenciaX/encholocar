package io.github.davidvalenciax.encholocar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val background = Color.rgb(23, 33, 43)
    private val icons = listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)

    @Test
    fun `el manifiesto carga el icono propio con el fondo del juego`() {
        assertEquals(R.mipmap.ic_launcher, context.applicationInfo.icon)
        icons.forEach { id ->
            val icon = context.getDrawable(id) as AdaptiveIconDrawable
            val image = render(icon.background)
            assertTrue("El fondo debe cubrir toda la capa", pixels(image).all { it == background })
            assertGamePalette(render(icon.foreground))
            val preview = render(icon)
            assertGamePalette(preview)
            if (id == R.mipmap.ic_launcher) savePreview("adaptive", preview)
        }
    }

    @Test
    fun `el emblema queda dentro del circulo seguro de los iconos adaptativos`() {
        icons.forEach { id ->
            val image = render((context.getDrawable(id) as AdaptiveIconDrawable).foreground)
            val center = image.width / 2.0
            val safeRadius = image.width * 33.0 / 108.0
            var visible = 0
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    if (Color.alpha(image.getPixel(x, y)) == 0) continue
                    visible++
                    val dx = x + 0.5 - center
                    val dy = y + 0.5 - center
                    assertTrue("El emblema se recortaria en ($x, $y)", dx * dx + dy * dy <= safeRadius * safeRadius)
                }
            }
            assertTrue("El emblema debe seguir siendo legible", visible > image.width * image.height / 10)
        }
    }

    @Test
    fun `el icono tematico tiene una silueta monocroma con el agujero abierto`() {
        icons.forEach { id ->
            val icon = context.getDrawable(id) as AdaptiveIconDrawable
            assertNotNull("Hace falta una capa para los iconos tematicos", icon.monochrome)
            val image = render(requireNotNull(icon.monochrome))
            val opaque = pixels(image).filter { Color.alpha(it) > 240 }
            assertTrue("La silueta no puede estar vacia", opaque.size > image.width * image.height / 20)
            assertTrue("La silueta debe tener un solo color", opaque.all { (it and 0x00FFFFFF) == 0x00FFFFFF })
            assertEquals("El agujero debe verse al aplicar un tinte", 0, Color.alpha(image.getPixel(196, 236)))
            assertEquals("El aro debe verse al aplicar un tinte", 255, Color.alpha(image.getPixel(196, 312)))
            if (id == R.mipmap.ic_launcher) savePreview("monochrome", image)
        }
    }

    @Test
    fun `los iconos anteriores a Android ocho usan el dibujo propio en todas las densidades`() {
        mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192).forEach { (density, size) ->
            listOf("ic_launcher", "ic_launcher_round").forEach { name ->
                val file = File("src/main/res/mipmap-$density").listFiles()!!.single { it.nameWithoutExtension == name }
                val image = BitmapFactory.decodeFile(file.absolutePath)
                assertNotNull("No se puede leer $file", image)
                assertEquals(file.path, size, image.width)
                assertEquals(file.path, size, image.height)
                assertGamePalette(image)
                assertEquals("El borde superior conserva el fondo", background, image.getPixel(size / 2, 2))
                if (name.endsWith("_round")) {
                    assertEquals("La variante redonda no tiene esquinas", 0, Color.alpha(image.getPixel(0, 0)))
                }
            }
        }
    }

    @Test
    fun `el icono de la tienda es un png opaco de treinta y dos bits y quinientos doce pixeles`() {
        val file = File("../artwork/launcher/play-store-icon.png")
        val image = BitmapFactory.decodeFile(file.absolutePath)
        assertNotNull("Hace falta el icono de la ficha de Google Play", image)
        assertEquals(512, image.width)
        assertEquals(512, image.height)
        val header = file.readBytes()
        assertEquals("PNG de ocho bits por canal", 8, header[24].toInt())
        assertEquals("PNG con canales RGBA", 6, header[25].toInt())
        assertTrue("La tienda admite como maximo un MiB", file.length() <= 1024 * 1024)
        assertTrue("El fondo debe ser opaco", pixels(image).all { Color.alpha(it) == 255 })
        listOf(0 to 0, 511 to 0, 0 to 511, 511 to 511).forEach { (x, y) ->
            assertEquals("La tienda aplica sus propias esquinas", background, image.getPixel(x, y))
        }
        assertGamePalette(image)
    }

    private fun savePreview(name: String, image: Bitmap) {
        val file = File("build/outputs/tests/launcher-$name.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun render(drawable: Drawable): Bitmap =
        Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, it.width, it.height)
            drawable.draw(Canvas(it))
        }

    private fun pixels(image: Bitmap): IntArray = IntArray(image.width * image.height).also {
        image.getPixels(it, 0, image.width, 0, 0, image.width, image.height)
    }

    private fun assertGamePalette(image: Bitmap) {
        val colors = pixels(image).filter { Color.alpha(it) > 240 }
        assertTrue("Debe verse la bola dorada", colors.count {
            Color.red(it) > 200 && Color.green(it) in 140..240 && Color.blue(it) < 130
        } > image.width * image.height / 100)
        assertTrue("Debe verse el aro de madera", colors.count {
            Color.red(it) in 100..230 && Color.green(it) in 45..170 &&
                Color.blue(it) < 110 && Color.red(it) > Color.green(it) * 1.2
        } > image.width * image.height / 100)
    }
}
