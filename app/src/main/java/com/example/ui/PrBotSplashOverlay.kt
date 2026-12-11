package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.ElectricOrange
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PrBotSplashOverlay(
  visible: Boolean,
  onSplashFinished: () -> Unit,
) {
  val logoScale = remember { Animatable(0.55f) }
  val logoAlpha = remember { Animatable(0f) }
  val titleAlpha = remember { Animatable(0f) }
  val titleOffsetY = remember { Animatable(28f) }
  val barWidthFactor = remember { Animatable(0f) }
  val creditAlpha = remember { Animatable(0f) }
  val creditOffsetY = remember { Animatable(24f) }

  LaunchedEffect(Unit) {
    launch {
      logoAlpha.animateTo(1f, animationSpec = tween(420, easing = FastOutSlowInEasing))
    }
    launch {
      logoScale.animateTo(
        1f,
        animationSpec =
          spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
          ),
      )
    }
    delay(220L)
    launch {
      titleAlpha.animateTo(1f, animationSpec = tween(450))
    }
    launch {
      titleOffsetY.animateTo(0f, animationSpec = tween(450, easing = FastOutSlowInEasing))
    }
    delay(180L)
    launch {
      barWidthFactor.animateTo(1f, animationSpec = tween(480, easing = FastOutSlowInEasing))
    }
    launch {
      creditAlpha.animateTo(1f, animationSpec = tween(500))
    }
    launch {
      creditOffsetY.animateTo(0f, animationSpec = tween(500, easing = FastOutSlowInEasing))
    }
    delay(1250L)
    onSplashFinished()
  }

  AnimatedVisibility(
    visible = visible,
    exit = fadeOut(animationSpec = tween(380)),
  ) {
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
                      ElectricOrange.copy(alpha = 0.24f * logoAlpha.value),
                      Color.Transparent,
                    ),
                  center = Offset(size.width * 0.5f, size.height * 0.43f),
                  radius = size.width * 0.58f,
                ),
            )
          }
          .statusBarsPadding()
          .navigationBarsPadding()
          .padding(horizontal = 24.dp),
    ) {
      Column(
        modifier = Modifier.align(Alignment.Center).offset(y = (-20).dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Box(
          modifier =
            Modifier.size(104.dp)
              .scale(logoScale.value)
              .alpha(logoAlpha.value)
              .clip(RoundedCornerShape(28.dp))
              .border(
                width = 1.5.dp,
                brush =
                  Brush.linearGradient(
                    colors = listOf(ElectricOrange, WarmAmber.copy(alpha = 0.45f)),
                  ),
                shape = RoundedCornerShape(28.dp),
              ),
          contentAlignment = Alignment.Center,
        ) {
          Image(
            painter = painterResource(id = R.drawable.ic_taskpilot_icon_1797016567128),
            contentDescription = "PR BOT",
            modifier = Modifier.fillMaxSize(),
          )
        }

        Spacer(Modifier.height(24.dp))

        Text(
          text = "PR BOT",
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 40.sp,
          letterSpacing = 3.sp,
          color = TextPrimary,
          modifier =
            Modifier.offset { IntOffset(0, titleOffsetY.value.toInt()) }
              .alpha(titleAlpha.value)
              .testTag("splash_app_name"),
        )

        Spacer(Modifier.height(10.dp))

        Box(
          modifier =
            Modifier.width((96f * barWidthFactor.value).dp)
              .height(3.dp)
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
      }

      Column(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 28.dp)
            .offset { IntOffset(0, creditOffsetY.value.toInt()) }
            .alpha(creditAlpha.value),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = "Développé par Joh Nah",
          style = MaterialTheme.typography.labelLarge,
          color = TextSecondary,
          letterSpacing = 0.6.sp,
          modifier = Modifier.testTag("splash_developer_credit"),
        )
      }
    }
  }
}
