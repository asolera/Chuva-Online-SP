package com.example.chuvaradar.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Parser defensivo e utilitários de correspondência municipal (IBGE) para a API pública
 * do RadarMeteorológico (https://radarmeteorologico.com.br/api-publica).
 */
object RadarMeteorologicoParser {

    private val spTimeZone: TimeZone = TimeZone.getTimeZone("America/Sao_Paulo")

    /**
     * Lista embutida com os principais municípios do Estado de São Paulo (fallback offline imediato
     * antes do primeiro download de /api/v1/cidades?uf=SP).
     */
    val defaultSpMunicipalities: List<SpMunicipality> = listOf(
        SpMunicipality("3550308", "São Paulo", "SP", -23.5505, -46.6333, isCapital = true),
        SpMunicipality("3518800", "Guarulhos", "SP", -23.4543, -46.5337),
        SpMunicipality("3509502", "Campinas", "SP", -22.9056, -47.0608),
        SpMunicipality("3548708", "São Bernardo do Campo", "SP", -23.6914, -46.5646),
        SpMunicipality("3547809", "Santo André", "SP", -23.6639, -46.5383),
        SpMunicipality("3534401", "Osasco", "SP", -23.5325, -46.7917),
        SpMunicipality("3549904", "São José dos Campos", "SP", -23.1896, -45.8841),
        SpMunicipality("3543402", "Ribeirão Preto", "SP", -21.1775, -47.8103),
        SpMunicipality("3552205", "Sorocaba", "SP", -23.5015, -47.4526),
        SpMunicipality("3548500", "Santos", "SP", -23.9608, -46.3336),
        SpMunicipality("3529401", "Mauá", "SP", -23.6677, -46.4613),
        SpMunicipality("3549805", "São José do Rio Preto", "SP", -20.8197, -49.3794),
        SpMunicipality("3530607", "Mogi das Cruzes", "SP", -23.5228, -46.1883),
        SpMunicipality("3513801", "Diadema", "SP", -23.6865, -46.6234),
        SpMunicipality("3525904", "Jundiaí", "SP", -23.1857, -46.8978),
        SpMunicipality("3538709", "Piracicaba", "SP", -22.7253, -47.6492),
        SpMunicipality("3510609", "Carapicuíba", "SP", -23.5235, -46.8407),
        SpMunicipality("3506003", "Bauru", "SP", -22.3145, -49.0587),
        SpMunicipality("3522208", "Itaquaquecetuba", "SP", -23.4864, -46.3487),
        SpMunicipality("3551009", "São Vicente", "SP", -23.9631, -46.3919),
        SpMunicipality("3516200", "Franca", "SP", -20.5386, -47.4008),
        SpMunicipality("3541000", "Praia Grande", "SP", -24.0058, -46.4028),
        SpMunicipality("3518701", "Guarujá", "SP", -23.9931, -46.2564),
        SpMunicipality("3554102", "Taubaté", "SP", -23.0205, -45.5564),
        SpMunicipality("3526902", "Limeira", "SP", -22.5647, -47.4017),
        SpMunicipality("3552502", "Suzano", "SP", -23.5425, -46.3108),
        SpMunicipality("3552809", "Taboão da Serra", "SP", -23.6019, -46.7526),
        SpMunicipality("3552403", "Sumaré", "SP", -22.8219, -47.2669),
        SpMunicipality("3505708", "Barueri", "SP", -23.5112, -46.8761),
        SpMunicipality("3515004", "Embu das Artes", "SP", -23.6489, -46.8522),
        SpMunicipality("3513009", "Cotia", "SP", -23.6022, -46.9192),
        SpMunicipality("3520509", "Indaiatuba", "SP", -23.0816, -47.2101),
        SpMunicipality("3548906", "São Carlos", "SP", -22.0174, -47.8908),
        SpMunicipality("3501608", "Americana", "SP", -22.7392, -47.3315),
        SpMunicipality("3529005", "Marília", "SP", -22.2139, -49.9458),
        SpMunicipality("3503208", "Araraquara", "SP", -21.7946, -48.1766),
        SpMunicipality("3524402", "Jacareí", "SP", -23.3053, -45.9658),
        SpMunicipality("3541406", "Presidente Prudente", "SP", -22.1256, -51.3889),
        SpMunicipality("3548807", "São Caetano do Sul", "SP", -23.6229, -46.5548),
        SpMunicipality("3523909", "Itu", "SP", -23.2642, -47.2992),
        SpMunicipality("3507605", "Bragança Paulista", "SP", -22.9527, -46.5419),
        SpMunicipality("3504107", "Atibaia", "SP", -23.1171, -46.5506),
        SpMunicipality("3502804", "Araçatuba", "SP", -21.2089, -50.4328),
        SpMunicipality("3507506", "Botucatu", "SP", -22.8858, -48.4450),
        SpMunicipality("3555406", "Ubatuba", "SP", -23.4339, -45.0839),
        SpMunicipality("3510500", "Caraguatatuba", "SP", -23.6203, -45.4131),
        SpMunicipality("3550704", "São Sebastião", "SP", -23.8031, -45.4017),
        SpMunicipality("3520400", "Ilhabela", "SP", -23.7781, -45.3581),
        SpMunicipality("3509700", "Campos do Jordão", "SP", -22.7394, -45.5913)
    )

    fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw.trim().lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Faz parse da resposta de GET /api/v1/cidades?uf=SP suportando JSONArray direto
     * ou objeto envelope ({ "cidades": [...] } / { "data": [...] } / { "municipios": [...] }).
     */
    fun parseSpCitiesJson(jsonText: String): List<SpMunicipality> {
        val trimmed = jsonText.trim()
        if (trimmed.isBlank()) return emptyList()

        val array: JSONArray = try {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("cidades")
                    ?: root.optJSONArray("municipios")
                    ?: root.optJSONArray("data")
                    ?: root.optJSONArray("results")
                    ?: return emptyList()
            }
        } catch (_: Exception) {
            return emptyList()
        }

        val result = mutableListOf<SpMunicipality>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val uf = obj.optString("uf")
                .ifBlank { obj.optString("estado") }
                .ifBlank { "SP" }
                .uppercase(Locale.ROOT)
            if (uf != "SP") continue

            val ibge = readIbgeCode(obj)
            val name = obj.optString("nome")
                .ifBlank { obj.optString("name") }
                .ifBlank { obj.optString("cidade") }
                .ifBlank { obj.optString("municipio") }
                .trim()
            if (ibge.isBlank() || name.isBlank()) continue

            val lat = readDoubleOrNaN(obj, "lat", "latitude")
            val lon = readDoubleOrNaN(obj, "lon", "lng", "longitude")
            if (lat.isNaN() || lon.isNaN()) continue

            val isCapital = obj.optBoolean("capital", false) ||
                obj.optBoolean("is_capital", false) ||
                ibge == "3550308"

            result.add(
                SpMunicipality(
                    ibgeCode = ibge,
                    name = name,
                    uf = uf,
                    latitude = lat,
                    longitude = lon,
                    isCapital = isCapital
                )
            )
        }
        return result.distinctBy { it.ibgeCode }
    }

    /**
     * Faz parse defensivo da resposta de GET /api/v1/alertas?uf=SP.
     */
    fun parseAlertsJson(jsonText: String): List<InmetAlert> {
        val trimmed = jsonText.trim()
        if (trimmed.isBlank()) return emptyList()

        val array: JSONArray = try {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("alertas")
                    ?: root.optJSONArray("avisos")
                    ?: root.optJSONArray("data")
                    ?: root.optJSONArray("alerts")
                    ?: return emptyList()
            }
        } catch (_: Exception) {
            return emptyList()
        }

        val alerts = mutableListOf<InmetAlert>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val event = obj.optString("evento")
                .ifBlank { obj.optString("tipo") }
                .ifBlank { obj.optString("titulo") }
                .ifBlank { obj.optString("event") }
                .trim()
            if (event.isBlank()) continue

            val id = obj.optString("id")
                .ifBlank { obj.optString("aviso_id") }
                .ifBlank { obj.optString("codigo") }
                .ifBlank { "inmet_${i}_${normalizeText(event).hashCode()}" }

            val severityRaw = obj.optString("severidade")
                .ifBlank { obj.optString("gravidade") }
                .ifBlank { obj.optString("nivel") }
                .ifBlank { obj.optString("severity") }
                .trim()
            val severity = parseSeverity(severityRaw)

            val startsAt = obj.optString("inicio")
                .ifBlank { obj.optString("data_inicio") }
                .ifBlank { obj.optString("vigencia_inicio") }
                .ifBlank { obj.optString("start") }
                .trim()
            val endsAt = obj.optString("fim")
                .ifBlank { obj.optString("data_fim") }
                .ifBlank { obj.optString("vigencia_fim") }
                .ifBlank { obj.optString("end") }
                .trim()

            val description = readStringOrArrayJoined(
                obj,
                listOf("descricao", "riscos", "aviso", "description", "resumo"),
                separator = " "
            )
            val instructions = readStringOrArrayJoined(
                obj,
                listOf("instrucoes", "recomendacoes", "instructions", "orientacoes"),
                separator = "\n• "
            ).let { raw ->
                if (raw.contains("\n• ") && !raw.startsWith("• ")) "• $raw" else raw
            }

            val ibgeCodes = mutableSetOf<String>()
            val municipalityNames = mutableSetOf<String>()

            collectAffectedMunicipalities(obj.opt("municipios_afetados"), ibgeCodes, municipalityNames)
            collectAffectedMunicipalities(obj.opt("municipios"), ibgeCodes, municipalityNames)
            collectAffectedMunicipalities(obj.opt("codigos_ibge"), ibgeCodes, municipalityNames)
            collectAffectedMunicipalities(obj.opt("ibges"), ibgeCodes, municipalityNames)
            collectAffectedMunicipalities(obj.opt("geocodes"), ibgeCodes, municipalityNames)

            alerts.add(
                InmetAlert(
                    id = id,
                    event = event,
                    severity = severity,
                    severityRaw = severityRaw.ifBlank { severity.label },
                    startsAtIso = startsAt,
                    endsAtIso = endsAt,
                    formattedPeriod = formatAlertPeriod(startsAt, endsAt),
                    description = description,
                    instructions = instructions,
                    affectedIbgeCodes = ibgeCodes,
                    affectedMunicipalityNames = municipalityNames
                )
            )
        }
        return alerts
    }

    /**
     * Filtra rigorosamente os alertas oficiais do INMET para o município do endereço configurado.
     */
    fun filterAlertsForMunicipality(
        alerts: List<InmetAlert>,
        municipality: SpMunicipality?
    ): List<InmetAlert> {
        if (municipality == null || alerts.isEmpty()) return emptyList()
        val targetIbge = municipality.ibgeCode.trim()
        val targetNameNorm = normalizeText(municipality.name)

        return alerts.filter { alert ->
            when {
                alert.affectedIbgeCodes.isNotEmpty() -> {
                    targetIbge in alert.affectedIbgeCodes
                }
                alert.affectedMunicipalityNames.isNotEmpty() -> {
                    alert.affectedMunicipalityNames.any { name ->
                        val norm = normalizeText(name).substringBefore(" - ").substringBefore("/").trim()
                        norm == targetNameNorm
                    }
                }
                else -> false
            }
        }.sortedWith(
            compareByDescending<InmetAlert> { it.severity.priority }
                .thenBy { it.event }
        )
    }

    /**
     * Resolve o município paulista (e respectivo código IBGE) para qualquer endereço configurado.
     */
    fun resolveMunicipalityForAddress(
        address: UserSavedAddress,
        catalog: List<SpMunicipality>
    ): SpMunicipality? {
        val effectiveCatalog = catalog.ifEmpty { defaultSpMunicipalities }

        // 1. Código IBGE explícito salvo no endereço
        val explicitIbge = address.ibgeCode?.trim()
        if (!explicitIbge.isNullOrBlank()) {
            effectiveCatalog.firstOrNull { it.ibgeCode == explicitIbge }?.let { return it }
        }

        // 2. Nome explícito do município salvo no endereço
        val explicitName = address.municipalityName?.trim()
        if (!explicitName.isNullOrBlank()) {
            val normTarget = normalizeText(explicitName)
            effectiveCatalog.firstOrNull { normalizeText(it.name) == normTarget }?.let { return it }
        }

        // 3. Correspondência textual no fullAddress ou label (priorizando nomes mais específicos)
        val combinedTextNorm = normalizeText("${address.label}, ${address.fullAddress}")
        val sortedByLengthDesc = effectiveCatalog.sortedByDescending { it.name.length }
        for (city in sortedByLengthDesc) {
            val cityNorm = normalizeText(city.name)
            // Evita falso positivo com "São Paulo" quando "SP" ou "Estado de São Paulo" aparece no endereço
            val pattern = Regex("(^|[,\\-\\s])${Regex.escape(cityNorm)}($|[,\\-\\s/])")
            if (cityNorm != "sao paulo" && pattern.containsMatchIn(combinedTextNorm)) {
                // Confirma coerência geográfica (< 45 km) para não confundir nome de rua com cidade
                val distKm = haversineKm(address.latitude, address.longitude, city.latitude, city.longitude)
                if (distKm <= 45.0) {
                    return city
                }
            }
        }

        // 4. Município mais próximo pelas coordenadas (dentro de 65 km no Estado de SP)
        val nearest = effectiveCatalog.minByOrNull { city ->
            haversineKm(address.latitude, address.longitude, city.latitude, city.longitude)
        }
        if (nearest != null) {
            val distKm = haversineKm(address.latitude, address.longitude, nearest.latitude, nearest.longitude)
            if (distKm <= 65.0) {
                return nearest
            }
        }

        return null
    }

    /**
     * Busca rápida em memória por municípios paulistas (sem acentos, priorizando prefixo e capital).
     */
    fun searchMunicipalities(
        query: String,
        catalog: List<SpMunicipality>,
        limit: Int = 8
    ): List<SpMunicipality> {
        val normQuery = normalizeText(query)
        if (normQuery.length < 2) return emptyList()
        val effectiveCatalog = catalog.ifEmpty { defaultSpMunicipalities }

        return effectiveCatalog
            .mapNotNull { city ->
                val normName = normalizeText(city.name)
                val rank = when {
                    normName == normQuery -> 0
                    normName.startsWith(normQuery) -> 1
                    normName.contains(" $normQuery") -> 2
                    normName.contains(normQuery) -> 3
                    else -> return@mapNotNull null
                }
                Triple(rank, if (city.isCapital) 0 else 1, city)
            }
            .sortedWith(
                compareBy<Triple<Int, Int, SpMunicipality>> { it.first }
                    .thenBy { it.second }
                    .thenBy { it.third.name }
            )
            .take(limit)
            .map { it.third }
    }

    fun parseSeverity(raw: String): InmetSeverity {
        val norm = normalizeText(raw)
        return when {
            norm.contains("grande perigo") || norm.contains("vermelh") || norm == "extreme" || norm == "alto" ->
                InmetSeverity.GREAT_DANGER
            norm.contains("perigo potencial") || norm.contains("amarel") || norm == "moderate" || norm == "baixo" ->
                InmetSeverity.POTENTIAL_DANGER
            norm.contains("perigo") || norm.contains("laranj") || norm == "severe" || norm == "medio" ->
                InmetSeverity.DANGER
            else -> InmetSeverity.UNKNOWN
        }
    }

    fun formatAlertPeriod(startIso: String, endIso: String): String {
        val startFmt = formatIsoToLocal(startIso)
        val endFmt = formatIsoToLocal(endIso)
        return when {
            startFmt != null && endFmt != null -> "$startFmt até $endFmt"
            endFmt != null -> "Vigente até $endFmt"
            startFmt != null -> "A partir de $startFmt"
            else -> "Em vigor no momento"
        }
    }

    fun formatIsoToLocal(raw: String): String? {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return null

        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm"
        )
        val outFmt = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).apply {
            timeZone = spTimeZone
        }
        for (pattern in patterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    if (pattern.endsWith("'Z'")) {
                        timeZone = TimeZone.getTimeZone("UTC")
                    } else if (!pattern.contains("XXX")) {
                        timeZone = spTimeZone
                    }
                }
                val date: Date = parser.parse(cleaned) ?: continue
                return outFmt.format(date)
            } catch (_: Exception) {
                // tenta próximo padrão
            }
        }
        return null
    }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    private fun readIbgeCode(obj: JSONObject): String {
        val keys = listOf("ibge", "codigo_ibge", "codigo", "id", "geocode")
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.opt(key)?.toString()?.trim() ?: continue
            val digits = value.filter { it.isDigit() }
            if (digits.length >= 6) return digits
        }
        return ""
    }

    private fun readDoubleOrNaN(obj: JSONObject, vararg keys: String): Double {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key)
            val parsed = when (raw) {
                is Number -> raw.toDouble()
                is String -> raw.replace(",", ".").toDoubleOrNull()
                else -> null
            }
            if (parsed != null && !parsed.isNaN()) return parsed
        }
        return Double.NaN
    }

    private fun readStringOrArrayJoined(
        obj: JSONObject,
        keys: List<String>,
        separator: String
    ): String {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.opt(key)
            when (value) {
                is String -> if (value.isNotBlank()) return value.trim()
                is JSONArray -> {
                    val parts = mutableListOf<String>()
                    for (i in 0 until value.length()) {
                        val item = value.optString(i).trim()
                        if (item.isNotBlank()) parts.add(item)
                    }
                    if (parts.isNotEmpty()) return parts.joinToString(separator)
                }
            }
        }
        return ""
    }

    private fun collectAffectedMunicipalities(
        rawValue: Any?,
        ibgeOut: MutableSet<String>,
        namesOut: MutableSet<String>
    ) {
        when (rawValue) {
            is JSONArray -> {
                for (i in 0 until rawValue.length()) {
                    val item = rawValue.opt(i) ?: continue
                    when (item) {
                        is JSONObject -> {
                            val ibge = readIbgeCode(item)
                            if (ibge.isNotBlank()) ibgeOut.add(ibge)
                            val name = item.optString("nome")
                                .ifBlank { item.optString("municipio") }
                                .ifBlank { item.optString("name") }
                                .trim()
                            if (name.isNotBlank()) namesOut.add(name)
                        }
                        is Number -> {
                            val digits = item.toLong().toString()
                            if (digits.length >= 6) ibgeOut.add(digits)
                        }
                        is String -> {
                            val trimmed = item.trim()
                            val digits = trimmed.filter { it.isDigit() }
                            if (digits.length == 7 && digits == trimmed) {
                                ibgeOut.add(digits)
                            } else if (trimmed.isNotBlank()) {
                                // Suporta strings mistas como "3550308 - São Paulo"
                                if (digits.length == 7) ibgeOut.add(digits)
                                val namePart = trimmed.replace(Regex("^\\d+\\s*[-:]\\s*"), "").trim()
                                if (namePart.isNotBlank()) namesOut.add(namePart)
                            }
                        }
                    }
                }
            }
            is String -> {
                // Alguns payloads do INMET trazem string separada por vírgula
                rawValue.split(",", ";").forEach { token ->
                    val trimmed = token.trim()
                    if (trimmed.isBlank()) return@forEach
                    val digits = trimmed.filter { it.isDigit() }
                    if (digits.length == 7 && digits == trimmed) {
                        ibgeOut.add(digits)
                    } else {
                        namesOut.add(trimmed)
                    }
                }
            }
        }
    }
}
