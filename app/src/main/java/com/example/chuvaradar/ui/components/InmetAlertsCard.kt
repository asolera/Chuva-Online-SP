package com.example.chuvaradar.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.chuvaradar.data.InmetAlert
import com.example.chuvaradar.data.InmetAlertsUiState
import com.example.chuvaradar.data.InmetSeverity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Exibe os alertas meteorológicos oficiais do INMET (via API pública do RadarMeteorológico)
 * filtrados exclusivamente para o município do endereço configurado no app.
 */
@Composable
fun InmetAlertsCard(
    state: InmetAlertsUiState,
    fallbackLocationLabel: String,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val municipalityName = state.resolvedMunicipality?.name ?: fallbackLocationLabel
    val updatedLabel = rememberFormattedUpdateTime(state.lastUpdatedMillis)

    when {
        // 1. Carregamento inicial sem cache
        state.isLoading && state.activeAlerts.isEmpty() -> {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF0F1E36),
                border = BorderStroke(1.dp, Color(0xFF1E3A63)),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inmet_alerts_loading_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF38BDF8)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.inmet_alerts_loading, municipalityName),
                        fontSize = 12.5.sp,
                        color = Color(0xFFCBD5E1)
                    )
                }
            }
        }

        // 2. Alertas oficiais ativos para o município configurado
        state.activeAlerts.isNotEmpty() -> {
            val highestSeverity = state.activeAlerts.maxByOrNull { it.severity.priority }?.severity
                ?: InmetSeverity.POTENTIAL_DANGER
            val palette = severityColors(highestSeverity)

            Card(
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inmet_alerts_active_card"),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0F1E36)),
                border = BorderStroke(1.5.dp, palette.accent.copy(alpha = 0.75f)),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    // Cabeçalho da seção de alertas
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = stringResource(R.string.inmet_alerts_title),
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = stringResource(R.string.inmet_alerts_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = palette.accent.copy(alpha = 0.22f)
                                    ) {
                                        Text(
                                            text = "${state.activeAlerts.size}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.textPrimary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "$municipalityName - SP${if (updatedLabel != null) " • $updatedLabel" else ""}",
                                    fontSize = 11.sp,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }

                        IconButton(
                            onClick = onRefresh,
                            enabled = !state.isRefreshing,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_refresh_inmet_alerts")
                        ) {
                            if (state.isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.accent
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.inmet_alerts_refresh_desc),
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Lista de alertas ativos do município (ordenados por gravidade)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.activeAlerts.forEachIndexed { idx, alert ->
                            InmetAlertItemRow(
                                alert = alert,
                                defaultExpanded = idx == 0 && state.activeAlerts.size == 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Rodapé com atribuição oficial clicável
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                try {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://radarmeteorologico.com.br/mapa")
                                    )
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.inmet_alerts_source_footer),
                            fontSize = 10.5.sp,
                            color = Color(0xFF64748B)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = stringResource(R.string.inmet_alerts_open_source_desc),
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // 3. Erro de rede sem cache prévio
        state.errorMessage != null && state.lastUpdatedMillis == 0L -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF0F1E36),
                border = BorderStroke(1.dp, Color(0xFF1E3A63)),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inmet_alerts_error_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = state.errorMessage,
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                    TextButton(onClick = onRefresh) {
                        Text(
                            text = stringResource(R.string.cantareira_retry),
                            fontSize = 12.sp,
                            color = Color(0xFF38BDF8),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 4. Sem alertas ativos para o município configurado (pílula discreta de tranquilidade)
        else -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF0F1E36),
                border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.35f)),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inmet_alerts_clear_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF10B981).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GppGood,
                                contentDescription = stringResource(R.string.inmet_alerts_clear_desc),
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.inmet_alerts_none_for_city, municipalityName),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFE2E8F0)
                            )
                            Text(
                                text = buildString {
                                    append("INMET via RadarMeteorológico")
                                    if (updatedLabel != null) append(" • $updatedLabel")
                                },
                                fontSize = 10.5.sp,
                                color = Color(0xFF64748B)
                            )
                        }
                    }

                    IconButton(
                        onClick = onRefresh,
                        enabled = !state.isRefreshing,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_refresh_inmet_alerts")
                    ) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF10B981)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.inmet_alerts_refresh_desc),
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InmetAlertItemRow(
    alert: InmetAlert,
    defaultExpanded: Boolean
) {
    var expanded by rememberSaveable(alert.id) { mutableStateOf(defaultExpanded) }
    val palette = severityColors(alert.severity)
    val hasDetails = alert.description.isNotBlank() || alert.instructions.isNotBlank()

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.container,
        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = hasDetails) { expanded = !expanded }
            .testTag("inmet_alert_item_${alert.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = palette.accent.copy(alpha = 0.24f)
                    ) {
                        Text(
                            text = alert.severity.label.uppercase(Locale("pt", "BR")),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = alert.event,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = alert.formattedPeriod,
                            fontSize = 11.5.sp,
                            color = palette.textSecondary
                        )
                    }
                }

                if (hasDetails) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "Recolher detalhes" else "Ver riscos e instruções",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded && hasDetails,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(color = palette.accent.copy(alpha = 0.25f))
                    Spacer(modifier = Modifier.height(8.dp))

                    if (alert.description.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.inmet_alerts_risks_label),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = alert.description,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = Color(0xFFE2E8F0)
                        )
                    }

                    if (alert.instructions.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.inmet_alerts_instructions_label),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = alert.instructions,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }
        }
    }
}

private data class SeverityColorPalette(
    val container: Color,
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color
)

private fun severityColors(severity: InmetSeverity): SeverityColorPalette {
    return when (severity) {
        InmetSeverity.GREAT_DANGER -> SeverityColorPalette(
            container = Color(0xFF450A0A).copy(alpha = 0.85f),
            accent = Color(0xFFEF4444),
            textPrimary = Color(0xFFFECACA),
            textSecondary = Color(0xFFFCA5A5)
        )
        InmetSeverity.DANGER -> SeverityColorPalette(
            container = Color(0xFF431407).copy(alpha = 0.85f),
            accent = Color(0xFFF97316),
            textPrimary = Color(0xFFFED7AA),
            textSecondary = Color(0xFFFDBA74)
        )
        InmetSeverity.POTENTIAL_DANGER -> SeverityColorPalette(
            container = Color(0xFF422006).copy(alpha = 0.85f),
            accent = Color(0xFFFACC15),
            textPrimary = Color(0xFFFEF08A),
            textSecondary = Color(0xFFFDE047)
        )
        InmetSeverity.UNKNOWN -> SeverityColorPalette(
            container = Color(0xFF0C2340).copy(alpha = 0.9f),
            accent = Color(0xFF38BDF8),
            textPrimary = Color(0xFFBAE6FD),
            textSecondary = Color(0xFF7DD3FC)
        )
    }
}

private fun rememberFormattedUpdateTime(millis: Long): String? {
    if (millis <= 0L) return null
    val fmt = SimpleDateFormat("HH:mm", Locale("pt", "BR")).apply {
        timeZone = TimeZone.getTimeZone("America/Sao_Paulo")
    }
    return fmt.format(Date(millis))
}
