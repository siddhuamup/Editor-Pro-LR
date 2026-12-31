package com.cleanlr

import android.app.Application
import android.content.ComponentCallbacks2
import com.cleanlr.ai.OnnxSessionManager

class CleanLrApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Initialize Offline-First LaMa FP16 Generative Expand provider by default
        com.cleanlr.engine.GenerativeExpandEngine.initOfflineDefault(this)
        // Preload complete 531-preset color-science catalog from assets/mined_presets.json asynchronously
        kotlin.concurrent.thread(name = "PresetPreloader") {
            com.cleanlr.preset.MinedPresetLibrary.init(this)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            OnnxSessionManager.onMemoryPressure(level)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        OnnxSessionManager.onMemoryPressure(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    }
}
