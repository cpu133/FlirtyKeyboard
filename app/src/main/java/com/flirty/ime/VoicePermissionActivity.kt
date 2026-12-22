package com.flirty.ime

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast

/** 透明录音权限申请中转页，用于语音输入（SpeechRecognizer）。 */
class VoicePermissionActivity : Activity() {

    companion object {
        private const val REQ_RECORD_AUDIO = 3001
    }

    private var restoredFromState = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            restoredFromState = true
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            finishAndRemoveTask()
            return
        }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_RECORD_AUDIO) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            Toast.makeText(
                this,
                if (granted) "🎤 麦克风权限已授权，请再次点击 🎤 开始语音输入" else "未授予麦克风权限，无法使用语音输入",
                Toast.LENGTH_SHORT
            ).show()
        }
        finishAndRemoveTask()
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        if (restoredFromState && !isFinishing) {
            finishAndRemoveTask()
            overridePendingTransition(0, 0)
        }
    }
}
