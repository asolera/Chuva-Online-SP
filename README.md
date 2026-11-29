# Chuva Radar SP

Aplicativo Android desenvolvido em **Kotlin** e **Jetpack Compose** para monitoramento de chuva em tempo real na Região Metropolitana e no Estado de São Paulo, com **radar duplo alternável (IAG-USP 36 km + RainViewer)**, **alertas oficiais do INMET filtrados por município (IBGE)**, previsão meteorológica horária e de 8 dias e acompanhamento diário do volume armazenado do **Sistema Cantareira**.

---

## Funcionalidades Principais

- **Nowcasting em Tempo Real (Próximos 60 min — Radar Duplo):**
  - Utiliza o **Radar Meteorológico IAG-USP (raio de 36 km)** como padrão na Grande São Paulo — aplicando remoção de fundo, despeckle e supressão multitemporal de *ground clutter* — e oferece alternância direta para o **RainViewer** (mesma base de radar ao vivo do `radarmeteorologico.com.br/mapa`), com classificação dedicada para a paleta *Universal Blue*.
  - Calcula o vetor de deslocamento das nuvens (velocidade em km/h e direção) e projeta a chegada e a intensidade da chuva no endereço escolhido em intervalos de `+0m`, `+15m`, `+30m`, `+45m` e `+60m` em ambas as fontes.
  - Extrai a data/hora real da captura com **OCR (ML Kit)** / legenda HTML / cabeçalhos HTTP e exibe alerta automático caso o servidor do radar esteja desatualizado (> 1 hora), pausando notificações falsas e oferecendo um botão rápido para alternar para o **RainViewer**.
- **Alertas Oficiais do INMET (Focados no Endereço Configurado):**
  - Integração com a API pública do **RadarMeteorológico** (`/api/v1/alertas?uf=SP` e `/api/v1/cidades?uf=SP`), respeitando os intervalos oficiais de cache (10 min para alertas e 24 h para municípios).
  - Resolve automaticamente o município paulista e o **código IBGE** do endereço ativo, exibindo na tela inicial **exclusivamente** os alertas oficiais em vigor para aquela cidade, ordenados por severidade (*Grande Perigo*, *Perigo* e *Perigo Potencial*), com vigência e seção expansível de riscos e instruções da Defesa Civil.
- **Radar Ao Vivo Alternável, Cidades de SP & Mapa de Distritos:**
  - Controle segmentado (*toggle*) direto no card do radar para alternar entre **IAG-USP 36km** e **RainViewer**, com *zoom/pan*, reprodução em loop, controle quadro a quadro, pino de localização do usuário, anéis de distância, estilo **OSM Padrão / Dark** e legenda de cores adaptativa.
  - Busca de locais expandida para os **645 municípios do Estado de São Paulo** com autocomplete instantâneo pelo catálogo IBGE e geocodificação estadual; ao escolher cidades paulistas fora dos 36 km da USP (ex.: Campinas, Santos, Sorocaba, Ribeirão Preto), o app centraliza automaticamente o **RainViewer** sobre mapa base OpenStreetMap dinâmico em cache.
  - Aba **Distritos SP** com polígonos dos distritos da capital (`sp_districts.json`), status de chuva por região e seleção rápida como endereço ativo.
- **Card "Vai chover hoje?" (Sim / Talvez / Não):**
  - Resposta direta e visual baseada nas horas restantes do dia atual na API **Open-Meteo** (probabilidade máxima e acumulado em mm) integrada à detecção de chuva ativa no radar ao vivo.
- **Previsão do Tempo (Gráfico Horário de Chuva + 8 Dias):**
  - Gráfico interativo em degraus de probabilidade de chuva (`00:00` a `21:00`) com toque/arraste para inspecionar hora, probabilidade (`%`), volume (`mm`), temperatura e condição.
  - Faixa horizontal dos próximos **8 dias** com ícones meteorológicos desenhados em Canvas, temperaturas máxima/mínima e seleção do dia para atualizar o gráfico horário acima.
  - Atualiza automaticamente de acordo com a latitude/longitude do endereço ativo (GPS, busca por endereço/cidade paulista ou predefinições).
