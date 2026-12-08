package cz.goedel.irsendhex

import android.app.Application
import cz.goedel.irsendhex.di.appModule
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin

class IRSendHexApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidLogger()
            androidContext(this@IRSendHexApplication)
            modules(appModule)
        }
    }
}
