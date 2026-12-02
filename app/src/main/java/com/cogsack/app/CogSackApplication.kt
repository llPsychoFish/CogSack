package com.cogsack.app

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/**
 * Hilt application component owner (ADR-0001): :app owns the SingletonComponent;
 * per-module @Module bindings install into it. No service locator.
 */
@HiltAndroidApp
class CogSackApplication : Application()
