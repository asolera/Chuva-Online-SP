package com.example.chuvaradar.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Representa um frame anunciado pela API pública do RainViewer (weather-maps.json).
 */
data class RainViewerManifestFrame(
    val timestampSeconds: Long,
    val path: String
)

data class RainViewerManifest(
    val host: String,
    val generatedSeconds: Long,
    val pastFrames: List<RainViewerManifestFrame>
)

/**
 * Matemática Slippy Map / Web Mercator (EPSG:3857) pura para alinhamento de tiles
 * do RainViewer e OpenStreetMap em qualquer janela geográfica do Estado de São Paulo.
 */
object RainViewerTileMath {

    data class TileCoverage(
        val zoom: Int,
        val minTileX: Int,
        val maxTileX: Int,
        val minTileY: Int,
        val maxTileY: Int,
        val leftTileFloat: Double,
        val rightTileFloat: Double,
        val topTileFloat: Double,
        val bottomTileFloat: Double
    )

    fun lonToTileXFloat(lon: Double, zoom: Int): Double {
        val n = (1 shl zoom).toDouble()
        return ((lon + 180.0) / 360.0) * n
    }

    fun latToTileYFloat(lat: Double, zoom: Int): Double {
        val clampedLat = lat.coerceIn(-85.0511, 85.0511)
        val rad = Math.toRadians(clampedLat)
        val n = (1 shl zoom).toDouble()
        val mercatorY = ln(tan(rad) + 1.0 / cos(rad))
        return ((1.0 - mercatorY / PI) / 2.0) * n
    }

    fun computeCoverage(bounds: RadarGeoBounds, zoom: Int): TileCoverage {
        val maxIndex = (1 shl zoom) - 1
        val leftF = lonToTileXFloat(bounds.minLon, zoom)
        val rightF = lonToTileXFloat(bounds.maxLon, zoom)
        val topF = latToTileYFloat(bounds.maxLat, zoom)
        val bottomF = latToTileYFloat(bounds.minLat, zoom)

        val minTx = floor(leftF).toInt().coerceIn(0, maxIndex)
        val maxTx = floor(rightF).toInt().coerceIn(minTx, maxIndex)
        val minTy = floor(topF).toInt().coerceIn(0, maxIndex)
        val maxTy = floor(bottomF).toInt().coerceIn(minTy, maxIndex)

        return TileCoverage(
            zoom = zoom,
            minTileX = minTx,
            maxTileX = maxTx,
            minTileY = minTy,
            maxTileY = maxTy,
            leftTileFloat = leftF,
            rightTileFloat = rightF,
            topTileFloat = topF,
            bottomTileFloat = bottomF
        )
    }

    /**
     * Monta a URL oficial compatível com a política RainViewer 2025/2026:
     * zoom máximo 7, tamanho 512px, paleta Universal Blue (2), suavização ativa (1_0).
     */
    fun buildRadarTileUrl(host: String, path: String, zoom: Int, tileX: Int, tileY: Int): String {
        val safeZoom = zoom.coerceIn(1, 7)
        val cleanHost = host.trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return "$cleanHost$cleanPath/512/$safeZoom/$tileX/$tileY/2/1_0.png"
    }

