package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AttachMoney
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.automation.AutomationLogEntry
import com.example.automation.AutomationPhase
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

@Composable
fun AccessibilityBannerCard(
  isEnabled: Boolean,
  isServiceConnected: Boolean = isEnabled,
  onEnableClick: () -> Unit,
) {
  val fullyReady = isEnabled && isServiceConnected
  val accentColor by
    animateColorAsState(
      targetValue =
        when {
          fullyReady -> TelemetryGreen
          isEnabled && !isServiceConnected -> AlertRed
          else -> WarmAmber
        },
      animationSpec = tween(250),
      label = "accessibility_accent",
    )

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(42.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(accentColor.copy(alpha = 0.14f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector =
              when {
                fullyReady -> Icons.Rounded.CheckCircle
                isEnabled && !isServiceConnected -> Icons.Rounded.WarningAmber
                else -> Icons.Rounded.AccessibilityNew
              },
            contentDescription = null,
            tint = accentColor,
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              when {
                fullyReady -> "Accessibilité active"
                isEnabled && !isServiceConnected -> "Service d'accessibilité non lié"
                else -> "Permission d'accessibilité requise"
              },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              when {
                fullyReady ->
                  "PR BOT peut lire l'écran, piloter Chrome/Brave/Instagram et afficher le compteur flottant."
                isEnabled && !isServiceConnected ->
                  "Le paramètre est coché mais Android n'a pas démarré le service : désactivez puis réactivez PR BOT Automatisation."
                else ->
                  "Paramètres → Accessibilité → PR BOT Automatisation → Activer pour autoriser les clics."
              },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (!fullyReady) {
        Button(
          onClick = onEnableClick,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = if (isEnabled && !isServiceConnected) AlertRed else WarmAmber,
              contentColor = if (isEnabled && !isServiceConnected) Color.White else Color(0xFF0A0E17),
            ),
          shape = RoundedCornerShape(12.dp),
          modifier =
            Modifier.fillMaxWidth()
              .height(48.dp)
              .testTag("enable_accessibility_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.AccessibilityNew,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = if (isEnabled && !isServiceConnected) "Réactiver l'accessibilité" else "Activer l'accessibilité",
            fontWeight = FontWeight.Bold,
          )
        }
      }
    }
  }
}

