/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.markdown.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.util.Base64
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.cosmicide.core.markdown.model.ImageInline
import org.cosmicide.core.markdown.ui.LocalMarkdownBaseDir
import org.cosmicide.core.markdown.ui.LocalMarkdownRootDir
import org.cosmicide.core.markdown.ui.LocalMarkdownTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
private const val MAX_IMAGE_DIMENSION = 2048

private sealed interface DecodedMarkdownMedia {
    data class Raster(val bitmap: ImageBitmap) : DecodedMarkdownMedia
    data class Svg(val markup: String) : DecodedMarkdownMedia
}

private object MarkdownImageCache {
    private val cache = LruCache<String, DecodedMarkdownMedia>(24)

    fun get(key: String): DecodedMarkdownMedia? = synchronized(cache) { cache.get(key) }

    fun put(key: String, media: DecodedMarkdownMedia) {
        synchronized(cache) { cache.put(key, media) }
    }
}

private sealed interface MarkdownImageLoadState {
    data object Loading : MarkdownImageLoadState
    data class Loaded(val media: DecodedMarkdownMedia) : MarkdownImageLoadState
    data object Error : MarkdownImageLoadState
}

/**
 * Resolves a Markdown image reference to a local [File] strictly confined to [rootDir] (or [baseDir]).
 */
internal fun resolveLocalImageFile(
    rawUrl: String,
    baseDir: File?,
    rootDir: File?,
): File? {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("data:", ignoreCase = true)
    ) {
        return null
    }

    val withoutScheme = if (trimmed.startsWith("file://", ignoreCase = true)) {
        trimmed.removePrefix("file://").removePrefix("file:")
    } else {
        trimmed
    }
    val withoutQuery = withoutScheme.substringBefore('?').substringBefore('#')
    val decoded = runCatching { URLDecoder.decode(withoutQuery, Charsets.UTF_8.name()) }
        .getOrDefault(withoutQuery)
        .trim()
    if (decoded.isEmpty()) return null

    val anchor = baseDir ?: rootDir ?: return null
    val confineRoot = runCatching { (rootDir ?: anchor).canonicalFile }.getOrNull() ?: return null
    val candidate = if (File(decoded).isAbsolute) File(decoded) else File(anchor, decoded)
    val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null

    val isWithinRoot = canonical == confineRoot ||
        canonical.path.startsWith(confineRoot.path + File.separator)
    if (!isWithinRoot) return null

    return canonical.takeIf { it.isFile && it.canRead() }
}

private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
    var inSampleSize = 1
    while ((width / inSampleSize) > maxDim || (height / inSampleSize) > maxDim) {
        inSampleSize *= 2
    }
    return inSampleSize.coerceAtLeast(1)
}

private fun decodeSampledBitmap(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val opts = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIMENSION)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

private fun decodeSampledBitmap(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val opts = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIMENSION)
    }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
}

private fun looksLikeSvg(bytes: ByteArray, contentType: String?, url: String): Boolean {
    if (contentType?.contains("svg", ignoreCase = true) == true) return true
    if (url.substringBefore('?').substringBefore('#').endsWith(".svg", ignoreCase = true)) return true
    val prefix = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart()
    return prefix.startsWith("<svg", ignoreCase = true) ||
        (prefix.startsWith("<?xml", ignoreCase = true) && prefix.contains("<svg", ignoreCase = true))
}

private fun decodeDataUri(rawUrl: String): DecodedMarkdownMedia? {
    val commaIdx = rawUrl.indexOf(',')
    if (commaIdx == -1) return null
    val meta = rawUrl.substring(5, commaIdx).lowercase()
    val payload = rawUrl.substring(commaIdx + 1)
    val bytes = if (meta.contains(";base64")) {
        runCatching { Base64.decode(payload, Base64.DEFAULT) }.getOrNull() ?: return null
    } else {
        runCatching { URLDecoder.decode(payload, Charsets.UTF_8.name()).toByteArray(Charsets.UTF_8) }
            .getOrNull() ?: return null
    }
    return if (looksLikeSvg(bytes, meta, rawUrl)) {
        DecodedMarkdownMedia.Svg(String(bytes, Charsets.UTF_8))
    } else {
        decodeSampledBitmap(bytes)?.asImageBitmap()?.let { DecodedMarkdownMedia.Raster(it) }
    }
}

