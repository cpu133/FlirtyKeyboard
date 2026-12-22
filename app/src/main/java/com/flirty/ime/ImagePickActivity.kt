package com.flirty.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import java.io.ByteArrayOutputStream

/**
 * 透明相册选图页：使用系统文档/图片选择器（免存储权限）挑选本地截屏，
 * 缩放压缩为 720p JPEG 后发给多模态大模型生成 3 条回复。
 */
class ImagePickActivity : Activity() {

    companion object {
        private const val REQ_PICK_IMAGE = 2002
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_IMAGE)
        } catch (e: Throwable) {
            Toast.makeText(this, "无法打开图片选择器: ${e.message}", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_IMAGE) {
            val uri = if (resultCode == RESULT_OK) data?.data else null
            if (uri != null) {
                processPickedImage(uri)
            } else {
                ScreenReplyBus.busy = false
                ScreenReplyBus.notifyUpdated()
            }
        }
        finish()
        overridePendingTransition(0, 0)
    }

    private fun processPickedImage(uri: Uri) {
        val appCtx = applicationContext
        ScreenReplyBus.busy = true
        ScreenReplyBus.latestError = null
        ScreenReplyBus.notifyUpdated()
        Toast.makeText(appCtx, "🖼️ 已选图，AI 识图思考中…", Toast.LENGTH_SHORT).show()

        Thread {
            val base64 = decodeAndCompressToBase64(appCtx, uri)
            if (base64.isNullOrEmpty()) {
                mainHandler.post {
                    ScreenReplyBus.busy = false
                    ScreenReplyBus.latestError = "图片读取失败"
                    ScreenReplyBus.notifyUpdated()
                    Toast.makeText(appCtx, "图片读取失败，请重新选择", Toast.LENGTH_LONG).show()
                }
                return@Thread
            }

            val cfg = AiClient.loadConfig(appCtx)
            val (replies, err) = AiClient.generateRepliesFromImage(cfg, base64)
            mainHandler.post {
                ScreenReplyBus.busy = false
                if (replies.isNotEmpty()) {
                    ScreenReplyBus.latestReplies = replies
                    ScreenReplyBus.latestError = null
                    Toast.makeText(
                        appCtx,
                        "✨ AI 已根据图片生成 ${replies.size} 条回复，点开「撩」查看",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    ScreenReplyBus.latestError = err ?: "AI 识图失败"
                    Toast.makeText(appCtx, err ?: "AI 识图失败，请重试", Toast.LENGTH_LONG).show()
                }
                ScreenReplyBus.notifyUpdated()
            }
        }.start()
    }

    private fun decodeAndCompressToBase64(ctx: android.content.Context, uri: Uri): String? = try {
        val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, optsBounds) }
        val origW = optsBounds.outWidth
        val origH = optsBounds.outHeight
        if (origW <= 0 || origH <= 0) return null

        val maxDim = 960
        var sample = 1
        while (origW / sample > maxDim * 2 || origH / sample > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        val maxW = 720
        val scaled = if (decoded.width > maxW) {
            val targetH = (decoded.height.toFloat() * maxW / decoded.width).toInt().coerceAtLeast(1)
            val b = Bitmap.createScaledBitmap(decoded, maxW, targetH, true)
            if (b !== decoded) decoded.recycle()
            b
        } else {
            decoded
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, baos)
        scaled.recycle()
        Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    } catch (_: Throwable) {
        null
    }
}
