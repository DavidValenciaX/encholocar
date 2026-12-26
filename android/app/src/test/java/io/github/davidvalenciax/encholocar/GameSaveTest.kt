package io.github.davidvalenciax.encholocar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** La partida que se conserva al cerrar la app ([SavedGame], [GameSave]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GameSaveTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val game = SavedGame(8, Progress(best = mapOf(1 to 3, 2 to 1, 7 to 2), streak = 2))

    @Test
    fun `la partida se escribe como texto y se lee igual`() {
        assertEquals("1;8;2,1,3,2,1,7,2", game.encode())
        assertEquals(game, SavedGame.decode(game.encode()))
        assertEquals("sin estrellas todavía", SavedGame(), SavedGame.decode(SavedGame().encode()))
    }

    @Test
    fun `una partida dañada o de otra version no se usa`() {
        listOf(
            null, "", "basura", "1;8", "2;8;0", "1;0;0", "1;-3;0", "1;x;0", "1;8;", "1;8;0,1",
            "1;8;0,1,x", "1;8;-1", "1;8;0,1,4", "1;8;0,1,0", "1;8;0,0,3", "1;99999999999;0",
        ).forEach { assertNull("'$it'", SavedGame.decode(it)) }
    }

    @Test
    fun `sin nada guardado se empieza en el nivel 1`() {
        assertEquals(SavedGame(1, Progress()), GameSave(context).load())
    }

    @Test
    fun `lo guardado lo lee otra instancia, y vale lo ultimo`() {
        GameSave(context).save(SavedGame(3))
        GameSave(context).save(game)
        assertEquals(game, GameSave(context).load())
    }

    @Test
    fun `si lo guardado esta dañado se empieza de cero en vez de romper`() {
        context.getSharedPreferences("game", Context.MODE_PRIVATE).edit().putString("saved", "1;8;0,1").commit()
        assertEquals(SavedGame(), GameSave(context).load())
    }

    @Test
    fun `tras ganar se sigue en el siguiente y tras un game over en el checkpoint`() {
        assertEquals(9, SavedGame.resumeStage(8, GameState.LEVEL_CLEARED))
        assertEquals(6, SavedGame.resumeStage(8, GameState.GAME_OVER))
        listOf(GameState.WAITING, GameState.AIMING, GameState.MOVING)
            .forEach { assertEquals("$it", 8, SavedGame.resumeStage(8, it)) }
    }
}
