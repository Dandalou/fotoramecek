package cz.fotoramecek

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import cz.fotoramecek.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Hlavní obrazovka se spustí a vydrží běžet bez pádu. */
@RunWith(AndroidJUnit4::class)
class AppLaunchTest {
    @Test
    fun mainActivityStartsAndStays() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            Thread.sleep(5_000)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.recreate()
            Thread.sleep(2_000)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }
}
