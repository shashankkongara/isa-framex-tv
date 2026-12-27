package com.isa.framextv.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.isa.framextv.helper.OpenApps

/**
 * Closes an app fully for another app of the same author: `CLOSE_APP` with the extra `package`.
 * The manifest lets only apps signed with this app's key send it.
 */
class CloseAppReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.getStringExtra("package") ?: return
        if (!OpenApps.mayClose(pkg)) return
        val done = goAsync()
        HelperClient.get(context).request(HelperCommands.close(listOf(pkg))) { reply ->
            if (!HelperWire.isOk(reply)) Log.w(HelperClient.TAG, "could not close $pkg: $reply")
            done.finish()
        }
    }
}
