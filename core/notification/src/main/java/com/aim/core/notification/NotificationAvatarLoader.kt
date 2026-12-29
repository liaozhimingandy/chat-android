package com.aim.core.notification

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.aim.core.common.AimRuntimeConfig
import com.aim.core.common.MediaUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 为系统通知加载发送者头像（通知栏大图标）。
 *
 * 通知模块不引入图片框架，直接用 OkHttp 拉取小尺寸头像并做内存 LRU 缓存：
 * 同一发送者连续发消息时直接命中缓存；首次网络请求限制在 800ms 内，超时不影响通知及时弹出。
 * 头像地址通过 [MediaUrl.resolve] 处理 SDK 返回的相对路径 / 内网历史地址，与聊天页头像保持一致。
 */
@Singleton
class NotificationAvatarLoader @Inject constructor() {
    private val client = OkHttpClient.Builder()
        .connectTimeout(500, TimeUnit.MILLISECONDS)
        .readTimeout(500, TimeUnit.MILLISECONDS)
        .callTimeout(800, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun load(rawUrl: String?, sizePx: Int = 128): Bitmap? = withContext(Dispatchers.IO) {
        val raw = rawUrl.orEmpty().trim()
        if (raw.isBlank()) return@withContext null
        val url = MediaUrl.resolve(raw, AimRuntimeConfig.mediaBaseUrl)
        if (url.isBlank()) return@withContext null
        cache.get(url)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val bitmap = runCatching {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "image/*")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val bytes = response.body?.bytes() ?: return@use null
                if (bytes.isEmpty()) return@use null
                decodeAvatar(bytes, sizePx)
            }
        }.getOrNull() ?: return@withContext null
        cache.put(url, bitmap)
        bitmap
    }

    private fun decodeAvatar(bytes: ByteArray, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val target = sizePx.coerceAtLeast(64) * 2
        while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}