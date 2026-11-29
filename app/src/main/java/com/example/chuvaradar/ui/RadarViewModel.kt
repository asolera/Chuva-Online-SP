package com.example.chuvaradar.ui

import android.app.Application
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.chuvaradar.background.RadarAlarmReceiver
import com.example.chuvaradar.background.RadarNotificationHelper
import com.example.chuvaradar.data.CantareiraRepository
import com.example.chuvaradar.data.CantareiraUiState
import com.example.chuvaradar.data.DistrictRainStatus
import com.example.chuvaradar.data.InmetAlertRepository
import com.example.chuvaradar.data.InmetAlertsUiState
import com.example.chuvaradar.data.RadarMeteorologicoParser
import com.example.chuvaradar.data.RadarRepository
import com.example.chuvaradar.data.RadarSource
import com.example.chuvaradar.data.RadarUiState
import com.example.chuvaradar.data.SpMunicipality
import com.example.chuvaradar.data.UserPreferencesDataStore
import com.example.chuvaradar.data.UserSavedAddress
import com.example.chuvaradar.data.WeatherForecastRepository
import com.example.chuvaradar.data.WeatherForecastUiState
import com.example.chuvaradar.widget.ChuvaRadarWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class RadarViewModel(application: Application) : AndroidViewModel(application) {

    private val preferences = UserPreferencesDataStore(application)
    private val repository = RadarRepository.getInstance(application)
    private val cantareiraRepository = CantareiraRepository.getInstance(application)
    private val weatherForecastRepository = WeatherForecastRepository.getInstance(application)
    private val inmetAlertRepository = InmetAlertRepository.getInstance(application)

    val uiState: StateFlow<RadarUiState> = repository.uiState
    val cantareiraState: StateFlow<CantareiraUiState> = cantareiraRepository.uiState
    val weatherForecastState: StateFlow<WeatherForecastUiState> = weatherForecastRepository.uiState
    val inmetAlertsState: StateFlow<InmetAlertsUiState> = inmetAlertRepository.uiState
    val spMunicipalities: StateFlow<List<SpMunicipality>> = inmetAlertRepository.spMunicipalities

    // Controles de animação do radar
    private val _isPlaying = MutableStateFlow(true)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackSpeedMs = MutableStateFlow(650L) // milissegundos por frame
    val playbackSpeedMs: StateFlow<Long> = _playbackSpeedMs.asStateFlow()

    // Camadas de sobreposição no radar
    private val _showUserPin = MutableStateFlow(true)
    val showUserPin: StateFlow<Boolean> = _showUserPin.asStateFlow()

    private val _showRangeRings = MutableStateFlow(true)
    val showRangeRings: StateFlow<Boolean> = _showRangeRings.asStateFlow()

    private val _showDistrictLabels = MutableStateFlow(true)
    val showDistrictLabels: StateFlow<Boolean> = _showDistrictLabels.asStateFlow()

    // Distrito selecionado para detalhes
    private val _selectedDistrict = MutableStateFlow<DistrictRainStatus?>(null)
    val selectedDistrict: StateFlow<DistrictRainStatus?> = _selectedDistrict.asStateFlow()

    // Notificações ativas (gerenciadas pelo ciclo de vida via stateIn)
    val notificationsEnabled: StateFlow<Boolean> = preferences.notificationsEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = true
        )

    // Histórico de endereços recentes (mais recente para o mais antigo via stateIn)
    val recentAddresses: StateFlow<List<UserSavedAddress>> = preferences.recentAddressesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private var animationJob: Job? = null

    init {
        try {
            RadarNotificationHelper.createNotificationChannel(application)
        } catch (e: Exception) {
            Log.e("RadarViewModel", "Erro ao criar canal: ${e.message}")
        }

        try {
            RadarAlarmReceiver.scheduleAlarm(application)
        } catch (e: Exception) {
            Log.e("RadarViewModel", "Erro ao agendar alarme: ${e.message}")
        }

        // Carrega dados iniciais do radar, alertas oficiais INMET (focados no endereço ativo),
        // previsão Open-Meteo e Sistema Cantareira (SABESP)
        refreshRadar(showLoading = true)
        refreshInmetAlerts(forceRefresh = false, showLoading = true)
        refreshWeatherForecast(showLoading = true)
        refreshCantareira(showLoading = true)

        // Inicia loop de reprodução automática
        startAnimationLoop()
    }

    fun refreshRadar(showLoading: Boolean = false) {
        viewModelScope.launch {
            val result = repository.refreshRadar(showLoadingIndicator = showLoading)
            syncSelectedDistrict()
            val state = repository.uiState.value
            val isLiveRaining = !state.isDataOutdated && state.nowcast?.isRainingNow == true
            weatherForecastRepository.updateLiveRadarRainStatus(isLiveRaining)
            ChuvaRadarWidgetProvider.updateAllWidgets(
                getApplication(),
                result.getOrNull(),
                state.cityCoverage?.totalRainPercent
            )
        }
    }

    /**
     * Alterna entre as duas fontes de radar na tela inicial:
     * IAG-USP 36km (padrão na Grande SP) e RainViewer (Estado de SP).
     */
    fun switchRadarSource(source: RadarSource) {
        viewModelScope.launch {
            val result = repository.switchRadarSource(source)
            syncSelectedDistrict()
            val state = repository.uiState.value
            val isLiveRaining = !state.isDataOutdated && state.nowcast?.isRainingNow == true
            weatherForecastRepository.updateLiveRadarRainStatus(isLiveRaining)
            ChuvaRadarWidgetProvider.updateAllWidgets(
                getApplication(),
                result.getOrNull(),
                state.cityCoverage?.totalRainPercent
            )
        }
    }

    /**
     * Alterna entre IAG-USP 36km e RainViewer no mapa de Distritos SP.
     */
    fun switchDistrictRadarSource(source: RadarSource) {
        viewModelScope.launch {
            val result = repository.switchDistrictRadarSource(source)
            syncSelectedDistrict()
            val state = repository.uiState.value
            if (!state.isOutsideUspCoverage) {
                val isLiveRaining = !state.isDataOutdated && state.nowcast?.isRainingNow == true
                weatherForecastRepository.updateLiveRadarRainStatus(isLiveRaining)
                ChuvaRadarWidgetProvider.updateAllWidgets(
                    getApplication(),
                    result.getOrNull(),
                    state.cityCoverage?.totalRainPercent
                )
            }
        }
    }

    private fun syncSelectedDistrict() {
        val currentSelectedId = _selectedDistrict.value?.id ?: return
        val updated = repository.uiState.value.districtStatuses.firstOrNull { it.id == currentSelectedId }
        if (updated != null) {
            _selectedDistrict.value = updated
        }
    }

    fun refreshInmetAlerts(
        forceRefresh: Boolean = true,
        showLoading: Boolean = false,
        addressOverride: UserSavedAddress? = null
    ) {
        viewModelScope.launch {
            val activeAddr = addressOverride
                ?: uiState.value.activeAddress
                ?: preferences.getActiveAddress()
            inmetAlertRepository.refreshAlertsForAddress(
                address = activeAddr,
                forceRefresh = forceRefresh,
                showLoadingIndicator = showLoading
            )
        }
    }

    fun refreshWeatherForecast(
        showLoading: Boolean = false,
        addressOverride: UserSavedAddress? = null
    ) {
        viewModelScope.launch {
            val activeAddr = addressOverride
                ?: uiState.value.activeAddress
                ?: preferences.getActiveAddress()
            val radarState = uiState.value
            val isLiveRaining = !radarState.isDataOutdated && radarState.nowcast?.isRainingNow == true
            weatherForecastRepository.refresh(
                latitude = activeAddr.latitude,
                longitude = activeAddr.longitude,
                locationLabel = activeAddr.label,
                isLiveRadarRaining = isLiveRaining,
                showLoadingIndicator = showLoading
            )
        }
    }

    fun refreshCantareira(showLoading: Boolean = false) {
        viewModelScope.launch {
            cantareiraRepository.refresh(showLoadingIndicator = showLoading)
        }
    }

    fun togglePlayPause() {
        if (_isPlaying.value) {
            stopAnimationLoop()
        } else {
            startAnimationLoop()
        }
    }

    private fun startAnimationLoop() {
        _isPlaying.value = true
        animationJob?.cancel()
        animationJob = viewModelScope.launch {
            while (isActive) {
                delay(_playbackSpeedMs.value)
                val frames = uiState.value.frames
                if (frames.isNotEmpty()) {
                    val currentIndex = uiState.value.activeFrameIndex
                    val nextIndex = (currentIndex + 1) % frames.size
                    repository.setActiveFrame(nextIndex)
                }
            }
        }
    }

    fun stopAnimationLoop() {
        _isPlaying.value = false
        animationJob?.cancel()
        animationJob = null
    }

    fun stepForward() {
        stopAnimationLoop()
        val frames = uiState.value.frames
        if (frames.isNotEmpty()) {
            val nextIndex = (uiState.value.activeFrameIndex + 1) % frames.size
            repository.setActiveFrame(nextIndex)
        }
    }

    fun stepBackward() {
        stopAnimationLoop()
        val frames = uiState.value.frames
        if (frames.isNotEmpty()) {
            val prevIndex = (uiState.value.activeFrameIndex - 1 + frames.size) % frames.size
            repository.setActiveFrame(prevIndex)
        }
    }

    fun seekToFrame(index: Int) {
        repository.setActiveFrame(index)
    }

    fun toggleUserPin() {
        _showUserPin.value = !_showUserPin.value
    }

    fun toggleRangeRings() {
        _showRangeRings.value = !_showRangeRings.value
    }

    fun toggleDistrictLabels() {
        _showDistrictLabels.value = !_showDistrictLabels.value
    }

    fun selectDistrict(district: DistrictRainStatus?) {
        _selectedDistrict.value = district
    }

    fun selectSpMunicipality(municipality: SpMunicipality) {
        val addr = UserSavedAddress(
            id = "ibge_${municipality.ibgeCode}",
            label = municipality.name,
            fullAddress = "${municipality.name} - ${municipality.uf}",
            latitude = municipality.latitude,
            longitude = municipality.longitude,
            isSelected = true,
            municipalityName = municipality.name,
            ibgeCode = municipality.ibgeCode
        )
        selectPresetAddress(addr)
    }

    fun selectPresetAddress(address: UserSavedAddress) {
        viewModelScope.launch {
            val enriched = enrichWithSpMunicipality(address)
            inmetAlertRepository.updateActiveAddress(enriched)
            repository.updateActiveAddress(enriched)
            val radarState = uiState.value
            weatherForecastRepository.updateLiveRadarRainStatus(
                !radarState.isDataOutdated && radarState.nowcast?.isRainingNow == true
            )
            refreshWeatherForecast(addressOverride = enriched)
            refreshInmetAlerts(forceRefresh = false, addressOverride = enriched)
            ChuvaRadarWidgetProvider.updateAllWidgets(
                getApplication(),
                radarState.nowcast,
                radarState.cityCoverage?.totalRainPercent
            )
        }
    }

    fun setLocationFromCoordinates(lat: Double, lon: Double, fallbackLabel: String) {
        viewModelScope.launch {
            val resolvedAddress = enrichWithSpMunicipality(resolveAddressFromGeo(lat, lon, fallbackLabel))
            inmetAlertRepository.updateActiveAddress(resolvedAddress)
            repository.updateActiveAddress(resolvedAddress)
            val radarState = uiState.value
            weatherForecastRepository.updateLiveRadarRainStatus(
                !radarState.isDataOutdated && radarState.nowcast?.isRainingNow == true
            )
            refreshWeatherForecast(addressOverride = resolvedAddress)
            refreshInmetAlerts(forceRefresh = false, addressOverride = resolvedAddress)
            ChuvaRadarWidgetProvider.updateAllWidgets(
                getApplication(),
                radarState.nowcast,
                radarState.cityCoverage?.totalRainPercent
            )
        }
    }

    fun searchAddress(query: String, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                // 1. Verifica correspondência exata com município paulista no catálogo IBGE
                val exactCity = spMunicipalities.value.firstOrNull {
                    RadarMeteorologicoParser.normalizeText(it.name) == RadarMeteorologicoParser.normalizeText(query)
                }
                if (exactCity != null) {
                    selectSpMunicipality(exactCity)
                    onResult(true, "Cidade localizada: ${exactCity.name} - SP")
                    return@launch
                }

                // 2. Busca endereço completo em todo o Estado de São Paulo via Geocoder
                val geocoder = Geocoder(getApplication(), Locale("pt", "BR"))
                val searchTerm = if (query.contains("sp", ignoreCase = true) || query.contains("são paulo", ignoreCase = true)) {
                    "$query, Brasil"
                } else {
                    "$query, SP, Brasil"
                }
                val results: List<Address>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    var list: List<Address>? = null
                    geocoder.getFromLocationName(searchTerm, 3) {
                        list = it
                    }
                    delay(800)
                    list
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(searchTerm, 3)
                }

                val found = results?.firstOrNull()
                if (found != null && found.hasLatitude() && found.hasLongitude()) {
                    val label = found.thoroughfare ?: found.subLocality ?: found.subAdminArea ?: found.locality ?: query
                    val full = found.getAddressLine(0) ?: "$query, SP"
                    val detectedCityName = found.subAdminArea ?: found.locality
                    val saved = enrichWithSpMunicipality(
                        UserSavedAddress(
                            id = "custom_${System.currentTimeMillis()}",
                            label = label,
                            fullAddress = full,
                            latitude = found.latitude,
                            longitude = found.longitude,
                            isSelected = true,
                            municipalityName = detectedCityName
                        )
                    )
                    selectPresetAddress(saved)
                    onResult(true, "Endereço localizado com sucesso!")
                } else {
                    // Fallback: melhor correspondência parcial no catálogo de cidades paulistas
                    val partialCity = RadarMeteorologicoParser.searchMunicipalities(query, spMunicipalities.value, limit = 1)
                        .firstOrNull()
                    if (partialCity != null) {
                        selectSpMunicipality(partialCity)
                        onResult(true, "Cidade localizada: ${partialCity.name} - SP")
                    } else {
                        onResult(false, "Não foi possível encontrar o endereço ou cidade em SP.")
                    }
                }
            } catch (e: Exception) {
                Log.e("RadarViewModel", "Erro no Geocoder: ${e.message}")
                val fallbackCity = RadarMeteorologicoParser.searchMunicipalities(query, spMunicipalities.value, limit = 1)
                    .firstOrNull()
                if (fallbackCity != null) {
                    selectSpMunicipality(fallbackCity)
                    onResult(true, "Cidade localizada: ${fallbackCity.name} - SP")
                } else {
                    onResult(false, "Erro ao buscar endereço: verifique a conexão.")
                }
            }
        }
    }

    private fun enrichWithSpMunicipality(address: UserSavedAddress): UserSavedAddress {
        val resolved = RadarMeteorologicoParser.resolveMunicipalityForAddress(
            address = address,
            catalog = spMunicipalities.value
        ) ?: return address
        return address.copy(
            municipalityName = address.municipalityName?.takeIf { it.isNotBlank() } ?: resolved.name,
            ibgeCode = address.ibgeCode?.takeIf { it.isNotBlank() } ?: resolved.ibgeCode
        )
    }

    private fun resolveAddressFromGeo(lat: Double, lon: Double, fallbackLabel: String): UserSavedAddress {
        return try {
            val geocoder = Geocoder(getApplication(), Locale("pt", "BR"))
            @Suppress("DEPRECATION")
            val list = geocoder.getFromLocation(lat, lon, 1)
            val item = list?.firstOrNull()
            if (item != null) {
                val label = item.subLocality ?: item.thoroughfare ?: item.subAdminArea ?: item.locality ?: fallbackLabel
                val full = item.getAddressLine(0) ?: String.format(Locale.US, "Lat: %.4f, Lon: %.4f", lat, lon)
                val cityName = item.subAdminArea ?: item.locality
                UserSavedAddress(
                    id = "geo_${System.currentTimeMillis()}",
                    label = label,
                    fullAddress = full,
                    latitude = lat,
                    longitude = lon,
                    isSelected = true,
                    municipalityName = cityName
                )
            } else {
                UserSavedAddress("geo_${System.currentTimeMillis()}", fallbackLabel, String.format(Locale.US, "Lat: %.4f, Lon: %.4f", lat, lon), lat, lon, isSelected = true)
            }
        } catch (e: Exception) {
            UserSavedAddress("geo_${System.currentTimeMillis()}", fallbackLabel, String.format(Locale.US, "Lat: %.4f, Lon: %.4f", lat, lon), lat, lon, isSelected = true)
        }
    }

    fun toggleNotifications(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setNotificationsEnabled(enabled)
        }
    }

    fun triggerTestNotification() {
        val nowcast = uiState.value.nowcast
        if (nowcast != null) {
            RadarNotificationHelper.createNotificationChannel(getApplication())
            RadarNotificationHelper.showRainAlertNotification(getApplication(), nowcast)
        }
    }
}
