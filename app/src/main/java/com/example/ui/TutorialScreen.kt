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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.automation.AutomationState
import com.example.ui.theme.ElectricOrange
import com.example.ui.theme.SkyCyan
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceElevated
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.WarmAmber

@Composable
fun TutorialsTabContent(
  state: AutomationState,
  onOpenAccessibilitySettings: () -> Unit,
  onOpenOverlaySettings: () -> Unit,
  onOpenSystemSettings: () -> Unit,
) {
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
        TutorialSectionCard(
          icon = Icons.Rounded.PhoneAndroid,
          accent = ElectricOrange,
          title = "1. Installation & Permissions (Android 7.1 à 16)",
          steps =
            listOf(
              "1) Installez l'APK PR BOT et autorisez l'installation depuis cette source si demandé.",
              "2) Sur Android 13 à 16 : si Accessibilité est grisé (Paramètre restreint), ouvrez Paramètres du téléphone → Applications → PR BOT → menu ⋮ (en haut à droite) → Autoriser les paramètres restreints.",
              "3) Activez « PR BOT Automatisation » dans Accessibilité pour autoriser les clics, le menu flottant et les retours automatiques.",
              "4) Sur Android 8 à 16, autorisez « Superposer aux autres applis » pour le menu flottant OSD (automatique via Accessibilité sur Android 7.1).",
              "5) Réglez la batterie de PR BOT sur « Sans restriction / Ne pas optimiser » (Xiaomi, Samsung, Oppo, Tecno/Infinix) afin d'éviter la fermeture du service et du menu flottant.",
            ),
          actionButtons = {
            val showOverlayBtn =
              com.example.automation.AutomationConfig.isOverlayPermissionSupported(state.androidSdkInt)
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FilledTonalButton(
                onClick = onOpenAccessibilitySettings,
                colors =
                  ButtonDefaults.filledTonalButtonColors(
                    containerColor = SlateSurfaceElevated,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                  ),
                modifier = Modifier.weight(1f).height(48.dp).testTag("tutorial_accessibility_btn"),
              ) {
                Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Accessibilité", maxLines = 1)
              }
              if (showOverlayBtn) {
                FilledTonalButton(
                  onClick = onOpenOverlaySettings,
                  colors =
                    ButtonDefaults.filledTonalButtonColors(
                      containerColor = SlateSurfaceElevated,
                      contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                  modifier = Modifier.weight(1f).height(48.dp).testTag("tutorial_overlay_btn"),
                ) {
                  Icon(Icons.Rounded.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Superposition", maxLines = 1)
                }
              }
            }
          },
        )
      }

      item {
        TutorialSectionCard(
          icon = Icons.Rounded.TouchApp,
          accent = SkyCyan,
          title = "2. Navigation 3 boutons & Instagram Lite",
          steps =
            listOf(
              "• Activez la « Navigation à 3 boutons » (◁ Retour • ○ Accueil • ▢ Récents) dans Paramètres → Système → Gestes / Mode de navigation.",
              "• PR BOT laisse toujours le navigateur gérer l'ouverture : si Brave/Chrome redirige vers Instagram Lite, PR BOT y clique « Suivre » puis revient par Récents (▢) vers votre navigateur.",
              "• Pour un mode 100% Web (sans appli IG), désactivez « Ouvrir les liens compatibles » dans les infos d'Instagram et les liens externes dans Brave : PR BOT restera dans le navigateur.",
            ),
          actionButtons = {
            FilledTonalButton(
              onClick = onOpenSystemSettings,
              colors =
                ButtonDefaults.filledTonalButtonColors(
                  containerColor = SlateSurfaceElevated,
                  contentColor = MaterialTheme.colorScheme.onSurface,
                ),
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("tutorial_system_settings_btn"),
            ) {
              Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Ouvrir les paramètres système")
            }
          },
        )
      }

      item {
        TutorialSectionCard(
          icon = Icons.Rounded.PlayCircleOutline,
          accent = TelemetryGreen,
          title = "3. Comment lancer une session",
          steps =
            listOf(
              "1) Connectez-vous à https://pr.social/tasks dans Brave ou Chrome et connectez votre compte Instagram / Instagram Lite.",
              "2) Dans l'onglet Contrôle, choisissez votre navigateur (Brave ou Chrome) et réglez la limite de boucle (50 tâches vérifiées par cycle).",
              "3) Note : les tâches « Toutes les places sont prises » sont sautées sans augmenter le compteur de boucle (1/50).",
              "4) Appuyez sur « Démarrer l'automatisation » (ou sur ▶ depuis le menu flottant).",
            ),
        )
      }

      item {
        TutorialSectionCard(
          icon = Icons.Rounded.Security,
          accent = WarmAmber,
          title = "4. Compatibilité Android & Menu flottant OSD",
          steps =
            listOf(
              "• Android 11 à 16 (détecté : ${if (state.isOcrSupportedOnDevice) "oui, votre appareil" else "non"}) : Mode Complet avec OCR ML Kit, détection de couleur orange/bleu et arbre d'accessibilité.",
              "• Android 7.1 à 10 : Mode Compatibilité avec lecture approfondie de l'arbre d'accessibilité et menu flottant automatique. Utilisez Instagram Lite + 3 boutons pour une stabilité optimale.",
              "• Menu flottant OSD : glissez-le où vous voulez, pliez (−/+), mettez en pause (▶/⏸), arrêtez (■) ou fermez-le avec (✕) sans couper le bot.",
              "• Sécurité compte : le Mode anti-détection humain ajoute de légères variations, et toute alerte « Réessayer plus tard » met le bot en pause immédiatement.",
            ),
        )
      }
    }
  }
}

@Composable
private fun TutorialSectionCard(
  icon: ImageVector,
  accent: Color,
  title: String,
  steps: List<String>,
  actionButtons: (@Composable () -> Unit)? = null,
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
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier =
            Modifier.size(36.dp)
              .clip(CircleShape)
              .background(accent.copy(alpha = 0.15f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(20.dp),
          )
        }
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      steps.forEach { step ->
        Text(
          text = step,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (actionButtons != null) {
        Spacer(Modifier.height(2.dp))
        actionButtons()
      }
    }
  }
}
