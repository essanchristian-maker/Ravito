package com.ravito.app

import android.app.Application
import com.ravito.app.data.RavitoDatabase
import com.ravito.app.data.RavitoRepository
import com.ravito.app.data.SettingsStore
import com.ravito.app.notif.Notifications
import com.ravito.app.security.PinManager
import com.ravito.app.work.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class RavitoApp : Application() {

    /** Portée des traitements de fond (récepteur SMS, notifications). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings by lazy { SettingsStore(this) }
    val pin by lazy { PinManager(this) }
    val database by lazy { RavitoDatabase.create(this) }
    val repository by lazy { RavitoRepository(this, database, settings) }
    val license by lazy { com.ravito.app.license.LicenseManager(this) }
    val updater by lazy { com.ravito.app.update.Updater(this) }

    /** Contacte le serveur (licence, version, compteurs). false = pas de connexion. */
    suspend fun checkinNow(): Boolean {
        val ok = license.checkin(settings.current.operatorsOrdered.map { it.name })
        license.refresh()
        return ok
    }

    override fun onCreate() {
        super.onCreate()
        com.ravito.app.telemetry.Telemetry.installCrashHandler(this)
        // Au moment d'un plantage : on tente d'envoyer la cause au serveur (5 s maximum) avant la fermeture.
        val crashHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sender = Thread {
                    runCatching { kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { license.checkin(runCatching { settings.current.operatorsOrdered.map { it.name } }.getOrDefault(emptyList())) } } }
                }
                sender.start()
                sender.join(6_000)
            }
            crashHandler?.uncaughtException(t, e)
        }
        // Un plantage précédent est en attente : on l'envoie au plus vite, en tâche de fond.
        if (com.ravito.app.telemetry.Telemetry.hasPendingErrors(this)) runCatching { Scheduler.reportErrors(this) }
        runCatching { Notifications.createChannels(this) }.onFailure { com.ravito.app.telemetry.Telemetry.error(this, it) }
        if (settings.current.onboardingDone) runCatching { Scheduler.scheduleAll(this) }.onFailure { com.ravito.app.telemetry.Telemetry.error(this, it) }
    }
}
