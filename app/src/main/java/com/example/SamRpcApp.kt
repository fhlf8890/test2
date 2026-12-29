package com.example

import android.app.Application
import com.example.service.RpcController

class SamRpcApp : Application() {
    lateinit var rpcController: RpcController
        private set

    override fun onCreate() {
        super.onCreate()
        rpcController = RpcController(this)
    }
}
