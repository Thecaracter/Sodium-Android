package id.sodium.android

import id.sodium.android.notifications.UnreadNotifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadNotifierTest {

    @Test
    fun notifiesOnRiseInBackground() {
        assertTrue(UnreadNotifier.shouldNotify(2, 5, true, true, true))
    }

    @Test
    fun noNotifyWhenSame() {
        assertFalse(UnreadNotifier.shouldNotify(5, 5, true, true, true))
    }

    @Test
    fun noNotifyWhenFalls() {
        assertFalse(UnreadNotifier.shouldNotify(5, 2, true, true, true))
    }

    @Test
    fun noNotifyWhenForeground() {
        assertFalse(UnreadNotifier.shouldNotify(0, 3, false, true, true))
    }

    @Test
    fun noNotifyWhenDisabled() {
        assertFalse(UnreadNotifier.shouldNotify(0, 3, true, false, true))
    }

    @Test
    fun noNotifyWithoutPermission() {
        assertFalse(UnreadNotifier.shouldNotify(0, 3, true, true, false))
    }

    @Test
    fun noNotifyWhenZero() {
        assertFalse(UnreadNotifier.shouldNotify(0, 0, true, true, true))
    }

    @Test
    fun notifiesFromZero() {
        assertTrue(UnreadNotifier.shouldNotify(0, 1, true, true, true))
    }

    @Test
    fun noNotifyWhenMuted() {
        assertFalse(UnreadNotifier.shouldNotify(0, 3, true, true, true, isMuted = true))
    }

    @Test
    fun notifiesWhenNotMuted() {
        assertTrue(UnreadNotifier.shouldNotify(0, 3, true, true, true, isMuted = false))
    }
}