    /**
     * Faz parse do manifesto público https://api.rainviewer.com/public/weather-maps.json.
     */
    fun parseWeatherMapsManifest(jsonText: String): RainViewerManifest? {
        return try {
            val root = JSONObject(jsonText)
            val host = root.optString("host", "https://tilecache.rainviewer.com")
                .ifBlank { "https://tilecache.rainviewer.com" }
            val generated = root.optLong("generated", 0L)
            val radarObj = root.optJSONObject("radar") ?: return null
            val pastArray = radarObj.optJSONArray("past") ?: return null

            val frames = mutableListOf<RainViewerManifestFrame>()
            for (i in 0 until pastArray.length()) {
                val item = pastArray.optJSONObject(i) ?: continue
                val time = item.optLong("time", 0L)
                val path = item.optString("path", "").trim()
                if (time > 0L && path.isNotBlank()) {
                    frames.add(RainViewerManifestFrame(time, path))
                }
            }
            if (frames.isEmpty()) return null
            RainViewerManifest(
                host = host,
                generatedSeconds = generated,
                pastFrames = frames.sortedBy { it.timestampSeconds }
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Provedor de frames de radar ao vivo via RainViewer Public Weather Maps API
 * (a mesma camada de radar utilizada em radarmeteorologico.com.br/mapa) e de
 * mapas base dinâmicos OpenStreetMap / CartoDB para cidades paulistas fora dos 36km da USP.
 */
class RainViewerProvider(
    context: Context,
    private val httpClient: OkHttpClient
) {
    companion object {
        private const val TAG = "RainViewerProvider"
        private const val MANIFEST_URL = "https://api.rainviewer.com/public/weather-maps.json"
        private const val RADAR_ZOOM = 7
        private const val RADAR_TILE_PX = 512
        private const val OUTPUT_RADAR_PX = 640
        private const val BASEMAP_ZOOM = 10
        private const val BASEMAP_TILE_PX = 256
        private const val OUTPUT_BASEMAP_PX = 640
        private const val MAX_FRAMES = 10
    }

    private val radarTileCacheDir = File(context.cacheDir, "rainviewer_tiles_v1").apply { mkdirs() }
    private val basemapCacheDir = File(context.cacheDir, "sp_city_basemaps_v1").apply { mkdirs() }
    private val spTimeZone = TimeZone.getTimeZone("America/Sao_Paulo")

    /**
     * Baixa os últimos frames do RainViewer (até 10 quadros, ~90 min até o momento atual)
     * e recorta cada quadro exatamente na projeção Web Mercator de [bounds].
     */
    fun fetchRadarFrames(bounds: RadarGeoBounds): List<RadarScanFrame> {
        val manifestRequest = Request.Builder()
            .url(MANIFEST_URL)
            .header("Accept", "application/json")
            .header("User-Agent", "ChuvaRadarSP/1.0 (Android)")
            .build()

        val manifestJson = httpClient.newCall(manifestRequest).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} ao consultar RainViewer.")
            }
            resp.body?.string() ?: throw IllegalStateException("Manifesto RainViewer vazio.")
        }

        val manifest = RainViewerTileMath.parseWeatherMapsManifest(manifestJson)
            ?: throw IllegalStateException("Não foi possível interpretar o manifesto RainViewer.")

        val selected = manifest.pastFrames.takeLast(MAX_FRAMES)
        val coverage = RainViewerTileMath.computeCoverage(bounds, RADAR_ZOOM)
        val nowMillis = System.currentTimeMillis()
        val hhmmFmt = SimpleDateFormat("HH:mm", Locale("pt", "BR")).apply { timeZone = spTimeZone }
        val fullFmt = SimpleDateFormat("dd/MM/yyyy 'às' HH:mm", Locale("pt", "BR")).apply { timeZone = spTimeZone }

        val frames = mutableListOf<RadarScanFrame>()
        selected.forEachIndexed { idx, entry ->
            val frameBitmap = composeRadarBitmapForFrame(
                host = manifest.host,
                path = entry.path,
                coverage = coverage
            )
            val tsMillis = entry.timestampSeconds * 1000L
            val ageMinutes = ((nowMillis - tsMillis) / 60000L).coerceAtLeast(0L)
            val isOutdated = ageMinutes > 60L
            val sampleTileUrl = RainViewerTileMath.buildRadarTileUrl(
                host = manifest.host,
                path = entry.path,
                zoom = RADAR_ZOOM,
                tileX = coverage.minTileX,
                tileY = coverage.minTileY
            )

            frames.add(
                RadarScanFrame(
                    frameIndex = idx + 1,
                    url = sampleTileUrl,
                    timestampText = hhmmFmt.format(Date(tsMillis)),
                    timestampMillis = tsMillis,
                    bitmap = frameBitmap,
                    isOutdated = isOutdated,
                    fullDateTimeText = fullFmt.format(Date(tsMillis)),
                    dataAgeDescription = RadarTimestampParser.formatDataAgeDescription(ageMinutes)
                )
            )
        }

        pruneOldTileCache()
        return frames
    }

    /**
     * Carrega (ou gera e coloca em cache) os mapas base OSM Padrão e Dark para cidades paulistas
     * fora da área embutida de 36km da Grande São Paulo.
     */
    fun fetchOrGetCityBasemaps(bounds: RadarGeoBounds): Pair<Bitmap?, Bitmap?> {
        val key = String.format(
            Locale.US,
            "%.3f_%.3f_%.3f_%.3f",
            bounds.minLat,
            bounds.maxLat,
            bounds.minLon,
            bounds.maxLon
        )
        val standard = loadOrBuildBasemap(key = "${key}_std", bounds = bounds, dark = false)
        val dark = loadOrBuildBasemap(key = "${key}_dark", bounds = bounds, dark = true)
        return Pair(standard, dark)
    }

    private fun composeRadarBitmapForFrame(
        host: String,
        path: String,
        coverage: RainViewerTileMath.TileCoverage
    ): Bitmap? {
        val tilesX = coverage.maxTileX - coverage.minTileX + 1
        val tilesY = coverage.maxTileY - coverage.minTileY + 1
        val mosaicW = tilesX * RADAR_TILE_PX
        val mosaicH = tilesY * RADAR_TILE_PX

        val mosaic = Bitmap.createBitmap(mosaicW, mosaicH, Bitmap.Config.ARGB_8888)
        val mosaicCanvas = Canvas(mosaic)
        var anyTileLoaded = false

        val pathKey = path.replace(Regex("[^a-zA-Z0-9_-]"), "_")

        for (ty in coverage.minTileY..coverage.maxTileY) {
            for (tx in coverage.minTileX..coverage.maxTileX) {
                val url = RainViewerTileMath.buildRadarTileUrl(host, path, coverage.zoom, tx, ty)
                val cacheFile = File(radarTileCacheDir, "rv_${pathKey}_${coverage.zoom}_${tx}_${ty}.png")
                val tileBmp = downloadOrReadCachedBitmap(url, cacheFile)
                if (tileBmp != null) {
                    anyTileLoaded = true
                    val destX = ((tx - coverage.minTileX) * RADAR_TILE_PX).toFloat()
                    val destY = ((ty - coverage.minTileY) * RADAR_TILE_PX).toFloat()
                    mosaicCanvas.drawBitmap(tileBmp, destX, destY, null)
                    tileBmp.recycle()
                }
            }
        }

        if (!anyTileLoaded) {
            mosaic.recycle()
            return null
        }

        val cropped = cropAndScaleMosaic(
            mosaic = mosaic,
            coverage = coverage,
            tilePx = RADAR_TILE_PX,
            outputSize = OUTPUT_RADAR_PX
        )
        mosaic.recycle()
        return cropped
    }

    private fun loadOrBuildBasemap(
        key: String,
        bounds: RadarGeoBounds,
        dark: Boolean
    ): Bitmap? {
        val outFile = File(basemapCacheDir, "bm_$key.jpg")
        if (outFile.exists()) {
            BitmapFactory.decodeFile(outFile.absolutePath)?.let { return it }
        }

        return try {
            val coverage = RainViewerTileMath.computeCoverage(bounds, BASEMAP_ZOOM)
            val tilesX = (coverage.maxTileX - coverage.minTileX + 1).coerceAtMost(6)
            val tilesY = (coverage.maxTileY - coverage.minTileY + 1).coerceAtMost(6)
            val mosaic = Bitmap.createBitmap(
                tilesX * BASEMAP_TILE_PX,
                tilesY * BASEMAP_TILE_PX,
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(mosaic)
            var loadedCount = 0

            for (dy in 0 until tilesY) {
                val ty = coverage.minTileY + dy
                for (dx in 0 until tilesX) {
                    val tx = coverage.minTileX + dx
                    val url = if (dark) {
                        "https://a.basemaps.cartocdn.com/dark_all/${coverage.zoom}/$tx/$ty.png"
                    } else {
                        "https://tile.openstreetmap.org/${coverage.zoom}/$tx/$ty.png"
                    }
                    val tileBmp = downloadBitmapDirect(url)
                    if (tileBmp != null) {
                        loadedCount++
                        canvas.drawBitmap(
                            tileBmp,
                            (dx * BASEMAP_TILE_PX).toFloat(),
                            (dy * BASEMAP_TILE_PX).toFloat(),
                            null
                        )
                        tileBmp.recycle()
                    }
                }
            }

            if (loadedCount == 0) {
                mosaic.recycle()
                return null
            }

            val result = cropAndScaleMosaic(
                mosaic = mosaic,
                coverage = coverage,
                tilePx = BASEMAP_TILE_PX,
                outputSize = OUTPUT_BASEMAP_PX
            )
            mosaic.recycle()

            try {
                FileOutputStream(outFile).use { fos ->
                    result.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                }
            } catch (_: Exception) {
                // ignora falha de escrita em cache
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Aviso ao montar mapa base dinâmico ($key): ${e.message}")
            null
        }
    }

    private fun cropAndScaleMosaic(
        mosaic: Bitmap,
        coverage: RainViewerTileMath.TileCoverage,
        tilePx: Int,
        outputSize: Int
    ): Bitmap {
        val srcLeft = ((coverage.leftTileFloat - coverage.minTileX) * tilePx).toInt()
            .coerceIn(0, mosaic.width - 1)
        val srcRight = ((coverage.rightTileFloat - coverage.minTileX) * tilePx).toInt()
            .coerceIn(srcLeft + 1, mosaic.width)
        val srcTop = ((coverage.topTileFloat - coverage.minTileY) * tilePx).toInt()
            .coerceIn(0, mosaic.height - 1)
        val srcBottom = ((coverage.bottomTileFloat - coverage.minTileY) * tilePx).toInt()
            .coerceIn(srcTop + 1, mosaic.height)

        val output = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(
            mosaic,
            Rect(srcLeft, srcTop, srcRight, srcBottom),
            RectF(0f, 0f, outputSize.toFloat(), outputSize.toFloat()),
            paint
        )
        return output
    }

    private fun downloadOrReadCachedBitmap(url: String, cacheFile: File): Bitmap? {
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            BitmapFactory.decodeFile(cacheFile.absolutePath)?.let { return it }
        }
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "ChuvaRadarSP/1.0 (Android)")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Tile RainViewer HTTP ${resp.code}: $url")
                    return null
                }
                val bytes = resp.body?.bytes() ?: return null
                if (bytes.isEmpty()) return null
                try {
                    FileOutputStream(cacheFile).use { it.write(bytes) }
                } catch (_: Exception) {
                    // ignora falha de escrita
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Erro ao baixar tile RainViewer ($url): ${e.message}")
            null
        }
    }

    private fun downloadBitmapDirect(url: String): Bitmap? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "ChuvaRadarSP/1.0 (Android; contact: radar-sp-app)")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun pruneOldTileCache() {
        try {
            val cutoff = System.currentTimeMillis() - 3 * 60 * 60 * 1000L // 3 horas
            radarTileCacheDir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        } catch (_: Exception) {
            // ignora limpeza
        }
    }
}
