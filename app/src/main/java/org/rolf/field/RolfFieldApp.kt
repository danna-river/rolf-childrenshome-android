package org.rolf.field

import android.app.Application
import org.rolf.field.di.AppContainer

class RolfFieldApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
