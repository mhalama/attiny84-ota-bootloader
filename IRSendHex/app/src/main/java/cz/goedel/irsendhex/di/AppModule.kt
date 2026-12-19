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
import cz.goedel.irsendhex.nrf24.BleLink
import cz.goedel.irsendhex.nrf24.BleLogScanner
import cz.goedel.irsendhex.nrf24.Clock
import cz.goedel.irsendhex.nrf24.DeviceLog
import cz.goedel.irsendhex.nrf24.LinkFactory
import cz.goedel.irsendhex.nrf24.LogScanner
import cz.goedel.irsendhex.nrf24.TransferRepository
import cz.goedel.irsendhex.nrf24.Uploader
import cz.goedel.irsendhex.service.AndroidIrServiceController
import cz.goedel.irsendhex.service.IrServiceController
import cz.goedel.irsendhex.service.IrSessionController
import cz.goedel.irsendhex.socket.HexSocketServer
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
    // NRF24 (BLE advertising towards the nRF24L01+ bootloader), see nrf24
    single { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    single<Clock> { Clock(SystemClock::elapsedRealtime) }
    single { TransferRepository() }
    single<LinkFactory> {
        val context = androidContext()
        val repository = get<TransferRepository>()
        LinkFactory { onAck, onError -> BleLink(context, repository, onAck, onError) }
    }
    single<LogScanner> { BleLogScanner(androidContext(), get()) }
    single { Uploader(get(), get(), get(), get()) }
    single { DeviceLog(get(), get(), get(), get()) }
    single { IrSessionController(get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { MainViewModel(get(), get(), get(), get()) }
}
