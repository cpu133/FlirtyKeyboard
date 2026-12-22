package com.flirty.ime

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 单次截屏前台服务（兼容 Android 14+ mediaProjection 前台服务要求）：
 * 抓取当前屏幕 1 帧 -> 缩放到 720p JPEG Base64 -> 释放投影资源 -> 调用多模态大模型生成 3 条回复。
 */
class ScreenCaptureService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "flirty_screen_capture"
        private const val NOTIF_ID = 3001
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val captured = AtomicBoolean(false)
    private val skippedBlackFrames = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 12+ 要求 startForegroundService 启动后必须在 5s 内调用 startForeground，
        // 即使参数异常也先尝试拉起前台通知再清理退出，避免 ForegroundServiceDidNotStartInTimeException
        try {
            startCaptureForeground()
        } catch (e: Throwable) {
            finishWithError("截屏前台服务启动失败: ${e.javaClass.simpleName}")
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            finishWithError("截屏授权数据无效")
            return START_NOT_STICKY
        }

        ScreenReplyBus.busy = true
        ScreenReplyBus.autoOpenFlirt = true
        ScreenReplyBus.unread = true
        ScreenReplyBus.latestError = null
        ScreenReplyBus.statusText = "📸 正在抓取屏幕…"
        ScreenReplyBus.notifyUpdated()

        // 延迟 550ms 等待系统授权弹窗和键盘完全收起后再截屏（ColorOS 等动画稍慢）
        mainHandler.postDelayed({
            startSingleFrameCapture(resultCode, resultData)
        }, 550L)

        return START_NOT_STICKY
    }

    private fun startCaptureForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "截屏识图回复",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "用于单次截屏发给 AI 生成回复"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }

        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }.apply {
            setContentTitle("撩撩输入法正在截屏识图…")
            setContentText("截屏完成后会自动关闭")
            setSmallIcon(R.drawable.ic_launcher)
            setOngoing(true)
        }.build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startSingleFrameCapture(resultCode: Int, resultData: Intent) {
        try {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mgr.getMediaProjection(resultCode, resultData)
            if (mp == null) {
                finishWithError("无法获取截屏会话")
                return
            }
            projection = mp
            // Android 14+ 要求在 createVirtualDisplay 前必须注册 Callback
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    releaseCaptureResources()
                    // 若尚未抓到有效帧就被系统/用户撤销权限，立刻复位状态并停止服务，避免界面永远卡在「识图中」
                    if (captured.compareAndSet(false, true)) {
                        finishWithError("截屏权限已中止，请重试")
                    }
                }
            }, mainHandler)

            val dm = resources.displayMetrics
            val (realW, realH) = getRealScreenSize()
            val maxW = 720
            val scale = if (realW > maxW) maxW.toFloat() / realW else 1f
            val w = (realW * scale).toInt().coerceAtLeast(320)
            val h = (realH * scale).toInt().coerceAtLeast(480)

            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
            imageReader = reader
            captured.set(false)
            skippedBlackFrames.set(0)

            reader.setOnImageAvailableListener({ r ->
                if (captured.get()) return@setOnImageAvailableListener
                val image = try {
                    r.acquireLatestImage()
                } catch (_: Throwable) {
                    null
                } ?: return@setOnImageAvailableListener

                var cropped: Bitmap? = null
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * w
                    val rawBmp = Bitmap.createBitmap(
                        w + rowPadding / pixelStride,
                        h,
                        Bitmap.Config.ARGB_8888
                    )
                    rawBmp.copyPixelsFromBuffer(buffer)
                    cropped = Bitmap.createBitmap(rawBmp, 0, 0, w, h)
                    if (cropped !== rawBmp) rawBmp.recycle()
                } catch (_: Throwable) {
                    cropped?.recycle()
                    cropped = null
                } finally {
                    image.close()
                }

                val bmp = cropped ?: return@setOnImageAvailableListener
                // 跳过刚创建 VirtualDisplay 时常见的全黑空帧（最多跳过 12 帧，超限立即快速失败）
                if (isMostlyBlack(bmp)) {
                    bmp.recycle()
                    if (skippedBlackFrames.incrementAndGet() >= 12 && captured.compareAndSet(false, true)) {
                        releaseCaptureResources()
                        finishWithError("截屏画面全黑（当前界面可能禁止录屏，请用系统截屏后点「🖼️ 选图」）")
                    }
                    return@setOnImageAvailableListener
                }

                if (!captured.compareAndSet(false, true)) {
                    bmp.recycle()
                    return@setOnImageAvailableListener
                }

                val base64Jpeg = try {
                    val baos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, baos)
                    val fullBytes = baos.toByteArray()
                    // 生成轻量缩略图用于面板回显确认
                    val thumbW = 140
                    val thumbH = (h.toFloat() * thumbW / w).toInt().coerceAtLeast(1)
                    val thumbBmp = Bitmap.createScaledBitmap(bmp, thumbW, thumbH, true)
                    val thumbOut = ByteArrayOutputStream()
                    thumbBmp.compress(Bitmap.CompressFormat.JPEG, 65, thumbOut)
                    ScreenReplyBus.lastThumbBytes = thumbOut.toByteArray()
                    if (thumbBmp !== bmp) thumbBmp.recycle()
                    Base64.encodeToString(fullBytes, Base64.NO_WRAP)
                } catch (_: Throwable) {
                    null
                } finally {
                    bmp.recycle()
                    releaseCaptureResources()
                }

                if (base64Jpeg.isNullOrEmpty()) {
                    finishWithError("截屏图像处理失败")
                } else {
                    sendToVisionModel(base64Jpeg)
                }
            }, mainHandler)

            virtualDisplay = mp.createVirtualDisplay(
                "FlirtyCapture",
                w,
                h,
                dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                mainHandler
            )

            // 超时兜底（若 4 秒内未收到有效画面帧则清理退出）
            mainHandler.postDelayed({
                if (captured.compareAndSet(false, true)) {
                    releaseCaptureResources()
                    val msg = if (skippedBlackFrames.get() > 0) {
                        "截屏画面全黑（当前界面可能禁止录屏，请用系统截屏后点「🖼️ 选图」）"
                    } else {
                        "截屏超时，请重试"
                    }
                    finishWithError(msg)
                }
            }, 4000L)
        } catch (e: Throwable) {
            releaseCaptureResources()
            finishWithError("截屏启动失败: ${e.javaClass.simpleName}")
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        return try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.currentWindowMetrics.bounds
                b.width() to b.height()
            } else {
                val real = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(real)
                real.widthPixels to real.heightPixels
            }
        } catch (_: Throwable) {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun isMostlyBlack(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return true
        var lit = 0
        val cols = 8
        val rows = 8
        for (r in 1..rows) {
            val y = (h * r / (rows + 1)).coerceIn(0, h - 1)
            for (c in 1..cols) {
                val x = (w * c / (cols + 1)).coerceIn(0, w - 1)
                val px = bmp.getPixel(x, y)
                val red = (px shr 16) and 0xFF
                val green = (px shr 8) and 0xFF
                val blue = px and 0xFF
                if (red > 14 || green > 14 || blue > 14) {
                    lit++
                    if (lit >= 2) return false
                }
            }
        }
        return true
    }

    private fun sendToVisionModel(base64Jpeg: String) {
        ScreenReplyBus.statusText = "🤖 已截屏，AI 正在识图思考中…"
        ScreenReplyBus.notifyUpdated()
        ScreenReplyBus.requestReopenKeyboard()
        Toast.makeText(this, "📸 已截屏，AI 识图思考中…", Toast.LENGTH_SHORT).show()
        val cfg = AiClient.loadConfig(this)
        Thread {
            val (replies, err) = AiClient.generateRepliesFromImage(cfg, base64Jpeg)
            mainHandler.post {
                ScreenReplyBus.busy = false
                ScreenReplyBus.unread = true
                ScreenReplyBus.autoOpenFlirt = true
                if (replies.isNotEmpty()) {
                    ScreenReplyBus.latestReplies = replies
                    ScreenReplyBus.latestError = null
                    ScreenReplyBus.statusText = "✨ 已根据截屏生成 ${replies.size} 条回复（点击上屏）"
                    Toast.makeText(
                        this,
                        "✨ AI 已根据截屏生成 ${replies.size} 条回复，点击输入框自动展示",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    val msg = err ?: "AI 识图失败"
                    ScreenReplyBus.latestError = msg
                    ScreenReplyBus.statusText = "❌ $msg"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
                ScreenReplyBus.notifyUpdated()
                stopSelfClean()
            }
        }.start()
    }

    private fun finishWithError(msg: String) {
        ScreenReplyBus.busy = false
        ScreenReplyBus.latestError = msg
        ScreenReplyBus.statusText = "❌ $msg"
        ScreenReplyBus.unread = true
        ScreenReplyBus.autoOpenFlirt = true
        ScreenReplyBus.notifyUpdated()
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        stopSelfClean()
    }

    private fun releaseCaptureResources() {
        try { virtualDisplay?.release() } catch (_: Throwable) {}
        virtualDisplay = null
        try { imageReader?.close() } catch (_: Throwable) {}
        imageReader = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
    }

    private fun stopSelfClean() {
        releaseCaptureResources()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        releaseCaptureResources()
        // 若服务在抓帧/识图完成前被系统强杀，复位 busy 状态防止键盘永远显示识图中
        if (ScreenReplyBus.busy) {
            ScreenReplyBus.busy = false
            ScreenReplyBus.notifyUpdated()
        }
        super.onDestroy()
    }
}
