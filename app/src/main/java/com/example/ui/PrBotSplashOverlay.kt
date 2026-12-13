package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.automation.AutomationConfig
import com.example.ui.theme.AlertRed
import com.example.ui.theme.ElectricOrange
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceElevated
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PrBotSplashOverlay(
  visible: Boolean,
  betaNoticeEnabled: Boolean = AutomationConfig.IS_BETA_RELEASE,
  onSplashFinished: () -> Unit,
  onDeclineAndExit: () -> Unit = {},
) {
  var showBetaGate by rememberSaveable { mutableStateOf(false) }

  val logoScale = remember { Animatable(0.45f) }
  val logoAlpha = remember { Animatable(0f) }
  val titleAlpha = remember { Animatable(0f) }
  val titleOffsetY = remember { Animatable(36f) }
  val barWidthFactor = remember { Animatable(0f) }
  val messageAlpha = remember { Animatable(0f) }
  val messageOffsetY = remember { Animatable(24f) }
  val buttonAlpha = remember { Animatable(0f) }
  val buttonScale = remember { Animatable(0.92f) }
  val creditAlpha = remember { Animatable(0f) }

  val infiniteTransition = rememberInfiniteTransition(label = "splash_glow")
  val glowPulse by
    infiniteTransition.animateFloat(
      initialValue = 0.85f,
      targetValue = 1.15f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(1600, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "glow_pulse",
    )

  LaunchedEffect(Unit) {
    launch {
      logoAlpha.animateTo(1f, animationSpec = tween(700, easing = FastOutSlowInEasing))
    }
    launch {
      logoScale.animateTo(
        1f,
        animationSpec =
          spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessVeryLow,
          ),
      )
    }
    delay(450L)
    launch {
      titleAlpha.animateTo(1f, animationSpec = tween(700))
    }
    launch {
      titleOffsetY.animateTo(0f, animationSpec = tween(700, easing = FastOutSlowInEasing))
    }
    delay(350L)
    launch {
      barWidthFactor.animateTo(1f, animationSpec = tween(750, easing = FastOutSlowInEasing))
    }
    delay(400L)
    launch {
      messageAlpha.animateTo(1f, animationSpec = tween(650))
    }
    launch {
      messageOffsetY.animateTo(0f, animationSpec = tween(650, easing = FastOutSlowInEasing))
    }
    delay(350L)
    launch {
      buttonAlpha.animateTo(1f, animationSpec = tween(600))
    }
    launch {
      buttonScale.animateTo(
        1f,
        animationSpec =
          spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
          ),
      )
    }
    launch {
      creditAlpha.animateTo(1f, animationSpec = tween(650))
    }
  }

  AnimatedVisibility(
    visible = visible,
    exit = fadeOut(animationSpec = tween(380)),
  ) {
    // Prevent skipping the Beta disclaimer via hardware back button
    BackHandler(enabled = showBetaGate) {
      // Explicit Accept or Decline is required while the Beta gate is displayed
    }

    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(ObsidianBg)
          .drawBehind {
            drawCircle(
              brush =
                Brush.radialGradient(
                  colors =
                    listOf(
                      ElectricOrange.copy(alpha = 0.25f * logoAlpha.value),
                      Color.Transparent,
                    ),
                  center = Offset(size.width * 0.5f, size.height * 0.39f),
                  radius = size.width * 0.56f * glowPulse,
                ),
            )
          }
          .statusBarsPadding()
          .navigationBarsPadding()
          .padding(horizontal = 24.dp),
    ) {
      Column(
        modifier = Modifier.align(Alignment.Center).offset(y = (-42).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Box(
          modifier =
            Modifier.size(110.dp)
              .scale(logoScale.value)
              .alpha(logoAlpha.value)
              .clip(RoundedCornerShape(30.dp))
              .border(
                width = 1.5.dp,
                brush =
                  Brush.linearGradient(
                    colors = listOf(ElectricOrange, WarmAmber.copy(alpha = 0.5f)),
                  ),
                shape = RoundedCornerShape(30.dp),
              ),
          contentAlignment = Alignment.Center,
        ) {
          Image(
            painter = painterResource(id = R.drawable.ic_taskpilot_icon_1797016567128),
            contentDescription = "PR BOT",
            modifier = Modifier.fillMaxSize(),
          )
        }

        Spacer(Modifier.height(26.dp))

        Text(
          text = "PR BOT",
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 42.sp,
          letterSpacing = 3.5.sp,
          color = TextPrimary,
          modifier =
            Modifier.offset { IntOffset(0, titleOffsetY.value.toInt()) }
              .alpha(titleAlpha.value)
              .testTag("splash_app_name"),
        )

        Spacer(Modifier.height(10.dp))

        Box(
          modifier =
            Modifier.width((108f * barWidthFactor.value).dp)
              .height(3.5.dp)
              .clip(CircleShape)
              .background(
                Brush.horizontalGradient(
                  colors = listOf(ElectricOrange, WarmAmber),
                ),
              ),
        )

        Spacer(Modifier.height(14.dp))

        Text(
          text = "Automatisation Chrome & Instagram",
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary,
          modifier = Modifier.alpha(titleAlpha.value),
        )

        if (betaNoticeEnabled) {
          Spacer(Modifier.height(12.dp))
          Surface(
            color = WarmAmber.copy(alpha = 0.14f),
            shape = CircleShape,
            border = BorderStroke(1.dp, WarmAmber.copy(alpha = 0.55f)),
            modifier = Modifier.alpha(titleAlpha.value).testTag("splash_beta_badge"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = WarmAmber,
                modifier = Modifier.size(14.dp),
              )
              Text(
                text = "${stringResource(R.string.beta_badge_label)} • v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = WarmAmber,
                letterSpacing = 0.8.sp,
              )
            }
          }
        }
      }

      Column(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .padding(bottom = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Text(
          text = "Nomeko gratosy pr lesany de mba manomeza gratosy",
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.SemiBold,
          color = AlertRed,
          textAlign = TextAlign.Center,
          modifier =
            Modifier.offset { IntOffset(0, messageOffsetY.value.toInt()) }
              .alpha(messageAlpha.value)
              .testTag("splash_red_message"),
        )

        Button(
          onClick = {
            if (betaNoticeEnabled) {
              showBetaGate = true
            } else {
              onSplashFinished()
            }
          },
          enabled = buttonAlpha.value > 0.3f && !showBetaGate,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = ElectricOrange,
              contentColor = Color.White,
              disabledContainerColor = ElectricOrange.copy(alpha = 0.5f),
              disabledContentColor = Color.White.copy(alpha = 0.7f),
            ),
          shape = RoundedCornerShape(16.dp),
          modifier =
            Modifier.fillMaxWidth()
              .height(54.dp)
              .minimumInteractiveComponentSize()
              .scale(buttonScale.value)
              .alpha(buttonAlpha.value)
              .testTag("enter_bot_button"),
        ) {
          Text(
            text = "Entrer dans le bot",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Spacer(Modifier.width(8.dp))
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
        }

        Text(
          text = "Développé par Joh Nah",
          style = MaterialTheme.typography.labelLarge,
          color = TextSecondary,
          letterSpacing = 0.6.sp,
          modifier = Modifier.alpha(creditAlpha.value).testTag("splash_developer_credit"),
        )
      }

      AnimatedVisibility(
        visible = betaNoticeEnabled && showBetaGate,
        enter =
          fadeIn(animationSpec = tween(220)) +
            scaleIn(
              initialScale = 0.94f,
              animationSpec =
                spring(
                  dampingRatio = Spring.DampingRatioNoBouncy,
                  stiffness = Spring.StiffnessMediumLow,
                ),
            ),
        exit = fadeOut(animationSpec = tween(180)),
        modifier = Modifier.fillMaxSize(),
      ) {
        BetaDisclaimerGateCard(
          onAcceptAndEnter = {
            showBetaGate = false
            onSplashFinished()
          },
          onDeclineAndExit = {
            onDeclineAndExit()
          },
        )
      }
    }
  }
}

