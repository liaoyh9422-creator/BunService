package com.mcp.bunservice

import android.app.Application
import com.mcp.bunservice.core.config.SettingsManager
import com.mcp.bunservice.tools.ToolRegistry

class BunApp : Application() {
    lateinit var settingsManager: SettingsManager
        private set

    lateinit var toolRegistry: ToolRegistry
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsManager = SettingsManager(this)
        toolRegistry = ToolRegistry(this)
        com.mcp.bunservice.core.ToolStats.attachContext(this)
    }

    companion object {
        lateinit var instance: BunApp
            private set
    }
}