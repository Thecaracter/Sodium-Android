package id.sodium.android.notifications

import android.app.Application
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks whether the app is in the foreground via ProcessLifecycleOwner.
 *
 * Call [init] once from Application.onCreate, on the main thread. Uses
 * androidx.lifecycle:lifecycle-process.
 */
object AppLifecycle {

    private val _isForeground = MutableStateFlow(true)
    val isForeground: StateFlow<Boolean> = _isForeground.asStateFlow()

    fun init(application: Application) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "AppLifecycle.init must be called from the main thread"
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                _isForeground.value = true
            }

            override fun onStop(owner: LifecycleOwner) {
                _isForeground.value = false
            }
        })
    }
}
