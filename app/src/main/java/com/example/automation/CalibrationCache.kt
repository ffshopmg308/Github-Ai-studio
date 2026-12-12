package com.example.automation

import kotlin.math.abs

object CalibrationCache {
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

  fun recordStart(x: Int, y: Int) {
    startButton = x to y
  }

  fun recordVerify(x: Int, y: Int) {
    verifyButton = x to y
  }

  fun recordNextTask(x: Int, y: Int) {
    nextTaskButton = x to y
  }

  fun recordProfileLink(x: Int, y: Int) {
    profileLink = x to y
  }

  fun recordFollow(x: Int, y: Int) {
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
    startButton = null
    verifyButton = null
    nextTaskButton = null
    profileLink = null
    followButton = null
    cacheHitCount = 0
  }
}
