package cz.goedel.irsendhex.di

import android.content.Context
import android.content.SharedPreferences
import android.hardware.ConsumerIrManager
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import cz.goedel.irsendhex.DevicePhotoStorage
import cz.goedel.irsendhex.DeviceRepository
import cz.goedel.irsendhex.HexFileLoader
import cz.goedel.irsendhex.HexFileReader
import cz.goedel.irsendhex.MainViewModel
import cz.goedel.irsendhex.ProgramRepository
import cz.goedel.irsendhex.SettingsRepository
import cz.goedel.irsendhex.SharedPreferencesSettingsRepository
import cz.goedel.irsendhex.db.ProgramDatabase
import cz.goedel.irsendhex.ir.AndroidIrTransmitter
import cz.goedel.irsendhex.ir.IrHexSender
import cz.goedel.irsendhex.ir.IrTransmitter
import cz.goedel.irsendhex.service.AndroidIrServiceController
import cz.goedel.irsendhex.service.IrServiceController
import cz.goedel.irsendhex.service.IrSessionController
import cz.goedel.irsendhex.socket.HexSocketServer
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    single<SharedPreferences> {
        androidContext().getSharedPreferences("settings", Context.MODE_PRIVATE)
    }
    single<SettingsRepository> { SharedPreferencesSettingsRepository(get()) }
    single<HexFileLoader> { HexFileReader(androidContext().contentResolver) }
    single<IrTransmitter> {
        val manager = androidContext().getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        AndroidIrTransmitter(manager)
    }
    single { IrHexSender(get()) }
    single { ProgramDatabase(AndroidSqliteDriver(ProgramDatabase.Schema, androidContext(), "programs.db")) }
    single { ProgramRepository(get()) }
    single { DeviceRepository(get()) }
    single { DevicePhotoStorage(androidContext()) }
    single { HexSocketServer() }
    single<IrServiceController> { AndroidIrServiceController(androidContext()) }
    single { IrSessionController(get(), get(), get(), get(), get(), get(), get()) }
    viewModel { MainViewModel(get(), get(), get(), get()) }
}