@Composable
private fun BetaDisclaimerGateCard(
  onAcceptAndEnter: () -> Unit,
  onDeclineAndExit: () -> Unit,
) {
  val blockerInteraction = remember { MutableInteractionSource() }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(ObsidianBg.copy(alpha = 0.88f))
        .clickable(
          interactionSource = blockerInteraction,
          indication = null,
          onClick = {},
        )
        .padding(horizontal = 4.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      color = SlateSurface,
      shape = RoundedCornerShape(24.dp),
      border = BorderStroke(1.2.dp, WarmAmber.copy(alpha = 0.50f)),
      tonalElevation = 8.dp,
      modifier =
        Modifier.widthIn(max = 460.dp)
          .fillMaxWidth()
          .testTag("beta_disclaimer_dialog"),
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Surface(
            color = WarmAmber.copy(alpha = 0.16f),
            shape = CircleShape,
            border = BorderStroke(1.dp, WarmAmber.copy(alpha = 0.5f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = stringResource(R.string.beta_badge_label),
                tint = WarmAmber,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = "${stringResource(R.string.beta_badge_label)} • v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = WarmAmber,
                letterSpacing = 0.7.sp,
              )
            }
          }
        }

        Text(
          text = stringResource(R.string.beta_disclaimer_title),
          style = MaterialTheme.typography.headlineMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
        )

        Text(
          text = stringResource(R.string.beta_disclaimer_body),
          style = MaterialTheme.typography.bodyLarge,
          color = TextPrimary.copy(alpha = 0.92f),
        )

        Surface(
          color = SlateSurfaceElevated,
          shape = RoundedCornerShape(14.dp),
          border = BorderStroke(1.dp, SlateBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.BugReport,
              contentDescription = null,
              tint = ElectricOrange,
              modifier = Modifier.size(20.dp).padding(top = 1.dp),
            )
            Text(
              text = stringResource(R.string.beta_disclaimer_note),
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary,
            )
          }
        }

        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Button(
            onClick = onAcceptAndEnter,
            colors =
              ButtonDefaults.buttonColors(
                containerColor = ElectricOrange,
                contentColor = Color.White,
              ),
            shape = RoundedCornerShape(14.dp),
            modifier =
              Modifier.fillMaxWidth()
                .height(52.dp)
                .minimumInteractiveComponentSize()
                .testTag("beta_accept_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.CheckCircle,
              contentDescription = null,
              modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = stringResource(R.string.beta_accept_enter),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
            )
          }

          OutlinedButton(
            onClick = onDeclineAndExit,
            border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.65f)),
            colors =
              ButtonDefaults.outlinedButtonColors(
                contentColor = AlertRed,
              ),
            shape = RoundedCornerShape(14.dp),
            modifier =
              Modifier.fillMaxWidth()
                .height(50.dp)
                .minimumInteractiveComponentSize()
                .testTag("beta_decline_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
              contentDescription = null,
              modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = stringResource(R.string.beta_decline_exit),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }
}
