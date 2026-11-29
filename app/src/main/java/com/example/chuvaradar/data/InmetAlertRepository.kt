package com.example.chuvaradar.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Repositório responsável por integrar a API pública do RadarMeteorológico
 * (https://radarmeteorologico.com.br/api-publica):
 * - GET /api/v1/alertas?uf=SP (avisos oficiais do INMET, cache de 10 min)
 * - GET /api/v1/cidades?uf=SP (base dos 645 municípios paulistas com IBGE, cache de 24 h)
 */
class InmetAlertRepository(private val context: Context) {

    companion object {
        private const val TAG = "InmetAlertRepository"
        private const val BASE_URL = "https://radarmeteorologico.com.br"
        private const val ALERTS_SP_URL = "$BASE_URL/api/v1/alertas?uf=SP"
        private const val CITIES_SP_URL = "$BASE_URL/api/v1/cidades?uf=SP"

        // Intervalos oficiais recomendados pela documentação da API pública
        private const val ALERTS_CACHE_TTL_MS = 10 * 60 * 1000L   // 10 minutos
        private const val CITIES_CACHE_TTL_MS = 24 * 60 * 60 * 1000L // 24 horas

        @Volatile
        private var instance: InmetAlertRepository? = null

        fun getInstance(context: Context): InmetAlertRepository {
            return instance ?: synchronized(this) {
                instance ?: InmetAlertRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val cacheRoot = File(context.cacheDir, "radarmeteorologico_api_v1").apply { mkdirs() }
    private val alertsCacheFile = File(cacheRoot, "alerts_sp.json")
    private val citiesCacheFile = File(cacheRoot, "cities_sp.json")

    private val _spMunicipalities = MutableStateFlow(RadarMeteorologicoParser.defaultSpMunicipalities)
    val spMunicipalities: StateFlow<List<SpMunicipality>> = _spMunicipalities.asStateFlow()

    private val _uiState = MutableStateFlow(InmetAlertsUiState(isLoading = true))
    val uiState: StateFlow<InmetAlertsUiState> = _uiState.asStateFlow()

    @Volatile
    private var cachedSpAlerts: List<InmetAlert> = emptyList()

    @Volatile
    private var lastAlertsFetchedMillis: Long = 0L

    @Volatile
    private var currentActiveAddress: UserSavedAddress? = null

    init {
        loadCachesFromDisk()
    }

    private fun loadCachesFromDisk() {
        try {
            if (citiesCacheFile.exists()) {
                val parsedCities = RadarMeteorologicoParser.parseSpCitiesJson(citiesCacheFile.readText())
                if (parsedCities.isNotEmpty()) {
                    _spMunicipalities.value = parsedCities
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Aviso ao carregar cache de cidades SP: ${e.message}")
        }

        try {
            if (alertsCacheFile.exists()) {
                val parsedAlerts = RadarMeteorologicoParser.parseAlertsJson(alertsCacheFile.readText())
                cachedSpAlerts = parsedAlerts
                lastAlertsFetchedMillis = alertsCacheFile.lastModified()
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isFromCache = true,
                    totalSpAlertsCount = parsedAlerts.size,
                    lastUpdatedMillis = lastAlertsFetchedMillis
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Aviso ao carregar cache de alertas INMET: ${e.message}")
        }
    }

    /**
     * Recalcula imediatamente os alertas filtrados ao trocar o endereço configurado,
     * utilizando a lista em memória enquanto eventual atualização de rede acontece.
     */
    fun updateActiveAddress(address: UserSavedAddress) {
        currentActiveAddress = address
        val resolved = RadarMeteorologicoParser.resolveMunicipalityForAddress(
            address = address,
            catalog = _spMunicipalities.value
        )
        val filtered = RadarMeteorologicoParser.filterAlertsForMunicipality(
            alerts = cachedSpAlerts,
            municipality = resolved
        )
        _uiState.value = _uiState.value.copy(
            resolvedMunicipality = resolved,
            activeAlerts = filtered,
            totalSpAlertsCount = cachedSpAlerts.size
        )
    }

    /**
     * Garante o carregamento da base de 645 municípios paulistas (respeitando cache de 24h).
     */
    suspend fun ensureCitiesLoaded(forceRefresh: Boolean = false) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val isCacheFresh = citiesCacheFile.exists() &&
            (now - citiesCacheFile.lastModified()) < CITIES_CACHE_TTL_MS &&
            _spMunicipalities.value.size > 100

        if (!forceRefresh && isCacheFresh) return@withContext

        try {
            val body = fetchJson(CITIES_SP_URL)
            val parsed = RadarMeteorologicoParser.parseSpCitiesJson(body)
            if (parsed.isNotEmpty()) {
                citiesCacheFile.writeText(body)
                _spMunicipalities.value = parsed
                // Re-resolve endereço atual com o catálogo completo dos 645 municípios
                currentActiveAddress?.let { updateActiveAddress(it) }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Falha ao atualizar catálogo de cidades SP (mantendo fallback/cache): ${e.message}")
        }
    }

    /**
     * Atualiza os alertas oficiais do INMET (uf=SP) e aplica o filtro estrito pelo
     * município do [address] configurado.
     */
    suspend fun refreshAlertsForAddress(
        address: UserSavedAddress,
        forceRefresh: Boolean = false,
        showLoadingIndicator: Boolean = false
    ) = withContext(Dispatchers.IO) {
        currentActiveAddress = address
        ensureCitiesLoaded(forceRefresh = false)

        val resolved = RadarMeteorologicoParser.resolveMunicipalityForAddress(
            address = address,
            catalog = _spMunicipalities.value
        )

        val now = System.currentTimeMillis()
        val isCacheFresh = lastAlertsFetchedMillis > 0L && (now - lastAlertsFetchedMillis) < ALERTS_CACHE_TTL_MS
        if (!forceRefresh && isCacheFresh) {
            val filtered = RadarMeteorologicoParser.filterAlertsForMunicipality(cachedSpAlerts, resolved)
            _uiState.value = InmetAlertsUiState(
                isLoading = false,
                isRefreshing = false,
                isFromCache = true,
                resolvedMunicipality = resolved,
                activeAlerts = filtered,
                totalSpAlertsCount = cachedSpAlerts.size,
                lastUpdatedMillis = lastAlertsFetchedMillis,
                errorMessage = null
            )
            return@withContext
        }

        val hadCache = lastAlertsFetchedMillis > 0L
        _uiState.value = _uiState.value.copy(
            isLoading = showLoadingIndicator && !hadCache,
            isRefreshing = true,
            resolvedMunicipality = resolved,
            errorMessage = null
        )

        try {
            val body = fetchJson(ALERTS_SP_URL)
            val parsed = RadarMeteorologicoParser.parseAlertsJson(body)
            val fetchedAt = System.currentTimeMillis()

            cachedSpAlerts = parsed
            lastAlertsFetchedMillis = fetchedAt
            try {
                alertsCacheFile.writeText(body)
            } catch (e: Exception) {
                Log.w(TAG, "Aviso ao gravar cache de alertas INMET: ${e.message}")
            }

            val filtered = RadarMeteorologicoParser.filterAlertsForMunicipality(parsed, resolved)
            _uiState.value = InmetAlertsUiState(
                isLoading = false,
                isRefreshing = false,
                isFromCache = false,
                resolvedMunicipality = resolved,
                activeAlerts = filtered,
                totalSpAlertsCount = parsed.size,
                lastUpdatedMillis = fetchedAt,
                errorMessage = null
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Erro ao consultar alertas INMET: ${e.message}", e)

            val filteredFallback = RadarMeteorologicoParser.filterAlertsForMunicipality(cachedSpAlerts, resolved)
            _uiState.value = InmetAlertsUiState(
                isLoading = false,
                isRefreshing = false,
                isFromCache = hadCache,
                resolvedMunicipality = resolved,
                activeAlerts = filteredFallback,
                totalSpAlertsCount = cachedSpAlerts.size,
                lastUpdatedMillis = lastAlertsFetchedMillis,
                errorMessage = if (hadCache) {
                    "Sem conexão com RadarMeteorológico. Exibindo último status salvo."
                } else {
                    "Não foi possível consultar os alertas oficiais do INMET no momento."
                }
            )
        }
    }

    private fun fetchJson(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "ChuvaRadarSP/1.0 (Android)")
            .build()

        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code} ao consultar RadarMeteorológico.")
            }
            response.body?.string()
                ?: throw IllegalStateException("Resposta vazia de $url.")
        }
    }
}
