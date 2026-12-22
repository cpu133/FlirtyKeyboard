package com.flirty.ime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * 透明授权中转页：向系统申请单次截屏权限（MediaProjection），
 * 授权通过后立即启动 ScreenCaptureService 抓取一帧并关闭自身。
 */
class ScreenCaptureActivity : Activity() {

    companion object {
        private const val REQ_MEDIA_PROJECTION = 2001
    }

    private var restoredFromState = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            restoredFromState = true
            return
        }
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mgr.createScreenCaptureIntent()
        }
        try {
            startActivityForResult(captureIntent, REQ_MEDIA_PROJECTION)
        } catch (e: Throwable) {
            ScreenReplyBus.busy = false
            ScreenReplyBus.notifyUpdated()
            Toast.makeText(this, "无法请求截屏权限: ${e.message}", Toast.LENGTH_SHORT).show()
            finishAndRemoveTask()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                val svcIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svcIntent)
                } else {
                    startService(svcIntent)
                }
            } else {
                ScreenReplyBus.busy = false
                ScreenReplyBus.notifyUpdated()
                Toast.makeText(this, "已取消截屏", Toast.LENGTH_SHORT).show()
            }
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
