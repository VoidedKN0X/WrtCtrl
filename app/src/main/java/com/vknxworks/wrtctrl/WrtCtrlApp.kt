package com.vknxworks.wrtctrl

import android.app.Application
import com.vknxworks.wrtctrl.data.notify.Notifier
import com.vknxworks.wrtctrl.data.notify.NotifyWorker
import com.vknxworks.wrtctrl.data.notify.Push
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class WrtCtrlApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.finishReset()
        Notifier.createChannels(this)
        val c = container
        c.appScope.launch {
            // Keep the background check and the registration with ntfy in line with the settings.
            // While those can't be read this waits: the planned check stays, and does nothing meanwhile.
            var first = true
            c.notifySettings.saved.distinctUntilChanged().collect { s ->
                NotifyWorker.schedule(this@WrtCtrlApp, s)
                if (first) Push.start(this@WrtCtrlApp, s.push) else Push.load(this@WrtCtrlApp, s.push)
                first = false
            }
        }
    }
}
