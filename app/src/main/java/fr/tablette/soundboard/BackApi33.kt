package fr.tablette.soundboard

import android.app.Activity
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi

/** Isolé dans sa propre classe : Android 5.1 ne connaît pas ces types et ne doit jamais les charger. */
@RequiresApi(33)
object BackApi33 {
    fun register(a: Activity, onBack: () -> Unit): Any {
        val cb = OnBackInvokedCallback { onBack() }
        a.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        return cb
    }

    fun unregister(a: Activity, token: Any) {
        a.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(token as OnBackInvokedCallback)
    }
}
