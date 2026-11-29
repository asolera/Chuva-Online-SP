package com.example.chuvaradar.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.chuvaradar.engine.RadarAnalysisEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class RadarUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isSwitchingSource: Boolean = false,
    val isSwitchingDistrictSource: Boolean = false,
    val radarSource: RadarSource = RadarSource.IAG_USP,
    val districtRadarSource: RadarSource = RadarSource.IAG_USP,
    val districtTimestampText: String = "",
    val preferredRadarSource: RadarSource = RadarSource.IAG_USP,
    val radarBounds: RadarGeoBounds = RadarGeoBounds.USP_36KM,
    val isOutsideUspCoverage: Boolean = false,
    val sourceNoticeMessage: String? = null,
    val customStandardBasemap: Bitmap? = null,
    val customDarkBasemap: Bitmap? = null,
    val frames: List<RadarScanFrame> = emptyList(),
    val activeFrameIndex: Int = 0,
    val nowcast: NowcastEstimate? = null,
    val cityCoverage: CityRainCoverage? = null,
    val districtStatuses: List<DistrictRainStatus> = emptyList(),
    val activeAddress: UserSavedAddress? = null,
    val lastUpdateTime: Long = 0L,
    val errorMessage: String? = null,
    val isDataOutdated: Boolean = false,
    val dataAgeMinutes: Long = 0L,
    val dataAgeDescription: String = "",
    val outdatedWarningMessage: String? = null
)