@Composable
fun NotificationPermissionBannerCard(
  isGranted: Boolean,
  onEnableClick: () -> Unit,
) {
  if (isGranted) return

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SkyCyan.copy(alpha = 0.45f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(42.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(SkyCyan.copy(alpha = 0.14f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Notifications,
            contentDescription = null,
            tint = SkyCyan,
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Notifications recommandées (Android 13+)",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              "Autorisez les notifications pour afficher le service permanent et éviter les coupures en arrière-plan.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Button(
        onClick = onEnableClick,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = SkyCyan,
            contentColor = Color(0xFF0A0E17),
          ),
        shape = RoundedCornerShape(12.dp),
        modifier =
          Modifier.fillMaxWidth()
            .height(48.dp)
            .testTag("enable_notifications_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.Notifications,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Autoriser les notifications", fontWeight = FontWeight.Bold)
      }
    }
  }
}

@Composable
fun OverlayPermissionBannerCard(
  isGranted: Boolean,
  onEnableClick: () -> Unit,
) {
  val accentColor by
    animateColorAsState(
      targetValue = if (isGranted) TelemetryGreen else ElectricOrange,
      animationSpec = tween(250),
      label = "overlay_accent",
    )

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(42.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(accentColor.copy(alpha = 0.14f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector =
              if (isGranted) Icons.Rounded.CheckCircle else Icons.Rounded.Layers,
            contentDescription = null,
            tint = accentColor,
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              if (isGranted) "Superposition flottante active"
              else "Superposition sur d'autres applis",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              if (isGranted) {
                "Le menu OSD style MSI Afterburner peut s'afficher au-dessus de Brave, Chrome et Instagram."
              } else {
                "Autorisez « Superposer aux autres applis » pour afficher le menu flottant et ses contrôles partout."
              },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (!isGranted) {
        Button(
          onClick = onEnableClick,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = ElectricOrange,
              contentColor = Color.White,
            ),
          shape = RoundedCornerShape(12.dp),
          modifier =
            Modifier.fillMaxWidth()
              .height(48.dp)
              .testTag("enable_overlay_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Layers,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text("Autoriser la superposition", fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}

@Composable
fun BatteryOptimizationBannerCard(
  isIgnored: Boolean,
  onEnableClick: () -> Unit,
) {
  if (isIgnored) return

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, WarmAmber.copy(alpha = 0.45f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(42.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(WarmAmber.copy(alpha = 0.14f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.BatteryChargingFull,
            contentDescription = null,
            tint = WarmAmber,
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Éviter l'arrêt en arrière-plan",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              "Réglez la batterie de PR BOT sur « Sans restriction » / « Ne pas optimiser » pour éviter la fermeture du bot et du menu flottant par le système.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Button(
        onClick = onEnableClick,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = WarmAmber,
            contentColor = Color(0xFF0A0E17),
          ),
        shape = RoundedCornerShape(12.dp),
        modifier =
          Modifier.fillMaxWidth()
            .height(48.dp)
            .testTag("enable_battery_optimization_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.BatteryChargingFull,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text("Désactiver la restriction batterie", fontWeight = FontWeight.Bold)
      }
    }
  }
}

@Composable
fun DeviceCompatibilityBannerCard(state: AutomationState) {
  val isFullMode = state.isOcrSupportedOnDevice
  val accentColor = if (isFullMode) SkyCyan else WarmAmber

  Surface(
    shape = RoundedCornerShape(18.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "Android ${state.androidRelease} (API ${state.androidSdkInt})",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Surface(
          shape = CircleShape,
          color = accentColor.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
        ) {
          Text(
            text = if (isFullMode) "Mode Complet 11+" else "Compatibilité 7.1–10",
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }
      Text(
        text =
          if (isFullMode) {
            "Arbre d'accessibilité + OCR ML Kit + détection couleur actifs sur cet appareil."
          } else {
            "OCR indisponible avant Android 11 : mode Arbre avancé activé (menu flottant automatique sans permission extra sur Android 7.1). Installez Instagram Lite pour une fiabilité maximale sur Android 7.1–10."
          },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text =
          if (state.isInstagramLiteInstalled) {
            "Instagram Lite : détecté ✓ (bascule via Applis récentes 3 boutons)"
          } else {
            "Instagram Lite : non installé (fonctionne directement dans le navigateur)"
          },
        style = MaterialTheme.typography.labelSmall,
        color = if (state.isInstagramLiteInstalled) TelemetryGreen else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
fun HeroTelemetryCard(state: AutomationState) {
  val progress =
    (state.currentCycleLoops.toFloat() / state.maxLoopsPerCycle.coerceAtLeast(1).toFloat())
      .coerceIn(0f, 1f)

  val phaseColor =
    when {
      !state.isRunning -> MaterialTheme.colorScheme.onSurfaceVariant
      state.isPaused -> WarmAmber
      state.phase == AutomationPhase.COOLDOWN_PAUSE -> WarmAmber
      state.phase == AutomationPhase.ERROR -> AlertRed
      else -> TelemetryGreen
    }

  Surface(
    shape = RoundedCornerShape(24.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .drawBehind {
            drawCircle(
              brush =
                Brush.radialGradient(
                  colors =
                    listOf(
                      ElectricOrange.copy(alpha = 0.16f),
                      Color.Transparent,
                    ),
                  center = Offset(size.width * 0.88f, size.height * 0.15f),
                  radius = size.width * 0.65f,
                ),
            )
          }
          .padding(20.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text(
              text = "TÂCHES RÉUSSIES & GAINS",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Vérifiées : ${state.verifiedCount}",
              style = MaterialTheme.typography.displaySmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = "Gains estimés : ${state.formattedEarningsUsd} • Réussite : ${state.successRatePercent}%",
              style = MaterialTheme.typography.labelMedium,
              color = TelemetryGreen,
            )
          }

          Surface(
            shape = CircleShape,
            color = phaseColor.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.45f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Box(
                modifier =
                  Modifier.size(8.dp)
                    .clip(CircleShape)
                    .background(phaseColor),
              )
              Text(
                text =
                  when {
                    !state.isRunning -> "Prêt"
                    state.isPaused -> "Pause"
                    else -> "Actif"
                  },
                style = MaterialTheme.typography.labelMedium,
                color = phaseColor,
              )
            }
          }
        }

        // Active Phase & Timer Pill
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = SlateSurfaceElevated,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector =
                when (state.phase) {
                  AutomationPhase.COOLDOWN_PAUSE -> Icons.Rounded.Schedule
                  AutomationPhase.WAITING_POST_VERIFY -> Icons.Rounded.Schedule
                  else -> Icons.Rounded.Bolt
                },
              contentDescription = null,
              tint = ElectricOrange,
              modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = state.phase.label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              val subDetail =
                when {
                  state.phase == AutomationPhase.COOLDOWN_PAUSE ->
                    "Reprise automatique dans ${formatDurationMs(state.cooldownRemainingMs)}"
                  state.phase == AutomationPhase.WAITING_POST_VERIFY ->
                    "Attente calibrée : ${(state.postVerifyRemainingMs / 1000L) + 1} s"
                  !state.activeTargetHandle.isNullOrBlank() ->
                    "Profil ciblé : ${state.activeTargetHandle}"
                  else -> "Cible : pr.social/tasks"
                }
              Text(
                text = subDetail,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        // 50-loop cycle progress bar
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Cycle en cours avant pause 35 min",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "${state.currentCycleLoops} / ${state.maxLoopsPerCycle}",
              style = MaterialTheme.typography.labelMedium,
              color = SkyCyan,
            )
          }
          LinearProgressIndicator(
            progress = { progress },
            modifier =
              Modifier.fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape),
            color = ElectricOrange,
            trackColor = SlateSurfaceElevated,
          )
        }
      }
    }
  }
}

@Composable
fun MetricsStrip(state: AutomationState) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      MetricTile(
        title = "Gains estimés",
        value = state.formattedEarningsUsd,
        icon = Icons.Rounded.AttachMoney,
        accent = TelemetryGreen,
        modifier = Modifier.weight(1f),
      )
      MetricTile(
        title = "Taux de réussite",
        value = "${state.successRatePercent}%",
        icon = Icons.Rounded.Verified,
        accent = TelemetryGreen,
        modifier = Modifier.weight(1f),
      )
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      MetricTile(
        title = "Boucles cycle",
        value = "${state.currentCycleLoops}/${state.maxLoopsPerCycle}",
        icon = Icons.Rounded.Loop,
        accent = SkyCyan,
        modifier = Modifier.weight(1f),
      )
      MetricTile(
        title = "Places prises",
        value = "${state.skippedFullCount}",
        icon = Icons.Rounded.SkipNext,
        accent = WarmAmber,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun MetricTile(
  title: String,
  value: String,
  icon: ImageVector,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = title,
        tint = accent,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = value,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
      )
      Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}

@Composable
fun PipelineStepRow(
  stepNumber: Int,
  title: String,
  detail: String,
  isActive: Boolean,
) {
  val bgColor = if (isActive) ElectricOrange.copy(alpha = 0.14f) else SlateSurfaceElevated
  val borderColor = if (isActive) ElectricOrange else Color.Transparent

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(bgColor)
        .border(1.dp, borderColor, RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier =
        Modifier.size(26.dp)
          .clip(CircleShape)
          .background(if (isActive) ElectricOrange else SlateSurface),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "$stepNumber",
        style = MaterialTheme.typography.labelMedium,
        color = if (isActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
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
  }
}

@Composable
fun LogRowItem(entry: AutomationLogEntry) {
  val tint =
    when (entry.level) {
      LogLevel.INFO -> SkyCyan
      LogLevel.SUCCESS -> TelemetryGreen
      LogLevel.WARNING -> WarmAmber
      LogLevel.ERROR -> AlertRed
    }
  val icon =
    when (entry.level) {
      LogLevel.INFO -> Icons.Rounded.Info
      LogLevel.SUCCESS -> Icons.Rounded.CheckCircle
      LogLevel.WARNING -> Icons.Rounded.WarningAmber
      LogLevel.ERROR -> Icons.Rounded.WarningAmber
    }

  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = tint,
      modifier = Modifier.size(15.dp).padding(top = 2.dp),
    )
    Text(
      text = formatTimestamp(entry.timestampMs),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = entry.message,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1f),
    )
  }
}

private fun formatDurationMs(ms: Long): String {
  val totalSec = (ms / 1000L).coerceAtLeast(0L)
  val min = totalSec / 60L
  val sec = totalSec % 60L
  return "%02d:%02d".format(min, sec)
}

private fun formatTimestamp(ms: Long): String {
  val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
  return fmt.format(Date(ms))
}
