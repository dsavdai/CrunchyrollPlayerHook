package io.github.dsavdai.crunchyrollplayerhook

import android.util.Log
import de.robv.android.xposed.XposedBridge

internal object LogUtil {
    private const val TAG = "CrunchyrollPlayerHook"

    fun i(msg: String) {
        runCatching { XposedBridge.log("[$TAG] $msg") }
        runCatching { Log.i(TAG, msg) }
    }

    fun w(msg: String, t: Throwable? = null) {
        val text = if (t != null) "$msg: ${t.javaClass.simpleName}: ${t.message}" else msg
        runCatching { XposedBridge.log("[$TAG][W] $text") }
        runCatching {
            if (t != null) Log.w(TAG, msg, t) else Log.w(TAG, msg)
        }
    }

    fun e(msg: String, t: Throwable? = null) {
        runCatching {
            XposedBridge.log("[$TAG][E] $msg")
            if (t != null) XposedBridge.log(t)
        }
        runCatching {
            if (t != null) Log.e(TAG, msg, t) else Log.e(TAG, msg)
        }
    }
}