private fun fetchRemoteImageMedia(rawUrl: String): DecodedMarkdownMedia? {
    var currentUrl = rawUrl
    var redirects = 0
    while (redirects < 5) {
        val conn = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return null
        conn.connectTimeout = 10_000
        conn.readTimeout = 12_000
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("User-Agent", "Cosmic-IDE-Markdown/1.0")
        conn.setRequestProperty(
            "Accept",
            "image/avif,image/webp,image/png,image/jpeg,image/gif,image/svg+xml,image/*;q=0.8,*/*;q=0.5"
        )
        try {
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")?.takeIf { it.isNotBlank() } ?: return null
                val resolved = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull() ?: return null
                if (!resolved.startsWith("http://", ignoreCase = true) &&
                    !resolved.startsWith("https://", ignoreCase = true)
                ) {
                    return null
                }
                currentUrl = resolved
                redirects++
                continue
            }
            if (code !in 200..299) return null
            val contentType = conn.contentType
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_IMAGE_BYTES) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            return if (looksLikeSvg(bytes, contentType, currentUrl)) {
                DecodedMarkdownMedia.Svg(String(bytes, Charsets.UTF_8))
            } else {
                decodeSampledBitmap(bytes)?.asImageBitmap()?.let { DecodedMarkdownMedia.Raster(it) }
            }
        } finally {
            conn.disconnect()
        }
    }
    return null
}

