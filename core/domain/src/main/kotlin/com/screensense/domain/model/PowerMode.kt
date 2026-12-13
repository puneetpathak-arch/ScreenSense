package com.screensense.domain.model

import kotlinx.serialization.Serializable

/**
 * Local LLM memory/session lifecycle mode (DESIGN.md §4 Phase 3).
 *
 * - `ON_DEMAND`: default; releases native model immediately after each extraction.
 * - `INSTANT_ASSIST`: opt-in; keeps model warm for an idle window (45–60 s)
 *   and auto-downgrades to `ON_DEMAND` when `thermalStatus >= MODERATE`.
 */
@Serializable
enum class PowerMode {
    ON_DEMAND,
    INSTANT_ASSIST
}
