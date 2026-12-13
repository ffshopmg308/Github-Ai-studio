package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.automation.AutomationState
import com.example.automation.PerformanceEngine
import com.example.ui.theme.ElectricOrange
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceElevated
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.WarmAmber
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PowerPerformanceCard(
  state: AutomationState,
  onPowerLevelChange: (Int) -> Unit,
) {
  val perf = state.performanceProfile
  val accentColor by
    animateColorAsState(
      targetValue =
        when {
          perf.powerPercent >= 90 -> ElectricOrange
          perf.powerPercent >= 70 -> SkyCyan
          perf.powerPercent >= 45 -> TelemetryGreen
          else -> WarmAmber
        },
      animationSpec = tween(220),
      label = "power_accent",
    )

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = SlateSurface,
    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
    modifier = Modifier.fillMaxWidth().testTag("power_performance_card"),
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
                      accentColor.copy(alpha = 0.14f),
                      Color.Transparent,
                    ),
                  center = Offset(size.width * 0.90f, size.height * 0.12f),
                  radius = size.width * 0.55f,
                ),
            )
          }
          .padding(16.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
          ) {
            Box(
              modifier =
                Modifier.size(34.dp)
                  .clip(RoundedCornerShape(10.dp))
                  .background(accentColor.copy(alpha = 0.16f)),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.Bolt,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp),
              )
            }
            Column {
              Text(
                text = "Puissance & Performance",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = perf.modeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }

          Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.16f),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
          ) {
            Text(
              text = "${perf.powerPercent}%",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              color = accentColor,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
          }
        }

        // Real detected device hardware resources
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = SlateSurfaceElevated,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                imageVector = Icons.Rounded.Memory,
                contentDescription = null,
                tint = SkyCyan,
                modifier = Modifier.size(16.dp),
              )
              Spacer(Modifier.width(8.dp))
              Text(
                text = state.formattedHardwareSummary,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (state.lastReactionLatencyMs > 0L) {
              Text(
                text = "Clic : ${state.lastReactionLatencyMs} ms",
                style = MaterialTheme.typography.labelSmall,
                color = TelemetryGreen,
                fontWeight = FontWeight.Bold,
              )
            }
          }
        }

        // Smooth Slider 10%..100%
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Slider(
            value = perf.powerPercent.toFloat(),
            onValueChange = { onPowerLevelChange(it.roundToInt()) },
            valueRange = PerformanceEngine.MIN_POWER_PERCENT.toFloat()..PerformanceEngine.MAX_POWER_PERCENT.toFloat(),
            colors =
              SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = SlateSurfaceElevated,
              ),
            modifier = Modifier.fillMaxWidth().testTag("power_level_slider"),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Éco batterie",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Instantané (~7 ms)",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        // Quick preset chips
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val presets =
            listOf(
              25 to "Éco 25%",
              55 to "Normal 55%",
              80 to "Turbo 80%",
              100 to "Max ~7ms",
            )
          presets.forEach { (value, label) ->
            val selected =
              when (value) {
                25 -> perf.powerPercent <= 35
                55 -> perf.powerPercent in 36..68
                80 -> perf.powerPercent in 69..94
                else -> perf.powerPercent >= 95
              }
            FilterChip(
              selected = selected,
              onClick = { onPowerLevelChange(value) },
              label = { Text(label, maxLines = 1) },
              colors =
                FilterChipDefaults.filterChipColors(
                  selectedContainerColor = accentColor.copy(alpha = 0.22f),
                  selectedLabelColor = accentColor,
                ),
              modifier = Modifier.testTag("power_preset_$value"),
            )
          }
        }

        // Computed engine telemetry strip
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          PowerStatPill(
            label = "Scan écran",
            value = "${perf.stepPollIntervalMs} ms",
            accent = SkyCyan,
            modifier = Modifier.weight(1f),
          )
          PowerStatPill(
            label = "Réaction clic",
            value = if (perf.stepTransitionDelayMs == 0L) "~7 ms" else "${perf.estimatedClickReactionMs} ms",
            accent = accentColor,
            modifier = Modifier.weight(1f),
          )
          PowerStatPill(
            label = "CPU / OCR",
            value = "${perf.workerThreads}T • ${perf.ocrThrottleMs} ms",
            accent = TelemetryGreen,
            modifier = Modifier.weight(1f),
          )
        }

        Text(
          text =
            if (perf.powerPercent >= 90) {
              "Priorité thread maximale (${perf.workerThreads} threads) • clic immédiat dès détection. L'attente serveur PR Social (4,5 s) reste préservée."
            } else {
              "Augmentez la puissance pour accélérer la détection, le scan couleur et la réactivité des clics jusqu'à ~7 ms."
            },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun PowerStatPill(
  label: String,
  value: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = SlateSurfaceElevated,
    border = BorderStroke(1.dp, SlateBorder),
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = accent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