- **Monitoramento do Sistema Cantareira (SABESP):**
  - Consulta a série diária dos últimos **30 dias** no portal oficial **Mananciais da SABESP** (Local 64).
  - Exibe volume útil atual (`%`), faixa operacional ANA/DAEE (Normal, Atenção, Alerta, Restrição, Especial), variação diária/30d, chuva no dia/mês e gráfico interativo com cache em disco.
- **Widget na Tela Inicial & Alertas em Segundo Plano:**
  - App Widget (`ChuvaRadarWidgetProvider`) com resumo rápido de chuva e botão de atualização manual.
  - Verificação periódica em segundo plano (`RadarAlarmReceiver`) e notificações de aproximação de chuva (`RadarNotificationHelper`).

---

## Fontes de Dados

| Módulo | Fonte | Observação |
| :--- | :--- | :--- |
| Radar de Chuva Padrão (36 km) | [IAG-USP Chuva Online / Starnet](https://www.chuvaonline.iag.usp.br/animacao_36km.php) | Imagens de loop do radar Pelletron (USP) na Grande SP |
| Radar Alternável (Estado de SP) | [RainViewer Weather Maps API](https://www.rainviewer.com/api.html) | Mesma base de radar de `radarmeteorologico.com.br/mapa` (`z ≤ 7`, 512px, paleta *Universal Blue*) |
| Alertas Oficiais INMET & Cidades SP | [RadarMeteorológico API Pública](https://radarmeteorologico.com.br/api-publica) | Gratuita e sem API key (`/api/v1/alertas?uf=SP` e `/api/v1/cidades?uf=SP`) |
| Previsão Horária & 8 Dias | [Open-Meteo Weather API](https://open-meteo.com/) | Aberta e gratuita, sem necessidade de API key |
| Sistema Cantareira | [Portal Mananciais SABESP](https://mananciais.sabesp.com.br/) | API oficial de resumo diário (Local 64) |
| Base Cartográfica / Distritos | OpenStreetMap / CartoDB + GeoJSON local | Assets pré-empacotados para Grande SP + tiles dinâmicos em cache para cidades paulistas |

---

## Arquitetura e Estrutura do Projeto

O projeto segue o padrão **MVVM** com repositórios singleton, `StateFlow` e cache em disco para abertura rápida e resiliência offline.

```text
app/src/main/java/com/example/
├── MainActivity.kt
├── ui/theme/                              # Tema Material 3 (cores, tipografia)
└── chuvaradar/
    ├── background/
    │   ├── RadarAlarmReceiver.kt          # Verificação periódica em segundo plano
    │   └── RadarNotificationHelper.kt     # Notificações de aproximação de chuva
    ├── data/
    │   ├── RadarModels.kt                 # RadarSource, RadarGeoBounds, nowcast e endereços (IBGE)
    │   ├── RainIntensity.kt               # Classificação de intensidade (dBZ / cores)
    │   ├── RadarRepository.kt             # Orquestração dual-source (IAG-USP + RainViewer) e cache
    │   ├── RainViewerProvider.kt          # Tiles RainViewer (Web Mercator) e mapas base OSM dinâmicos
    │   ├── RadarTimestampParser.kt        # Leitura de timestamp (OCR + HTML + HTTP)
    │   ├── InmetAlertModels.kt            # Modelos de alertas INMET, severidade e municípios SP
    │   ├── RadarMeteorologicoParser.kt    # Parser defensivo (/alertas e /cidades) e matcher IBGE
    │   ├── InmetAlertRepository.kt        # Cliente API RadarMeteorológico + cache (10m / 24h)
    │   ├── DistrictData.kt                # Modelo de distritos e presets de SP com IBGE
    │   ├── OpenStreetMapProvider.kt       # Carregamento do mapa base e distritos da capital
    │   ├── UserPreferencesDataStore.kt    # Preferências e histórico de endereços + IBGE (DataStore)
    │   ├── WeatherForecastModels.kt       # Modelos WMO, previsão horária/diária e veredito
    │   ├── OpenMeteoParser.kt             # Parser Open-Meteo e lógica "Vai chover hoje?"
    │   ├── WeatherForecastRepository.kt   # Cliente Open-Meteo + cache em disco
    │   ├── CantareiraModels.kt            # Modelos e faixas ANA/DAEE do Cantareira
    │   ├── SabespCantareiraParser.kt      # Parser resiliente SABESP (v4 + clássico)
    │   └── CantareiraRepository.kt        # Coleta paralela de 30 dias + cache em disco
    ├── engine/
    │   └── RadarAnalysisEngine.kt         # Fluxo óptico, clutter, paleta USP/RainViewer e nowcasting
    ├── ui/
    │   ├── RadarViewModel.kt              # Estado central (radar duplo, alertas INMET, previsão e Cantareira)
    │   ├── RadarMainScreen.kt             # Tela principal com cards, alertas e abas
    │   └── components/
    │       ├── NowcastHeroCard.kt         # Card principal de nowcasting (60 min) e fonte ativa
    │       ├── InmetAlertsCard.kt         # Alertas oficiais do INMET filtrados por município
    │       ├── RadarViewer.kt             # Visualizador animado com toggle USP/RainViewer e gestos
    │       ├── DistrictMinimap.kt         # Mapa interativo dos distritos de SP
    │       ├── RainTodayVerdictCard.kt    # Card "Vai chover hoje?" (Sim / Talvez / Não)
    │       ├── WeatherForecastCard.kt     # Gráfico em degraus + previsão de 8 dias
    │       ├── WeatherConditionIcon.kt    # Ícones meteorológicos em Canvas
    │       ├── CantareiraVolumeCard.kt    # Card e gráfico interativo de 30d da SABESP
    │       ├── AddressSelectorSheet.kt    # Seleção de endereço (GPS, cidades SP/IBGE, busca e favoritos)
    │       └── SettingsSheet.kt           # Configurações de notificações e testes
    └── widget/
        └── ChuvaRadarWidgetProvider.kt    # Widget Android para tela inicial
```

---

## Tecnologias Utilizadas

- **Kotlin** + **Coroutines / StateFlow**
- **Jetpack Compose** + **Material Design 3**
- **OkHttp** para requisições HTTP/HTTPS
- **Jetpack DataStore Preferences** para persistência de preferências e endereços recentes
- **Google Play Services Location** para obtenção opcional de localização via GPS
- **ML Kit Text Recognition** para extração de data/hora nos frames do radar
- **JUnit 4** + **Robolectric** para testes unitários locais

---

## Como Compilar e Testar

### Requisitos
- JDK 11+
- Android SDK configurado (`ANDROID_SDK_ROOT`) — **compileSdk / targetSdk 36**, **minSdk 24**
- Não é necessária nenhuma chave de API externa para radar (IAG-USP / RainViewer), alertas INMET (RadarMeteorológico), previsão Open-Meteo ou Sistema Cantareira.

### Comandos principais

```bash
# Compilar o APK de debug
gradle assembleDebug

# Executar os testes unitários e Robolectric
gradle :app:testDebugUnitTest
```

### Suíte de Testes Unitários (`app/src/test/java/com/example/`)
- `RadarAnalysisEngineTest.kt` — motor de nowcasting, clutter e detecção de chuva
- `RadarMeteorologicoIntegrationTest.kt` — parsing de alertas INMET e filtro estrito por IBGE, busca de municípios paulistas, matemática de tiles RainViewer (`z = 7`) e paleta *Universal Blue*
- `RadarTimestampParserTest.kt` — parsing de timestamps e detecção de atraso do radar
- `GestureTransformTest.kt` — transformações de zoom e pan no radar
- `OpenMeteoParserTest.kt` — parsing da API Open-Meteo, cache e veredito "Vai chover hoje?"
- `SabespCantareiraParserTest.kt` — parsing SABESP (API v4 e clássica) e faixas ANA/DAEE
- `ExampleRobolectricTest.kt` — verificação de inicialização do app
