// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.MijiaApi
import com.dooralert.tv.core.SettingsStore
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 米家扫码登录：显示二维码并长轮询等待手机端确认。 */
class LoginActivity : Activity() {

    private val scope = CoroutineScope(Job() + Dispatchers.Main)
    private val api = MijiaApi()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        val qrImage = findViewById<ImageView>(R.id.qrImage)
        val status = findViewById<TextView>(R.id.loginStatus)
        val cancel = findViewById<Button>(R.id.btnCancel)
        cancel.setOnClickListener { finish() }

        scope.launch {
            try {
                status.text = "正在获取二维码…"
                val (loginUrl, lp) = withContext(Dispatchers.IO) { api.startQrLogin() }
                qrImage.setImageBitmap(renderQr(loginUrl, 512))
                status.text = "等待扫码（最长 120 秒）…"
                val auth = withContext(Dispatchers.IO) { api.waitForScan(lp) }
                if (!auth.isUsable) throw IllegalStateException("登录凭证无效")
                SettingsStore(this@LoginActivity).saveAuth(auth.toJson())
                AlertLog.add("INFO", "米家扫码登录成功：userId=${auth.userId}")
                setResult(RESULT_OK)
                finish()
            } catch (e: Exception) {
                status.text = "登录失败：${e.message ?: e.javaClass.simpleName}"
                AlertLog.add("WARN", "扫码登录失败：${e.message}")
            }
        }
    }

    private suspend fun renderQr(content: String, size: Int): Bitmap = withContext(Dispatchers.Default) {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (y in 0 until size) {
            for (x in 0 until size) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        bmp
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
