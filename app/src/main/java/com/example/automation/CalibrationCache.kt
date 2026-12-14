package com.example.automation

import kotlin.math.abs

object CalibrationCache {
  @Volatile var cachedScreenWidth: Int = 0
    private set

  @Volatile var cachedScreenHeight: Int = 0
    private set

  @Volatile var startButton: Pair<Int, Int>? = null
    private set

  @Volatile var verifyButton: Pair<Int, Int>? = null
    private set

  @Volatile var nextTaskButton: Pair<Int, Int>? = null
    private set

  @Volatile var profileLink: Pair<Int, Int>? = null
    private set

  @Volatile var followButton: Pair<Int, Int>? = null
    private set

  @Volatile var cacheHitCount: Int = 0
    private set

  fun ensureScreenSize(screenWidth: Int, screenHeight: Int) {
    if (screenWidth <= 0 || screenHeight <= 0) return
    if (cachedScreenWidth != screenWidth || cachedScreenHeight != screenHeight) {
      startButton = null
      verifyButton = null
      nextTaskButton = null
      profileLink = null
      followButton = null
      cachedScreenWidth = screenWidth
      cachedScreenHeight = screenHeight
    }
  }

  fun recordStart(x: Int, y: Int, screenWidth: Int = cachedScreenWidth, screenHeight: Int = cachedScreenHeight) {
    ensureScreenSize(screenWidth, screenHeight)
    startButton = x to y
  }

  fun recordVerify(x: Int, y: Int, screenWidth: Int = cachedScreenWidth, screenHeight: Int = cachedScreenHeight) {
    ensureScreenSize(screenWidth, screenHeight)
    verifyButton = x to y
  }

  fun recordNextTask(x: Int, y: Int, screenWidth: Int = cachedScreenWidth, screenHeight: Int = cachedScreenHeight) {
    ensureScreenSize(screenWidth, screenHeight)
    nextTaskButton = x to y
  }

  fun recordProfileLink(x: Int, y: Int, screenWidth: Int = cachedScreenWidth, screenHeight: Int = cachedScreenHeight) {
    ensureScreenSize(screenWidth, screenHeight)
    profileLink = x to y
  }

  fun recordFollow(x: Int, y: Int, screenWidth: Int = cachedScreenWidth, screenHeight: Int = cachedScreenHeight) {
    ensureScreenSize(screenWidth, screenHeight)
    followButton = x to y
  }

  fun recordCacheHit() {
    cacheHitCount++
  }

  fun matchesOrangeBand(
    cachedPoint: Pair<Int, Int>?,
    orangeBandCenterY: Int,
    screenHeight: Int = 2400,
  ): Boolean {
    val cached = cachedPoint ?: return false
    val tolerance = (screenHeight * 0.028f).toInt().coerceAtLeast(32)
    return abs(cached.second - orangeBandCenterY) <= tolerance
  }

  fun clear() {
    cachedScreenWidth = 0
    cachedScreenHeight = 0
    startButton = null
    verifyButton = null
    nextTaskButton = null
    profileLink = null
    followButton = null
    cacheHitCount = 0
  }
}
