package com.example

import android.graphics.Color
import com.example.chuvaradar.data.InmetSeverity
import com.example.chuvaradar.data.RadarGeoBounds
import com.example.chuvaradar.data.RadarMeteorologicoParser
import com.example.chuvaradar.data.RainIntensity
import com.example.chuvaradar.data.RainViewerTileMath
import com.example.chuvaradar.data.UserSavedAddress
import com.example.chuvaradar.engine.RadarAnalysisEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RadarMeteorologicoIntegrationTest {

    @Test
    fun testParseAlertsAndStrictIbgeMunicipalityFilter() {
        val sampleJson = """
            {
              "alertas": [
                {
                  "id": "a1",
                  "evento": "Chuvas Intensas",
                  "severidade": "Perigo Potencial",
                  "inicio": "2026-11-29T12:00:00Z",
                  "fim": "2026-11-30T10:00:00Z",
                  "descricao": "Chuva entre 20 e 30 mm/h.",
                  "instrucoes": ["Evite enfrentar o mau tempo.", "Não estacione próximo a árvores."],
                  "municipios_afetados": ["3550308", "3518800"]
                },
                {
                  "id": "a2",
                  "tipo": "Tempestade",
                  "severidade": "Grande Perigo",
                  "inicio": "2026-11-29T15:00:00Z",
                  "fim": "2026-11-29T23:59:00Z",
                  "descricao": "Chuva superior a 60 mm/h e granizo.",
                  "instrucoes": "Desligue aparelhos elétricos.",
                  "municipios": [
                    { "ibge": "3550308", "nome": "São Paulo", "uf": "SP" }
                  ]
                },
                {
                  "id": "a3",
                  "evento": "Ventos Costeiros",
                  "severidade": "Perigo",
                  "inicio": "2026-11-29T14:00:00Z",
                  "fim": "2026-11-30T06:00:00Z",
                  "descricao": "Intensificação dos ventos nas regiões litorâneas.",
                  "municipios_afetados": [
                    { "ibge": "3548500", "nome": "Santos", "uf": "SP" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val allAlerts = RadarMeteorologicoParser.parseAlertsJson(sampleJson)
        assertEquals(3, allAlerts.size)

        val saoPaulo = RadarMeteorologicoParser.defaultSpMunicipalities.first { it.ibgeCode == "3550308" }
        val santos = RadarMeteorologicoParser.defaultSpMunicipalities.first { it.ibgeCode == "3548500" }
        val campinas = RadarMeteorologicoParser.defaultSpMunicipalities.first { it.ibgeCode == "3509502" }

        // São Paulo deve receber apenas a2 (Grande Perigo) e a1 (Perigo Potencial), ordenados por gravidade
        val spAlerts = RadarMeteorologicoParser.filterAlertsForMunicipality(allAlerts, saoPaulo)
        assertEquals(2, spAlerts.size)
        assertEquals("a2", spAlerts[0].id)
        assertEquals(InmetSeverity.GREAT_DANGER, spAlerts[0].severity)
        assertEquals("a1", spAlerts[1].id)
        assertEquals(InmetSeverity.POTENTIAL_DANGER, spAlerts[1].severity)
        assertTrue(spAlerts[1].instructions.contains("Evite enfrentar"))

        // Santos deve receber apenas a3 (Ventos Costeiros)
        val santosAlerts = RadarMeteorologicoParser.filterAlertsForMunicipality(allAlerts, santos)
        assertEquals(1, santosAlerts.size)
        assertEquals("a3", santosAlerts[0].id)

        // Campinas não está em nenhum alerta -> lista vazia (foco estrito no município configurado)
        val campinasAlerts = RadarMeteorologicoParser.filterAlertsForMunicipality(allAlerts, campinas)
        assertTrue(campinasAlerts.isEmpty())
    }

    @Test
    fun testParseSpCitiesAndAccentInsensitiveSearch() {
        val citiesJson = """
            {
              "cidades": [
                { "ibge": "3550308", "nome": "São Paulo", "uf": "SP", "lat": -23.5505, "lon": -46.6333, "capital": true },
                { "ibge": "3549904", "nome": "São José dos Campos", "uf": "SP", "lat": -23.1896, "lon": -45.8841, "capital": false },
                { "ibge": "3509502", "nome": "Campinas", "uf": "SP", "lat": -22.9056, "lon": -47.0608, "capital": false },
                { "ibge": "3304557", "nome": "Rio de Janeiro", "uf": "RJ", "lat": -22.9068, "lon": -43.1729, "capital": true }
              ]
            }
        """.trimIndent()

        val cities = RadarMeteorologicoParser.parseSpCitiesJson(citiesJson)
        assertEquals(3, cities.size) // RJ filtrado fora
        assertFalse(cities.any { it.uf == "RJ" })

        val matches = RadarMeteorologicoParser.searchMunicipalities("sao jose", cities)
        assertEquals(1, matches.size)
        assertEquals("3549904", matches[0].ibgeCode)

        val addressInCampinas = UserSavedAddress(
            id = "test_campinas",
            label = "Cambuí",
            fullAddress = "Rua Coronel Quirino, Cambuí, Campinas - SP",
            latitude = -22.8970,
            longitude = -47.0520
        )
        val resolved = RadarMeteorologicoParser.resolveMunicipalityForAddress(addressInCampinas, cities)
        assertNotNull(resolved)
        assertEquals("3509502", resolved!!.ibgeCode)
    }

    @Test
    fun testRainViewerManifestTileMathAndUrlCompliance() {
        val manifestJson = """
            {
              "version": "2.0",
              "generated": 1764451200,
              "host": "https://tilecache.rainviewer.com",
              "radar": {
                "past": [
                  { "time": 1764448200, "path": "/v2/radar/abc111" },
                  { "time": 1764448800, "path": "/v2/radar/abc222" }
                ]
              }
            }
        """.trimIndent()

        val manifest = RainViewerTileMath.parseWeatherMapsManifest(manifestJson)
        assertNotNull(manifest)
        assertEquals("https://tilecache.rainviewer.com", manifest!!.host)
        assertEquals(2, manifest.pastFrames.size)

        // Cobertura da caixa IAG-USP 36km no zoom 7 deve cair no tile (47, 72)
        val coverage = RainViewerTileMath.computeCoverage(RadarGeoBounds.USP_36KM, zoom = 7)
        assertEquals(47, coverage.minTileX)
        assertEquals(47, coverage.maxTileX)
        assertEquals(72, coverage.minTileY)
        assertEquals(72, coverage.maxTileY)

        // URL gerada deve respeitar max zoom 7 e Universal Blue (color scheme 2)
        val url = RainViewerTileMath.buildRadarTileUrl(
            host = manifest.host,
            path = manifest.pastFrames.last().path,
            zoom = 10, // deve ser limitado a 7
            tileX = 47,
            tileY = 72
        )
        assertEquals("https://tilecache.rainviewer.com/v2/radar/abc222/512/7/47/72/2/1_0.png", url)
    }

    @Test
    fun testRainViewerUniversalBluePaletteAndDynamicBounds() {
        // Transparente -> NONE
        assertEquals(RainIntensity.NONE, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(0, 0, 0, 0)))
        // Névoa clara translúcida -> NONE
        assertEquals(RainIntensity.NONE, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(40, 120, 118, 100)))
        // Ciano claro (#6CD1EB) -> VERY_LIGHT
        assertEquals(RainIntensity.VERY_LIGHT, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(255, 108, 209, 235)))
        // Azul profundo (#0077AA) -> LIGHT
        assertEquals(RainIntensity.LIGHT, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(255, 0, 119, 170)))
        // Amarelo (#FFD400) -> MODERATE
        assertEquals(RainIntensity.MODERATE, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(255, 255, 212, 0)))
        // Laranja/Vermelho (#FF4400) -> HEAVY
        assertEquals(RainIntensity.HEAVY, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(255, 255, 68, 0)))
        // Magenta (#D9009F) -> INTENSE
        assertEquals(RainIntensity.INTENSE, RadarAnalysisEngine.classifyRainViewerColor(Color.argb(255, 217, 0, 159)))

        // Roundtrip geoToPixel / pixelToGeo para Campinas (fora dos 36km da USP)
        val campinasLat = -22.9056
        val campinasLon = -47.0608
        assertFalse(RadarGeoBounds.USP_36KM.contains(campinasLat, campinasLon))
        val campinasBounds = RadarGeoBounds.forCenter(campinasLat, campinasLon, halfSpanKm = 55.0)
        assertTrue(campinasBounds.contains(campinasLat, campinasLon))

        val px = RadarAnalysisEngine.geoToPixel(campinasLat, campinasLon, bounds = campinasBounds, pixelSize = 640)
        assertNotNull(px)
        assertTrue("px=${px!!.first} deve estar próximo ao centro 320", px.first in 305..335)
        assertTrue("py=${px.second} deve estar próximo ao centro 320", px.second in 305..335)
    }
}