class RadarRepository(
    private val context: Context,
    private val preferencesDataStore: UserPreferencesDataStore
) {
    companion object {
        private const val TAG = "RadarRepository"
        private const val CHUVA_ONLINE_URL = "https://www.chuvaonline.iag.usp.br/animacao_36km.php"
        private const val BASE_IMAGE_LOOP_URL = "https://www.starnet.iag.usp.br/img_starnet/Radar_USP/pelletron_36km/loop/36km_loop_"

        @Volatile
        private var instance: RadarRepository? = null

        fun getInstance(context: Context): RadarRepository {
            return instance ?: synchronized(this) {
                instance ?: RadarRepository(
                    context.applicationContext,
                    UserPreferencesDataStore(context.applicationContext)
                ).also { instance = it }
            }
        }
    }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val rainViewerProvider = RainViewerProvider(context, httpClient)

    private val _uiState = MutableStateFlow(RadarUiState(isLoading = true))
    val uiState: StateFlow<RadarUiState> = _uiState.asStateFlow()

    private val cacheDir = File(context.cacheDir, "radar_frames").apply { mkdirs() }

    /**
     * Altera a fonte de radar desejada pelo usuário (IAG-USP padrão ou RainViewer).
     * Se o endereço ativo estiver fora do raio de 36km da USP, explica o limite e mantém RainViewer.
     */
    suspend fun switchRadarSource(requestedSource: RadarSource): Result<NowcastEstimate> = withContext(Dispatchers.IO) {
        val activeAddress = _uiState.value.activeAddress ?: preferencesDataStore.getActiveAddress()
        val isInsideUsp = RadarGeoBounds.USP_36KM.contains(activeAddress.latitude, activeAddress.longitude)

        if (requestedSource == RadarSource.IAG_USP && !isInsideUsp) {
            val cityLabel = activeAddress.municipalityName ?: activeAddress.label
            _uiState.value = _uiState.value.copy(
                sourceNoticeMessage = "$cityLabel está fora do raio de 36km do radar IAG-USP. Mantendo o radar RainViewer (Estado de SP)."
            )
            val currentNowcast = _uiState.value.nowcast
            return@withContext if (currentNowcast != null) {
                Result.success(currentNowcast)
            } else {
                refreshRadar(showLoadingIndicator = false, requestedSourceOverride = RadarSource.RAINVIEWER)
            }
        }

        _uiState.value = _uiState.value.copy(
            preferredRadarSource = requestedSource,
            isSwitchingSource = true,
            sourceNoticeMessage = null,
            errorMessage = null
        )

        refreshRadar(showLoadingIndicator = false, requestedSourceOverride = requestedSource)
    }

    /**
     * Alterna a fonte de radar utilizada no mapa "Distritos SP" (IAG-USP 36km <-> RainViewer).
     * Se o endereço ativo estiver dentro da Grande SP, sincroniza também o radar principal.
     * Caso o usuário esteja monitorando outra cidade paulista fora dos 36km, atualiza
     * exclusivamente a camada dos 96 distritos da capital usando a fonte escolhida.
     */
    suspend fun switchDistrictRadarSource(requestedSource: RadarSource): Result<NowcastEstimate?> = withContext(Dispatchers.IO) {
        val activeAddress = _uiState.value.activeAddress ?: preferencesDataStore.getActiveAddress()
        val isInsideUsp = RadarGeoBounds.USP_36KM.contains(activeAddress.latitude, activeAddress.longitude)

        if (isInsideUsp) {
            return@withContext switchRadarSource(requestedSource).map { it }
        }

        _uiState.value = _uiState.value.copy(
            isSwitchingDistrictSource = true,
            districtRadarSource = requestedSource,
            errorMessage = null
        )

        try {
            val (statuses, timestamp) = computeCapitalDistrictStatuses(requestedSource)
            _uiState.value = _uiState.value.copy(
                isSwitchingDistrictSource = false,
                districtRadarSource = requestedSource,
                districtTimestampText = timestamp,
                districtStatuses = statuses
            )
            Result.success(_uiState.value.nowcast)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Erro ao alternar fonte dos distritos: ${e.message}", e)
            val sourceLabel = if (requestedSource == RadarSource.IAG_USP) "IAG-USP" else "RainViewer"
            _uiState.value = _uiState.value.copy(
                isSwitchingDistrictSource = false,
                errorMessage = "Falha ao atualizar distritos com $sourceLabel: ${e.localizedMessage ?: "Erro de conexão"}"
            )
            Result.failure(e)
        }
    }

    private fun computeCapitalDistrictStatuses(source: RadarSource): Pair<List<DistrictRainStatus>, String> {
        val capitalBounds = RadarGeoBounds.USP_36KM
        val capitalFrames = when (source) {
            RadarSource.IAG_USP -> fetchIagUspFrames()
            RadarSource.RAINVIEWER -> rainViewerProvider.fetchRadarFrames(capitalBounds)
        }
        val latestBitmap = capitalFrames.lastOrNull()?.bitmap
            ?: throw IllegalStateException(
                if (source == RadarSource.IAG_USP) {
                    "Não foi possível carregar as imagens do radar IAG-USP para os distritos."
                } else {
                    "Não foi possível carregar as imagens do radar RainViewer para os distritos."
                }
            )
        val motion = RadarAnalysisEngine.estimateMotionVector(
            frames = capitalFrames,
            source = source,
            bounds = capitalBounds
        )
        val spDistricts = OpenStreetMapProvider.getDistricts(context)
        val statuses = RadarAnalysisEngine.computeDistrictStatuses(
            bitmap = latestBitmap,
            customDistricts = spDistricts,
            motionVector = motion,
            source = source,
            bounds = capitalBounds
        )
        val timestamp = capitalFrames.lastOrNull()?.timestampText ?: ""
        return Pair(statuses, timestamp)
    }

    suspend fun refreshRadar(
        showLoadingIndicator: Boolean = false,
        requestedSourceOverride: RadarSource? = null
    ): Result<NowcastEstimate> = withContext(Dispatchers.IO) {
        try {
            val activeAddress = preferencesDataStore.getActiveAddress()
            val isInsideUsp = RadarGeoBounds.USP_36KM.contains(activeAddress.latitude, activeAddress.longitude)
            val preferred = requestedSourceOverride ?: _uiState.value.preferredRadarSource

            val effectiveSource: RadarSource
            val effectiveBounds: RadarGeoBounds
            val autoNotice: String?

            if (isInsideUsp) {
                effectiveSource = preferred
                effectiveBounds = RadarGeoBounds.USP_36KM
                autoNotice = null
            } else {
                effectiveSource = RadarSource.RAINVIEWER
                effectiveBounds = RadarGeoBounds.forCenter(
                    centerLat = activeAddress.latitude,
                    centerLon = activeAddress.longitude,
                    halfSpanKm = 55.0
                )
                val cityLabel = activeAddress.municipalityName ?: activeAddress.label
                autoNotice = "Exibindo radar RainViewer para $cityLabel (fora do alcance de 36km do IAG-USP)."
            }

            _uiState.value = _uiState.value.copy(
                isLoading = showLoadingIndicator,
                isRefreshing = !showLoadingIndicator,
                errorMessage = null
            )

            // Carrega frames conforme fonte efetiva
            val frames: List<RadarScanFrame> = when (effectiveSource) {
                RadarSource.IAG_USP -> fetchIagUspFrames()
                RadarSource.RAINVIEWER -> rainViewerProvider.fetchRadarFrames(effectiveBounds)
            }

            val latestBitmap = frames.lastOrNull()?.bitmap
                ?: throw IllegalStateException(
                    if (effectiveSource == RadarSource.IAG_USP) {
                        "Não foi possível carregar as imagens do radar IAG-USP."
                    } else {
                        "Não foi possível carregar as imagens do radar RainViewer."
                    }
                )

            // Para cidades paulistas fora dos 36km da Grande SP, busca/carrega mapa base OSM dinâmico
            val (customStdBasemap, customDarkBasemap) = if (!isInsideUsp) {
                rainViewerProvider.fetchOrGetCityBasemaps(effectiveBounds)
            } else {
                Pair(null, null)
            }

            // Avalia se as imagens estão desatualizadas (> 1 hora)
            val latestFrame = frames.lastOrNull()
            val isDataOutdated = latestFrame?.isOutdated == true
            val dataAgeMinutes = latestFrame?.timestampMillis?.let {
                ((System.currentTimeMillis() - it) / 60000L).coerceAtLeast(0L)
            } ?: 0L
            val dataAgeDescription = latestFrame?.dataAgeDescription?.ifBlank {
                RadarTimestampParser.formatDataAgeDescription(dataAgeMinutes)
            } ?: RadarTimestampParser.formatDataAgeDescription(dataAgeMinutes)
            val fullScanDateTime = latestFrame?.fullDateTimeText?.ifBlank {
                latestFrame.timestampText
            } ?: ""

            val outdatedMessage = if (isDataOutdated) {
                val srcLabel = if (effectiveSource == RadarSource.IAG_USP) "IAG-USP" else "RainViewer"
                "Imagens do radar $srcLabel desatualizadas há $dataAgeDescription (captura de $fullScanDateTime). O servidor do radar está com atraso de transmissão."
            } else null

            val cityCoverage = RadarAnalysisEngine.computeCityCoverage(latestBitmap, source = effectiveSource)
            val motion = RadarAnalysisEngine.estimateMotionVector(
                frames = frames,
                source = effectiveSource,
                bounds = effectiveBounds
            )

            // Distritos oficiais de SP (sempre cobrindo a capital / USP 36km)
            val districtSource: RadarSource
            val districtTimestamp: String
            val districtStatuses: List<DistrictRainStatus>
            if (isInsideUsp) {
                val spDistricts = OpenStreetMapProvider.getDistricts(context)
                districtStatuses = RadarAnalysisEngine.computeDistrictStatuses(
                    bitmap = latestBitmap,
                    customDistricts = spDistricts,
                    motionVector = motion,
                    source = effectiveSource,
                    bounds = effectiveBounds
                )
                districtSource = effectiveSource
                districtTimestamp = latestFrame?.timestampText ?: ""
            } else {
                districtSource = _uiState.value.districtRadarSource
                val existingStatuses = _uiState.value.districtStatuses
                val computed = runCatching { computeCapitalDistrictStatuses(districtSource) }.getOrNull()
                districtStatuses = computed?.first ?: existingStatuses
                districtTimestamp = computed?.second ?: _uiState.value.districtTimestampText
            }

            val nowcast = RadarAnalysisEngine.computeNowcast(
                frames = frames,
                userLat = activeAddress.latitude,
                userLon = activeAddress.longitude,
                addressLabel = activeAddress.label,
                isOutdated = isDataOutdated,
                dataAgeMinutes = dataAgeMinutes,
                dataAgeDescription = dataAgeDescription,
                fullScanDateTimeText = fullScanDateTime,
                source = effectiveSource,
                bounds = effectiveBounds
            )

            _uiState.value = RadarUiState(
                isLoading = false,
                isRefreshing = false,
                isSwitchingSource = false,
                isSwitchingDistrictSource = false,
                radarSource = effectiveSource,
                districtRadarSource = districtSource,
                districtTimestampText = districtTimestamp,
                preferredRadarSource = preferred,
                radarBounds = effectiveBounds,
                isOutsideUspCoverage = !isInsideUsp,
                sourceNoticeMessage = autoNotice,
                customStandardBasemap = customStdBasemap,
                customDarkBasemap = customDarkBasemap,
                frames = frames,
                activeFrameIndex = frames.size - 1,
                nowcast = nowcast,
                cityCoverage = cityCoverage,
                districtStatuses = districtStatuses,
                activeAddress = activeAddress,
                lastUpdateTime = System.currentTimeMillis(),
                errorMessage = null,
                isDataOutdated = isDataOutdated,
                dataAgeMinutes = dataAgeMinutes,
                dataAgeDescription = dataAgeDescription,
                outdatedWarningMessage = outdatedMessage
            )

            Result.success(nowcast)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Erro ao atualizar radar: ${e.message}", e)
            val sourceLabel = if ((requestedSourceOverride ?: _uiState.value.radarSource) == RadarSource.IAG_USP) {
                "radar IAG-USP"
            } else {
                "radar RainViewer"
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isRefreshing = false,
                isSwitchingSource = false,
                errorMessage = "Falha ao conectar com $sourceLabel: ${e.localizedMessage ?: "Erro de conexão"}"
            )
            Result.failure(e)
        }
    }

    suspend fun updateActiveAddress(address: UserSavedAddress) = withContext(Dispatchers.IO) {
        preferencesDataStore.saveActiveAddress(address)
        val currentState = _uiState.value
        val wasOutsideUsp = currentState.isOutsideUspCoverage
        val isNowInsideUsp = RadarGeoBounds.USP_36KM.contains(address.latitude, address.longitude)

        // Se saiu ou entrou na área de 36km da USP, ou está em outra cidade fora da caixa atual,
        // recarrega o radar para a nova janela geográfica / fonte apropriada.
        val needsViewportReload = currentState.frames.isEmpty() ||
            (wasOutsideUsp != !isNowInsideUsp) ||
            (!isNowInsideUsp && !currentState.radarBounds.contains(address.latitude, address.longitude)) ||
            (!isNowInsideUsp)

        if (needsViewportReload) {
            // Ao voltar para a Grande SP, restaura a fonte preferida (padrão IAG-USP)
            refreshRadar(
                showLoadingIndicator = false,
                requestedSourceOverride = if (isNowInsideUsp) currentState.preferredRadarSource else RadarSource.RAINVIEWER
            )
        } else {
            val latestFrame = currentState.frames.lastOrNull()
            val isOutdated = currentState.isDataOutdated || (latestFrame?.isOutdated == true)
            val nowcast = RadarAnalysisEngine.computeNowcast(
                frames = currentState.frames,
                userLat = address.latitude,
                userLon = address.longitude,
                addressLabel = address.label,
                isOutdated = isOutdated,
                dataAgeMinutes = currentState.dataAgeMinutes,
                dataAgeDescription = currentState.dataAgeDescription,
                fullScanDateTimeText = latestFrame?.fullDateTimeText ?: latestFrame?.timestampText ?: "",
                source = currentState.radarSource,
                bounds = currentState.radarBounds
            )
            _uiState.value = currentState.copy(
                activeAddress = address,
                nowcast = nowcast
            )
        }
    }

    fun setActiveFrame(index: Int) {
        val count = _uiState.value.frames.size
        if (count > 0 && index in 0 until count) {
            _uiState.value = _uiState.value.copy(activeFrameIndex = index)
        }
    }

    private fun fetchIagUspFrames(): List<RadarScanFrame> {
        // 1. Consulta a página do IAG para obter total de frames e timestamp da legenda
        val pageInfo = fetchPageMetadata()
        val numFrames = pageInfo.numLayers.coerceIn(5, 12)

        // 2. Faz download dos frames e extrai data/hora real de cada imagem
        val frames = mutableListOf<RadarScanFrame>()
        val dateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
        val baseTime = System.currentTimeMillis()

        for (i in 1..numFrames) {
            val imageUrl = "$BASE_IMAGE_LOOP_URL$i.png"
            val result = downloadOrGetCachedBitmap(
                frameIndex = i,
                url = imageUrl,
                htmlLegenda = if (i == numFrames) pageInfo.latestTimestampText else null
            )

            val parsed = result.parsedTimestamp
            val frameTimeMillis = parsed?.timestampMillis ?: (baseTime - (numFrames - i) * 3 * 60000L)
            val timeLabel = parsed?.formattedLocalTime ?: dateFormat.format(Date(frameTimeMillis))
            val isFrameOutdated = parsed?.isOutdated ?: false
            val fullDateTime = parsed?.formattedFullDateTime ?: timeLabel
            val ageDesc = parsed?.let { RadarTimestampParser.formatDataAgeDescription(it.ageMinutes) } ?: ""

            frames.add(
                RadarScanFrame(
                    frameIndex = i,
                    url = imageUrl,
                    timestampText = timeLabel,
                    timestampMillis = frameTimeMillis,
                    bitmap = result.bitmap,
                    isOutdated = isFrameOutdated,
                    fullDateTimeText = fullDateTime,
                    dataAgeDescription = ageDesc
                )
            )
        }

        // 2.1 Supressão de Clutter Estático multitemporal entre os frames da animação
        val validBitmaps = frames.mapNotNull { it.bitmap }
        if (validBitmaps.size >= 4) {
            val cleanedBitmaps = RadarAnalysisEngine.suppressStaticClutter(validBitmaps)
            var bmpIdx = 0
            for (idx in frames.indices) {
                if (frames[idx].bitmap != null && bmpIdx < cleanedBitmaps.size) {
                    frames[idx] = frames[idx].copy(bitmap = cleanedBitmaps[bmpIdx])
                    bmpIdx++
                }
            }
        }

        return frames
    }

    private data class PageMetadata(
        val numLayers: Int = 10,
        val latestTimestampText: String = ""
    )

    private fun fetchPageMetadata(): PageMetadata {
        return try {
            val request = Request.Builder()
                .url(CHUVA_ONLINE_URL)
                .header("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                .build()

            val response = httpClient.newCall(request).execute()
            val html = response.body?.string() ?: ""

            val numLayers: Int
            val argsMatcher = Pattern.compile("data-args=[\"'](\\d+)").matcher(html)
            numLayers = if (argsMatcher.find()) {
                argsMatcher.group(1)?.toIntOrNull() ?: 10
            } else {
                10
            }

            val legendaMatcher = Pattern.compile("id=[\"']legenda[\"'][^>]*>(.*?)</div>", Pattern.DOTALL).matcher(html)
            var timeText = ""
            if (legendaMatcher.find()) {
                val fullText = legendaMatcher.group(1)?.replace("&nbsp;", " ")?.trim() ?: ""
                timeText = fullText
            }

            PageMetadata(numLayers = numLayers, latestTimestampText = timeText)
        } catch (e: Exception) {
            Log.w(TAG, "Aviso ao obter metadados da página HTML: ${e.message}")
            PageMetadata(numLayers = 10, latestTimestampText = "")
        }
    }

    private data class FrameFetchResult(
        val bitmap: Bitmap?,
        val parsedTimestamp: ParsedRadarTimestamp?
    )

    private fun downloadOrGetCachedBitmap(
        frameIndex: Int,
        url: String,
        htmlLegenda: String? = null
    ): FrameFetchResult {
        val cacheFile = File(cacheDir, "radar_frame_$frameIndex.png")
        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                .build()

            val response = httpClient.newCall(request).execute()
            if (response.isSuccessful) {
                val lastModifiedMillis = response.headers.getDate("Last-Modified")?.time
                val bytes = response.body?.bytes()
                if (bytes != null && bytes.isNotEmpty()) {
                    FileOutputStream(cacheFile).use { it.write(bytes) }
                    val rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (rawBitmap != null) {
                        val parsed = RadarTimestampParser.parseTimestampFromBitmap(
                            bitmap = rawBitmap,
                            headerLastModifiedMillis = lastModifiedMillis,
                            htmlLegendaText = htmlLegenda
                        )
                        val transparentBitmap = makeRadarTransparent(rawBitmap)
                        return FrameFetchResult(transparentBitmap, parsed)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Falha no download do frame $frameIndex, tentando cache local: ${e.message}")
        }

        if (cacheFile.exists()) {
            val rawBitmap = BitmapFactory.decodeFile(cacheFile.absolutePath)
            if (rawBitmap != null) {
                val parsed = RadarTimestampParser.parseTimestampFromBitmap(
                    bitmap = rawBitmap,
                    headerLastModifiedMillis = cacheFile.lastModified(),
                    htmlLegendaText = htmlLegenda
                )
                val transparentBitmap = makeRadarTransparent(rawBitmap)
                return FrameFetchResult(transparentBitmap, parsed)
            }
        }
        return FrameFetchResult(null, null)
    }

    private fun makeRadarTransparent(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        for (i in pixels.indices) {
            val color = pixels[i]
            val a = (color shr 24) and 0xFF
            if (a < 30) {
                pixels[i] = 0
                continue
            }

            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF

            val diffRG = Math.abs(r - g)
            val diffGB = Math.abs(g - b)
            val diffRB = Math.abs(r - b)
            val maxDiff = Math.max(Math.max(diffRG, diffGB), diffRB)

            if (maxDiff <= 22 || (r < 40 && g < 40 && b < 40)) {
                pixels[i] = 0
            } else {
                pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val baseTransparent = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return RadarAnalysisEngine.filterRadarClutterAndNoise(baseTransparent)
    }
}
