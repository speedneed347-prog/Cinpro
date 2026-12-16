package com.example

import android.app.Application
import com.example.di.CineProContainer

class CineProApplication : Application() {
    lateinit var container: CineProContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = CineProContainer(this)
    }
}
