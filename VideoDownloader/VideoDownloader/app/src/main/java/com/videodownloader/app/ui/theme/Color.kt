package com.videodownloader.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// ── VidGrab Figma Design System Tokens ──

// ━━ Light Mode (Default) ━━
val LightBackground = Color(0xFFF7F6FB)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFEFEDF7)
val LightOutline = Color(0xFFDCD9EA)
val LightOnSurface = Color(0xFF14121F)
val LightOnSurfaceVariant = Color(0xFF5E5A72)
val LightPrimary = Color(0xFF5B47FF)
val LightPrimaryContainer = Color(0xFFE6E1FF)
val LightOnPrimaryContainer = Color(0xFF5B47FF)
val LightSuccess = Color(0xFF1FB57A)
val LightWarning = Color(0xFFF2A12E)
val LightError = Color(0xFFE5484D)

// ━━ Dark Mode ━━
val DarkBackground = Color(0xFF0D0C14)
val DarkSurface = Color(0xFF161420)
val DarkSurfaceVariant = Color(0xFF1F1C2D)
val DarkOutline = Color(0xFF2E2A42)
val DarkOnSurface = Color(0xFFF2F0FA)
val DarkOnSurfaceVariant = Color(0xFFA39FB8)
val DarkPrimary = Color(0xFF9A8CFF)
val DarkPrimaryContainer = Color(0xFF2B2370)
val DarkOnPrimaryContainer = Color(0xFFE6E1FF)
val DarkSuccess = Color(0xFF3DDC97)
val DarkWarning = Color(0xFFFFB84D)
val DarkError = Color(0xFFFF6B6B)

// ━━ Gradients (135° Action Gradients) ━━
val LightActionGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF6A4DFF), Color(0xFF2B6FE0))
)
val DarkActionGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF8B7BFF), Color(0xFF5BA8FF))
)

// Thumbnail placeholder gradient
val ThumbnailGradient = Brush.linearGradient(
    colors = listOf(Color(0xFFFF9A8B), Color(0xFF7A5CFF))
)

// Glow & Surface tint colors
val LightRadialGlow = Color(0x1A5B47FF)  // 10% opacity primary
val DarkRadialGlow = Color(0x2E9A8CFF)   // 18% opacity primary

