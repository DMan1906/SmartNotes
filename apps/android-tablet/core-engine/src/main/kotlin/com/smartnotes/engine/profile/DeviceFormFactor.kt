package com.smartnotes.engine.profile

enum class DeviceFormFactor(val labelRo: String) {
    PHONE("Telefon"),
    TABLET("Tabletă"),
}

enum class FormFactorOverride(val labelRo: String) {
    AUTO("Automat"),
    FORCE_PHONE("Forțează Telefon"),
    FORCE_TABLET("Forțează Tabletă"),
}

/**
 * Pure-Kotlin adaptive Phone vs. Tablet classifier aligned with Material 3 WindowSizeClass
 * (`Compact` < 600dp vs. `Medium`/`Expanded` >= 600dp) and Android `smallestScreenWidthDp`.
 */
object DeviceFormFactorResolver {
    const val TABLET_MIN_WIDTH_DP: Int = 600

    fun resolve(
        smallestScreenWidthDp: Int,
        windowWidthDp: Int,
        override: FormFactorOverride = FormFactorOverride.AUTO,
    ): DeviceFormFactor = when (override) {
        FormFactorOverride.FORCE_PHONE -> DeviceFormFactor.PHONE
        FormFactorOverride.FORCE_TABLET -> DeviceFormFactor.TABLET
        FormFactorOverride.AUTO -> {
            if (smallestScreenWidthDp < TABLET_MIN_WIDTH_DP || windowWidthDp < TABLET_MIN_WIDTH_DP) {
                DeviceFormFactor.PHONE
            } else {
                DeviceFormFactor.TABLET
            }
        }
    }
}
