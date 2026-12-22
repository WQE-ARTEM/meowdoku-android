package com.meowdoku.autosolver

import android.app.Application
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class MeowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(getExternalFilesDir(null), "crash.txt").writeText(sw.toString())
            } catch (_: Exception) {
            }
            old?.uncaughtException(t, e)
        }
    }
}
