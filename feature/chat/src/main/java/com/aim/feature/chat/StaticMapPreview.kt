package com.aim.feature.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.core.common.CoordinateTransform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * 位置消息里的静态底图（微信同款观感）：直接拼瓦片，不显示坐标串。
 *
 * - 输入永远是消息里的 **WGS84** 原始坐标；渲染前临时换算成 GCJ-02，因为底图是高德栅格瓦片。
 *   换算只发生在展示层，不回写消息、不影响转发与导航。
 * - 瓦片复用 [PlaceSource] 的加载器（无 Key、无商业 SDK、带磁盘无关的内存 LRU），
 *   与选点地图同一套数据源，避免两处表现不一致。
 * - 任何一块瓦片失败都只是留白，不阻断气泡渲染；整张底图失败时仍保留标题/地址与跳转能力。
 */
@Composable
fun StaticMapPreview(
    latitude: Double,
    longitude: Double,
    modifier: Modifier = Modifier,
    zoom: Int = MAP_PREVIEW_ZOOM,
) {
    val valid = latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
        !(kotlin.math.abs(latitude) < 1e-6 && kotlin.math.abs(longitude) < 1e-6)
    val fallback = MaterialTheme.colorScheme.surfaceVariant

    if (!valid) {
        Box(modifier.clip(MAP_PREVIEW_SHAPE).background(fallback), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Rounded.LocationOn, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(22.dp),
            )
        }
        return
    }

    val (gcjLat, gcjLon) = CoordinateTransform.wgs84ToGcj02(latitude, longitude)

    BoxWithConstraints(modifier.clip(MAP_PREVIEW_SHAPE).background(fallback)) {
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        val centerX = mapWorldX(gcjLon, zoom)
        val centerY = mapWorldY(gcjLat, zoom)
        val left = centerX - widthDp / 2.0
        val top = centerY - heightDp / 2.0
        val tileCount = 1 shl zoom
        val firstX = floor(left / MAP_TILE_SIZE).toInt()
        val lastX = floor((left + widthDp) / MAP_TILE_SIZE).toInt()
        val firstY = floor(top / MAP_TILE_SIZE).toInt().coerceIn(0, tileCount - 1)
        val lastY = floor((top + heightDp) / MAP_TILE_SIZE).toInt().coerceIn(0, tileCount - 1)

        for (ty in firstY..lastY) {
            for (tx in firstX..lastX) {
                val wrappedX = ((tx % tileCount) + tileCount) % tileCount
                MapPreviewTile(
                    zoom = zoom,
                    x = wrappedX,
                    y = ty,
                    offsetX = (tx * MAP_TILE_SIZE - left).toFloat(),
                    offsetY = (ty * MAP_TILE_SIZE - top).toFloat(),
                )
            }
        }

        // 中心定位针：与微信一致，地图不偏移，针固定在卡片中心。
        Icon(
            Icons.Rounded.LocationOn,
            contentDescription = "位置",
            tint = MapPinColor,
            modifier = Modifier.align(Alignment.Center).size(30.dp),
        )
        Text(
            "© 高德地图",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
            color = Color(0xCC37474F),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 2.dp),
        )
    }
}

@Composable
private fun MapPreviewTile(zoom: Int, x: Int, y: Int, offsetX: Float, offsetY: Float) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, zoom, x, y) {
        value = PlaceSource.loadTile(zoom, x, y)
    }
    val image = bitmap ?: return
    Image(
        bitmap = image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .offset(offsetX.dp, offsetY.dp)
            .size(MAP_TILE_SIZE.dp),
    )
}

private const val MAP_TILE_SIZE = 256.0
private const val MAP_PREVIEW_ZOOM = 16
private val MAP_PREVIEW_SHAPE = RoundedCornerShape(10.dp)
private val MapPinColor = Color(0xFFE64340)

private fun mapWorldX(lon: Double, zoom: Int): Double =
    (lon + 180.0) / 360.0 * (MAP_TILE_SIZE * (1 shl zoom))

private fun mapWorldY(lat: Double, zoom: Int): Double {
    val rad = Math.toRadians(lat.coerceIn(-85.05, 85.05))
    return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * (MAP_TILE_SIZE * (1 shl zoom))
}