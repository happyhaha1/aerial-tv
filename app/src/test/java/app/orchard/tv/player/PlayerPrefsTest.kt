package app.orchard.tv.player

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The skip switch: the owner's marks are followed until the viewer turns them off, and stay off. */
@RunWith(RobolectricTestRunner::class)
class PlayerPrefsTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun theMarksAreSkippedUntilTurnedOff() {
        assertTrue(PlayerPrefs.skipMarks(context))
        PlayerPrefs.setSkipMarks(context, false)
        assertFalse(PlayerPrefs.skipMarks(context))
        PlayerPrefs.setSkipMarks(context, true)
        assertTrue(PlayerPrefs.skipMarks(context))
    }
}
