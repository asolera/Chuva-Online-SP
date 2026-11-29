package com.example.chuvaradar.data

/**
 * Níveis oficiais de severidade dos avisos meteorológicos do INMET
 * republicados pela API pública do RadarMeteorológico.
 */
enum class InmetSeverity(
    val priority: Int,
    val label: String
) {
    GREAT_DANGER(3, "Grande Perigo"),
    DANGER(2, "Perigo"),
    POTENTIAL_DANGER(1, "Perigo Potencial"),
    UNKNOWN(0, "Aviso Meteorológico")
}

/**
 * Município paulista da base IBGE (/api/v1/cidades?uf=SP).
 */
data class SpMunicipality(
    val ibgeCode: String,
    val name: String,
    val uf: String = "SP",
    val latitude: Double,
    val longitude: Double,
    val isCapital: Boolean = false
)

/**
 * Aviso meteorológico oficial do INMET em vigor.
 */
data class InmetAlert(
    val id: String,
    val event: String,
    val severity: InmetSeverity,
    val severityRaw: String,
    val startsAtIso: String,
    val endsAtIso: String,
    val formattedPeriod: String,
    val description: String,
    val instructions: String,
    val affectedIbgeCodes: Set<String>,
    val affectedMunicipalityNames: Set<String>
)

/**
 * Estado da camada de alertas oficiais do INMET filtrados para o município do endereço ativo.
 */
data class InmetAlertsUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isFromCache: Boolean = false,
    val resolvedMunicipality: SpMunicipality? = null,
    val activeAlerts: List<InmetAlert> = emptyList(),
    val totalSpAlertsCount: Int = 0,
    val lastUpdatedMillis: Long = 0L,
    val errorMessage: String? = null
)
