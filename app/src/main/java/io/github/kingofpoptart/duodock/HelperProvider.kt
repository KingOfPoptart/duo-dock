package io.github.kingofpoptart.duodock

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

class HelperProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uid = Binder.getCallingUid()
        if (uid != 0 && uid != 2000) throw SecurityException("uid $uid")
        when (method) {
            ATTACH -> HelperClient.attach(IHelper.Stub.asInterface(extras?.getBinder("binder")))
            SAVE -> HelperClient.saveConfig(context!!, Config.parse(extras?.getString("config")))
            NOTICE -> MonitorNotice.show(context!!, extras?.getString("name")?.let { MonitorInfo(it, extras.getString("text").orEmpty()) })
            else -> return null
        }
        return Bundle().apply { putString("config", HelperClient.loadConfig(context!!).toJson().toString()) }
    }

    override fun onCreate() = true
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        const val AUTHORITY = "io.github.kingofpoptart.duodock.helper"
        const val ATTACH = "attach"
        const val SAVE = "save"
        const val NOTICE = "notice"
    }
}