internal fun parseSvgIntrinsicSize(markup: String): Pair<Float, Float>? {
    val svgStart = markup.indexOf("<svg", ignoreCase = true)
    if (svgStart == -1) return null
    val svgTagEnd = markup.indexOf('>', svgStart)
    if (svgTagEnd == -1) return null
    val tag = markup.substring(svgStart, svgTagEnd + 1)

    fun parseNumericAttr(name: String): Float? {
        val m = Regex("""\b$name\s*=\s*["']\s*([0-9]+(?:\.[0-9]+)?)(?:px)?\s*["']""", RegexOption.IGNORE_CASE)
            .find(tag) ?: return null
        return m.groupValues[1].toFloatOrNull()?.takeIf { it > 0f }
    }

    val w = parseNumericAttr("width")
    val h = parseNumericAttr("height")
    if (w != null && h != null) return w to h

    val viewBoxMatch = Regex("""\bviewBox\s*=\s*["']\s*[-0-9.]+\s+[-0-9.]+\s+([0-9.]+)\s+([0-9.]+)\s*["']""", RegexOption.IGNORE_CASE)
        .find(tag)
    if (viewBoxMatch != null) {
        val vw = viewBoxMatch.groupValues[1].toFloatOrNull()?.takeIf { it > 0f }
        val vh = viewBoxMatch.groupValues[2].toFloatOrNull()?.takeIf { it > 0f }
        if (vw != null && vh != null) return vw to vh
    }
    return null
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarkdownImage(
    image: ImageInline,
    modifier: Modifier = Modifier,
    linkUrl: String? = null,
    onUrlClick: ((String) -> Unit)? = null,
) {
    val theme = LocalMarkdownTheme.current
    val baseDir = LocalMarkdownBaseDir.current
    val rootDir = LocalMarkdownRootDir.current
    val uriHandler = LocalUriHandler.current

    val cacheKey = remember(image.url, baseDir?.absolutePath, rootDir?.absolutePath) {
        "${image.url}|${baseDir?.absolutePath.orEmpty()}|${rootDir?.absolutePath.orEmpty()}"
    }

    var loadState by remember(cacheKey) {
        val cached = MarkdownImageCache.get(cacheKey)
        mutableStateOf<MarkdownImageLoadState>(
            if (cached != null) MarkdownImageLoadState.Loaded(cached) else MarkdownImageLoadState.Loading
        )
    }
    var showLinkTooltip by remember { mutableStateOf(false) }

    LaunchedEffect(cacheKey) {
        if (loadState is MarkdownImageLoadState.Loaded) return@LaunchedEffect
        loadState = MarkdownImageLoadState.Loading
        val media = withContext(Dispatchers.IO) {
            runCatching {
                val url = image.url.trim()
                when {
                    url.startsWith("data:image/", ignoreCase = true) -> decodeDataUri(url)
                    url.startsWith("http://", ignoreCase = true) ||
                        url.startsWith("https://", ignoreCase = true) -> fetchRemoteImageMedia(url)
                    else -> resolveLocalImageFile(url, baseDir, rootDir)?.let { file ->
                        if (file.extension.equals("svg", ignoreCase = true)) {
                            DecodedMarkdownMedia.Svg(file.readText())
                        } else {
                            decodeSampledBitmap(file)?.asImageBitmap()?.let { DecodedMarkdownMedia.Raster(it) }
                        }
                    }
                }
            }.getOrNull()
        }
        if (media != null) {
            MarkdownImageCache.put(cacheKey, media)
            loadState = MarkdownImageLoadState.Loaded(media)
        } else {
            loadState = MarkdownImageLoadState.Error
        }
    }

    val shape = RoundedCornerShape(8.dp)
    val clickModifier = if (linkUrl != null) {
        Modifier.pointerInput(linkUrl) {
            val longPressTimeout = viewConfiguration.longPressTimeoutMillis.coerceIn(300L, 600L)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val downTime = System.currentTimeMillis()
                var longPressed = false
                var moved = false
                while (true) {
                    val remaining = (longPressTimeout - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        longPressed = true
                        break
                    }
                    val event = withTimeoutOrNull(remaining) {
                        awaitPointerEvent()
                    }
                    if (event == null) {
                        longPressed = true
                        break
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        moved = true
                        break
                    }
                }
                if (longPressed) {
                    showLinkTooltip = true
                    try {
                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val active = event.changes.filter { it.pressed }
                            event.changes.forEach { it.consume() }
                            if (active.isEmpty()) break
                        }
                    } finally {
                        showLinkTooltip = false
                    }
                } else if (!moved) {
                    openMarkdownUrl(linkUrl, onUrlClick, uriHandler)
                }
            }
        }
    } else {
        Modifier
    }

    Column(
        modifier = modifier.then(clickModifier),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showLinkTooltip && linkUrl != null) {
            MarkdownLinkTooltipPopup(
                url = linkUrl,
                onDismiss = { showLinkTooltip = false },
                onOpen = {
                    showLinkTooltip = false
                    openMarkdownUrl(linkUrl, onUrlClick, uriHandler)
                }
            )
        }
        when (val current = loadState) {
            MarkdownImageLoadState.Loading -> {
                Row(
                    modifier = Modifier
                        .clip(shape)
                        .background(theme.colors.codeBackground.copy(alpha = 0.5f))
                        .border(1.dp, theme.colors.tableBorder, shape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = theme.colors.link
                    )
                    Text(
                        text = image.altText.ifBlank { "Loading image…" },
                        style = theme.typography.body.copy(
                            color = theme.colors.text.copy(alpha = 0.7f),
                            fontSize = 12.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            is MarkdownImageLoadState.Loaded -> {
                when (val media = current.media) {
                    is DecodedMarkdownMedia.Raster -> {
                        val bmp = media.bitmap
                        val aspect = (bmp.width.toFloat() / bmp.height.toFloat()).coerceAtLeast(0.05f)
                        val isCompactBadge = bmp.width <= 600 && bmp.height <= 96 && image.widthDp == null
                        val sizeModifier = when {
                            image.widthDp != null && image.heightDp != null ->
                                Modifier
                                    .width(image.widthDp.dp)
                                    .height(image.heightDp.dp)
                            image.widthDp != null ->
                                Modifier
                                    .width(image.widthDp.dp)
                                    .aspectRatio(aspect)
                            isCompactBadge -> {
                                val scaleDivisor = if (bmp.height > 36) 2f else 1f
                                val displayW = (bmp.width / scaleDivisor).coerceAtLeast(20f)
                                val displayH = (bmp.height / scaleDivisor).coerceAtLeast(18f)
                                Modifier
                                    .width(displayW.dp)
                                    .height(displayH.dp)
                            }
                            else ->
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 360.dp)
                                    .aspectRatio(aspect, matchHeightConstraintsFirst = false)
                        }
                        val styledModifier = if (isCompactBadge) {
                            sizeModifier.clip(RoundedCornerShape(4.dp))
                        } else {
                            sizeModifier
                                .clip(shape)
                                .border(1.dp, theme.colors.tableBorder.copy(alpha = 0.6f), shape)
                        }
                        Image(
                            bitmap = bmp,
                            contentDescription = image.altText.ifBlank { image.title },
                            contentScale = ContentScale.Fit,
                            modifier = styledModifier
                        )
                    }

                    is DecodedMarkdownMedia.Svg -> {
                        val intrinsic = remember(media.markup) { parseSvgIntrinsicSize(media.markup) }
                        val svgHtml = remember(media.markup) {
                            "<html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\"/><style>html,body{margin:0;padding:0;background:transparent;display:flex;align-items:center;justify-content:flex-start;}svg{max-width:100%;height:auto;display:block;}</style></head><body>${media.markup}</body></html>"
                        }
                        val isCompactSvg = intrinsic != null && intrinsic.first <= 420f && intrinsic.second <= 48f && image.widthDp == null
                        val svgModifier = when {
                            image.widthDp != null && image.heightDp != null ->
                                Modifier
                                    .width(image.widthDp.dp)
                                    .height(image.heightDp.dp)
                            image.widthDp != null && intrinsic != null ->
                                Modifier
                                    .width(image.widthDp.dp)
                                    .aspectRatio((intrinsic.first / intrinsic.second).coerceAtLeast(0.05f))
                            isCompactSvg ->
                                Modifier
                                    .width(intrinsic.first.dp)
                                    .height(intrinsic.second.dp)
                            intrinsic != null ->
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                                    .aspectRatio((intrinsic.first / intrinsic.second).coerceAtLeast(0.05f))
                            else ->
                                Modifier
                                    .widthIn(min = 24.dp, max = 320.dp)
                                    .heightIn(min = 24.dp, max = 200.dp)
                        }
                        Box(modifier = svgModifier.clip(RoundedCornerShape(4.dp))) {
                            AndroidView(
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        setBackgroundColor(AndroidColor.TRANSPARENT)
                                        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                        settings.javaScriptEnabled = false
                                        settings.allowFileAccess = false
                                        settings.useWideViewPort = false
                                        settings.loadWithOverviewMode = false
                                        isVerticalScrollBarEnabled = false
                                        isHorizontalScrollBarEnabled = false
                                        isClickable = false
                                        isFocusable = false
                                        isLongClickable = false
                                    }
                                },
                                update = { webView ->
                                    if (webView.tag != svgHtml) {
                                        webView.tag = svgHtml
                                        webView.loadDataWithBaseURL(
                                            null,
                                            svgHtml,
                                            "text/html",
                                            Charsets.UTF_8.name(),
                                            null
                                        )
                                    }
                                },
                                modifier = Modifier.matchParentSize()
                            )
                            if (linkUrl != null) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .pointerInput(linkUrl) {
                                            val longPressTimeout = viewConfiguration.longPressTimeoutMillis.coerceIn(300L, 600L)
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                val downTime = System.currentTimeMillis()
                                                var longPressed = false
                                                var moved = false
                                                while (true) {
                                                    val remaining = (longPressTimeout - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
                                                    if (remaining == 0L) {
                                                        longPressed = true
                                                        break
                                                    }
                                                    val event = withTimeoutOrNull(remaining) {
                                                        awaitPointerEvent()
                                                    }
                                                    if (event == null) {
                                                        longPressed = true
                                                        break
                                                    }
                                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                    if (!change.pressed) break
                                                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                                        moved = true
                                                        break
                                                    }
                                                }
                                                if (longPressed) {
                                                    showLinkTooltip = true
                                                    try {
                                                        while (true) {
                                                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                                            val active = event.changes.filter { it.pressed }
                                                            event.changes.forEach { it.consume() }
                                                            if (active.isEmpty()) break
                                                        }
                                                    } finally {
                                                        showLinkTooltip = false
                                                    }
                                                } else if (!moved) {
                                                    openMarkdownUrl(linkUrl, onUrlClick, uriHandler)
                                                }
                                            }
                                        }
                                )
                            }
                        }
                    }
                }
            }

            MarkdownImageLoadState.Error -> {
                val fallbackLabel = image.altText.ifBlank { image.url }
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(theme.colors.codeBackground.copy(alpha = 0.35f))
                        .border(1.dp, theme.colors.tableBorder, shape)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BrokenImage,
                            contentDescription = null,
                            tint = if (linkUrl != null) theme.colors.link else theme.colors.text.copy(alpha = 0.6f),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = fallbackLabel,
                            style = theme.typography.body.copy(
                                color = if (linkUrl != null) theme.colors.link else theme.colors.text.copy(alpha = 0.75f),
                                fontSize = 12.sp
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val caption = image.title?.trim().orEmpty()
        if (caption.isNotEmpty() && loadState is MarkdownImageLoadState.Loaded) {
            Text(
                text = caption,
                style = theme.typography.body.copy(
                    color = theme.colors.text.copy(alpha = 0.65f),
                    fontStyle = FontStyle.Italic,
                    fontSize = 11.5.sp
                )
            )
        }
    }
}

