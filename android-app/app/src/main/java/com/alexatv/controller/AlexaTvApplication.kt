package com.alexatv.controller

import android.app.Application
import com.alexatv.controller.controllers.AndroidTvCommandHandlers
import com.alexatv.controller.controllers.AppDiscoveryController
import com.alexatv.controller.controllers.AppLauncherController
import com.alexatv.controller.controllers.AudioController
import com.alexatv.controller.controllers.CommandDispatcher
import com.alexatv.controller.controllers.ContentSearchController
import com.alexatv.controller.controllers.DeviceDiagnosticsProvider
import com.alexatv.controller.controllers.MediaControlController
import com.alexatv.controller.controllers.NavigationAndPowerController
import com.alexatv.controller.network.ConnectionTester
import com.alexatv.controller.network.DeviceApiClient
import com.alexatv.controller.network.DeviceConfigStore
import com.alexatv.controller.remote.AndroidTvRemoteClient
import com.alexatv.controller.services.ControllerStateStore
import com.alexatv.controller.updater.AppUpdateManager
import com.alexatv.controller.updater.UpdateScheduler

class AlexaTvApplication : Application() {

    lateinit var configStore: DeviceConfigStore
        private set

    lateinit var stateStore: ControllerStateStore
        private set

    lateinit var diagnosticsProvider: DeviceDiagnosticsProvider
        private set

    lateinit var appDiscoveryController: AppDiscoveryController
        private set

    lateinit var connectionTester: ConnectionTester
        private set

    lateinit var deviceApiClient: DeviceApiClient
        private set

    lateinit var remoteClient: AndroidTvRemoteClient
        private set

    lateinit var commandDispatcher: CommandDispatcher
        private set

    lateinit var updateManager: AppUpdateManager
        private set

    lateinit var updateScheduler: UpdateScheduler
        private set

    override fun onCreate() {
        super.onCreate()
        configStore = DeviceConfigStore(this)
        stateStore = ControllerStateStore()
        diagnosticsProvider = DeviceDiagnosticsProvider(this)
        appDiscoveryController = AppDiscoveryController(this, configStore)
        connectionTester = ConnectionTester()
        deviceApiClient = DeviceApiClient()
        remoteClient = AndroidTvRemoteClient(context = this, configStore = configStore, stateStore = stateStore)

        val appLauncher = AppLauncherController(this, appDiscoveryController)
        val contentSearch = ContentSearchController(
            context = this,
            appDiscovery = appDiscoveryController,
            appLauncher = appLauncher
        )
        val audioController = AudioController(this, remoteClient)
        val mediaController = MediaControlController(this, remoteClient)
        val navigationAndPower = NavigationAndPowerController(appLauncher, remoteClient)
        val handlers = AndroidTvCommandHandlers(
            appLauncher = appLauncher,
            contentSearch = contentSearch,
            audioController = audioController,
            mediaController = mediaController,
            navigationAndPower = navigationAndPower
        )
        commandDispatcher = CommandDispatcher(handlers = handlers, stateStore = stateStore)

        updateManager = AppUpdateManager(
            context = this,
            configStore = configStore,
            stateStore = stateStore
        )
        updateScheduler = UpdateScheduler(this)
        updateScheduler.applySchedule(configStore.loadUpdateConfig())

        // Si el control remoto nativo ya fue emparejado previamente, reconecta automáticamente.
        remoteClient.connectIfPaired()
    }
}
