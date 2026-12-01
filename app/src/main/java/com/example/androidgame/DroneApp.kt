package com.example.androidgame

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.androidgame.util.ConnectivityMonitor
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Корень графа зависимостей: объекты здесь не создаются — их собирает Hilt
 * (модули в пакете `di`). Application лишь получает готовый монитор сети.
 */
@HiltAndroidApp
class DroneApp : Application() {

    @Inject
    lateinit var connectivityMonitor: ConnectivityMonitor

    override fun onCreate() {
        super.onCreate()
        // Подписка на уровне приложения: пока виден хотя бы один экран.
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var startedActivities = 0

            override fun onActivityStarted(activity: Activity) {
                if (startedActivities++ == 0) connectivityMonitor.register()
            }

            override fun onActivityStopped(activity: Activity) {
                if (--startedActivities == 0) connectivityMonitor.unregister()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
