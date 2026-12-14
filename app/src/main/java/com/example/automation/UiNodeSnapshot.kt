package com.example.automation

data class NodeBounds(
  val left: Int,
  val top: Int,
  val right: Int,
  val bottom: Int,
) {
  val width: Int
    get() = (right - left).coerceAtLeast(0)

  val height: Int
    get() = (bottom - top).coerceAtLeast(0)

  val centerX: Int
    get() = left + width / 2

  val centerY: Int
    get() = top + height / 2

  fun isValid(): Boolean = width > 0 && height > 0
}

data class UiNodeSnapshot(
  val id: Int,
  val parentId: Int?,
  val viewIdResourceName: String?,
  val className: String?,
  val text: String?,
  val contentDescription: String?,
  val bounds: NodeBounds,
  val isClickable: Boolean,
  val isVisibleToUser: Boolean,
  val isEnabled: Boolean,
  val depth: Int,
)
