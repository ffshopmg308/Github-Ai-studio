package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.automation.AutomationConfig
import com.example.automation.AutomationState
import com.example.automation.LogLevel
import com.example.ui.theme.AlertRed
import com.example.ui.theme.ElectricOrange
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceElevated
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.WarmAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LogFilterMode {
  ALL,
  ALERTS,
  SUCCESS,
}

@Composable
fun LogsDiagnosticTabContent(
  state: AutomationState,
  onRefreshStatus: () -> Unit,
  onCopyDiagnostic: () -> Boolean,
  onClearLogs: () -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenOverlaySettings: () -> Unit,
  onOpenNotificationSettings: () -> Unit,
  onOpenBatteryOptimizationSettings: () -> Unit,
  onOpenAppDetailsSettings: () -> Unit,
) {
  var filterMode by rememberSaveable { mutableStateOf(LogFilterMode.ALL) }
  var copiedFeedback by remember { mutableStateOf(false) }

  val filteredLogs =
    remember(state.logs, filterMode) {
      when (filterMode) {
        LogFilterMode.ALL -> state.logs
        LogFilterMode.ALERTS ->
          state.logs.filter { it.level == LogLevel.WARNING || it.level == LogLevel.ERROR }
        LogFilterMode.SUCCESS ->
          state.logs.filter { it.level == LogLevel.SUCCESS }
      }
    }

  Box(
    modifier = Modifier.fillMaxSize(),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item {
        EngineDiagnosticCard(
          state = state,
          onRefreshStatus = onRefreshStatus,
        )
      }

      item {
        PermissionsAuditCard(
          state = state,
          onOpenAccessibilitySettings = onOpenAccessibilitySettings,
          onOpenOverlaySettings = onOpenOverlaySettings,
          onOpenNotificationSettings = onOpenNotificationSettings,
          onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
          onOpenAppDetailsSettings = onOpenAppDetailsSettings,
        )
      }

      item {
        Surface(
          shape = RoundedCornerShape(20.dp),
          color = SlateSurface,
          border = BorderStroke(1.dp, SlateBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column {
                Text(
                  text = "Journaux détaillés",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = "${filteredLogs.size} affichés • ${state.logs.size} au total",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                  onClick = {
                    copiedFeedback = onCopyDiagnostic()
                  },
                  colors =
                    ButtonDefaults.filledTonalButtonColors(
                      containerColor = SlateSurfaceElevated,
                      contentColor = if (copiedFeedback) TelemetryGreen else SkyCyan,
                    ),
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.height(48.dp).testTag("copy_logs_button"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copier les journaux",
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(Modifier.width(6.dp))
                  Text(if (copiedFeedback) "Copié !" else "Copier")
                }

                OutlinedButton(
                  onClick = {
                    copiedFeedback = false
                    onClearLogs()
                  },
                  border = BorderStroke(1.dp, SlateBorder),
                  colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                  modifier = Modifier.height(48.dp).testTag("clear_logs_button"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Effacer les journaux",
                    modifier = Modifier.size(16.dp),
                  )
                  Spacer(Modifier.width(4.dp))
                  Text("Effacer")
                }
              }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilterChip(
                selected = filterMode == LogFilterMode.ALL,
                onClick = { filterMode = LogFilterMode.ALL },
                label = { Text("Tous (${state.logs.size})") },
                colors =
                  FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ElectricOrange.copy(alpha = 0.2f),
                    selectedLabelColor = ElectricOrange,
                  ),
                modifier = Modifier.testTag("filter_logs_all"),
              )
              val alertCount = state.logs.count { it.level == LogLevel.WARNING || it.level == LogLevel.ERROR }
              FilterChip(
                selected = filterMode == LogFilterMode.ALERTS,
                onClick = { filterMode = LogFilterMode.ALERTS },
                label = { Text("Alertes ($alertCount)") },
                colors =
                  FilterChipDefaults.filterChipColors(
                    selectedContainerColor = WarmAmber.copy(alpha = 0.2f),
                    selectedLabelColor = WarmAmber,
                  ),
                modifier = Modifier.testTag("filter_logs_alerts"),
              )
              val successCount = state.logs.count { it.level == LogLevel.SUCCESS }
              FilterChip(
                selected = filterMode == LogFilterMode.SUCCESS,
                onClick = { filterMode = LogFilterMode.SUCCESS },
                label = { Text("Succès ($successCount)") },
                colors =
                  FilterChipDefaults.filterChipColors(
                    selectedContainerColor = TelemetryGreen.copy(alpha = 0.2f),
                    selectedLabelColor = TelemetryGreen,
                  ),
                modifier = Modifier.testTag("filter_logs_success"),
              )
            }
          }
        }
      }

      if (filteredLogs.isEmpty()) {
        item {
          Surface(
            shape = RoundedCornerShape(18.dp),
            color = SlateSurface,
            border = BorderStroke(1.dp, SlateBorder),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "Aucun événement dans cette catégorie pour le moment.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(18.dp),
            )
          }
        }
      } else {
        items(filteredLogs, key = { it.id }) { entry ->
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = SlateSurface,
            border =
              BorderStroke(
                1.dp,
                when (entry.level) {
                  LogLevel.ERROR -> AlertRed.copy(alpha = 0.4f)
                  LogLevel.WARNING -> WarmAmber.copy(alpha = 0.35f)
                  LogLevel.SUCCESS -> TelemetryGreen.copy(alpha = 0.28f)
                  LogLevel.INFO -> SlateBorder
                },
              ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
              LogRowItem(entry = entry)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun EngineDiagnosticCard(
  state: AutomationState,
  onRefreshStatus: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Memory,
            contentDescription = null,
            tint = SkyCyan,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Diagnostic moteur temps réel",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
        FilledTonalButton(
          onClick = onRefreshStatus,
          colors =
            ButtonDefaults.filledTonalButtonColors(
              containerColor = SlateSurfaceElevated,
              contentColor = MaterialTheme.colorScheme.onSurface,
            ),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          modifier = Modifier.height(48.dp).testTag("refresh_diagnostic_button"),
        ) {
          Icon(Icons.Rounded.Refresh, contentDescription = "Actualiser", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Actualiser")
        }
      }

      HorizontalDivider(color = SlateBorder)

      DiagnosticKeyValueRow("État moteur", "${state.phase.label} • ${state.diagnosticTickCount} cycles")
      DiagnosticKeyValueRow("Fenêtre capturée", "${state.diagnosticWindowPkg} (${state.diagnosticWindowCount} fen.)")
      DiagnosticKeyValueRow("Éléments lus", "${state.diagnosticNodeCount} nœuds/OCR • Latence ${state.lastReactionLatencyMs} ms")
      DiagnosticKeyValueRow("Dernière décision", state.diagnosticLastDecision)
      DiagnosticKeyValueRow("Info OSD", state.hudTelemetry)
      if (state.diagnosticLastTickMs > 0L) {
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        DiagnosticKeyValueRow("Dernier battement", fmt.format(Date(state.diagnosticLastTickMs)))
      }
    }
  }
}

@Composable
private fun DiagnosticKeyValueRow(
  label: String,
  value: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(126.dp),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun PermissionsAuditCard(
  state: AutomationState,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenOverlaySettings: () -> Unit,
  onOpenNotificationSettings: () -> Unit,
  onOpenBatteryOptimizationSettings: () -> Unit,
  onOpenAppDetailsSettings: () -> Unit,
) {
  val overlaySupported = AutomationConfig.isOverlayPermissionSupported(state.androidSdkInt)
  val allCriticalOk =
    state.isAccessibilityEnabled &&
      state.isServiceConnected &&
      (!overlaySupported || state.isOverlayPermissionGranted) &&
      state.isNotificationPermissionGranted &&
      state.isBatteryOptimizationIgnored

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = SlateSurface,
    border =
      BorderStroke(
        1.dp,
        if (allCriticalOk) TelemetryGreen.copy(alpha = 0.4f) else WarmAmber.copy(alpha = 0.45f),
      ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.VerifiedUser,
          contentDescription = null,
          tint = if (allCriticalOk) TelemetryGreen else WarmAmber,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "Audit des permissions",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      PermissionAuditRow(
        label = "Accessibilité Android",
        detail = if (state.isAccessibilityEnabled) "Activée dans les paramètres" else "Requis pour lire et cliquer",
        ok = state.isAccessibilityEnabled,
        onFixClick = if (!state.isAccessibilityEnabled) onOpenAccessibilitySettings else null,
      )
      PermissionAuditRow(
        label = "Service lié (PR BOT)",
        detail = if (state.isServiceConnected) "Connecté au système" else "Désactivez puis réactivez dans Accessibilité",
        ok = state.isServiceConnected,
        onFixClick = if (!state.isServiceConnected) onOpenAccessibilitySettings else null,
      )
      if (overlaySupported) {
        PermissionAuditRow(
          label = "Superposition flottante (OSD)",
          detail = if (state.isOverlayPermissionGranted) "Autorisée" else "Requis pour afficher l'OSD partout",
          ok = state.isOverlayPermissionGranted,
          onFixClick = if (!state.isOverlayPermissionGranted) onOpenOverlaySettings else null,
        )
      }
      PermissionAuditRow(
        label = "Notifications (Android 13+)",
        detail = if (state.isNotificationPermissionGranted) "Autorisées" else "Requis pour maintenir le bot actif en arrière-plan",
        ok = state.isNotificationPermissionGranted,
        onFixClick = if (!state.isNotificationPermissionGranted) onOpenNotificationSettings else null,
      )
      PermissionAuditRow(
        label = "Batterie sans restriction",
        detail = if (state.isBatteryOptimizationIgnored) "Optimisation désactivée ✓" else "Recommandé pour éviter l'arrêt sans surveillance",
        ok = state.isBatteryOptimizationIgnored,
        onFixClick = if (!state.isBatteryOptimizationIgnored) onOpenBatteryOptimizationSettings else null,
      )
      PermissionAuditRow(
        label = "OCR + Capture écran",
        detail =
          when {
            !state.isOcrSupportedOnDevice -> "Android < 11 : mode Arbre avancé"
            state.effectiveOcrEnabled -> "Actif (Android ${state.androidRelease})"
            else -> "Désactivé manuellement dans Calibration"
          },
        ok = state.effectiveOcrEnabled || !state.isOcrSupportedOnDevice,
        onFixClick = null,
      )
      PermissionAuditRow(
        label = "Service arrière-plan (KeepAlive)",
        detail = if (state.isKeepAliveServiceActive) "Actif ✓" else "Se lance automatiquement au démarrage",
        ok = state.isKeepAliveServiceActive || !state.isRunning,
        onFixClick = null,
      )

      OutlinedButton(
        onClick = onOpenAppDetailsSettings,
        border = BorderStroke(1.dp, SlateBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_app_details_btn"),
      ) {
        Icon(
          imageVector = Icons.Rounded.SettingsApplications,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Infos appli (Paramètres restreints Android 13+)")
      }
    }
  }
}

@Composable
private fun PermissionAuditRow(
  label: String,
  detail: String,
  ok: Boolean,
  onFixClick: (() -> Unit)?,
) {
  val accent = if (ok) TelemetryGreen else WarmAmber
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(SlateSurfaceElevated)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier =
        Modifier.size(26.dp)
          .clip(CircleShape)
          .background(accent.copy(alpha = 0.16f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(16.dp),
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = detail,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (onFixClick != null) {
      FilledTonalButton(
        onClick = onFixClick,
        colors =
          ButtonDefaults.filledTonalButtonColors(
            containerColor = accent.copy(alpha = 0.2f),
            contentColor = accent,
          ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        modifier = Modifier.height(48.dp),
      ) {
        Text("Corriger", fontWeight = FontWeight.Bold)
      }
    }
  }
}