@Composable
internal fun MarkdownLinkTooltipPopup(
    url: String,
    anchorX: Int? = null,
    anchorTopY: Int? = null,
    anchorBottomY: Int? = null,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
) {
    val theme = LocalMarkdownTheme.current
    val density = LocalDensity.current
    val gapPx = with(density) { 8.dp.roundToPx() }
    val marginPx = with(density) { 12.dp.roundToPx() }
    val shape = RoundedCornerShape(8.dp)

    val positionProvider = remember(anchorX, anchorTopY, anchorBottomY, gapPx, marginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val targetCenterX = if (anchorX != null) {
                    anchorBounds.left + anchorX
                } else {
                    anchorBounds.left + anchorBounds.width / 2
                }
                val targetTop = if (anchorTopY != null) {
                    anchorBounds.top + anchorTopY
                } else {
                    anchorBounds.top
                }
                val targetBottom = if (anchorBottomY != null) {
                    anchorBounds.top + anchorBottomY
                } else {
                    anchorBounds.bottom
                }

                val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
                val x = (targetCenterX - popupContentSize.width / 2).coerceIn(marginPx, maxX)

                val aboveY = targetTop - popupContentSize.height - gapPx
                val belowY = targetBottom + gapPx
                val y = if (aboveY >= marginPx) {
                    aboveY
                } else {
                    belowY.coerceAtMost((windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx))
                }
                return IntOffset(x, y)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false)
    ) {
        Surface(
            shape = shape,
            color = theme.editorTheme.gutterBackground,
            shadowElevation = 6.dp,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .border(1.dp, theme.colors.tableBorder, shape)
                .clickable(onClick = onOpen)
        ) {
            Text(
                text = url,
                style = theme.typography.body.copy(
                    color = theme.colors.link,
                    fontSize = 12.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}
