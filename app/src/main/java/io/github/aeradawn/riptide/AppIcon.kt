package io.github.aeradawn.riptide

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The launcher icon follows the theme: each theme (and each accent colour, for the themes that
 * use one) has an icon in its colours, as a launcher entry ("activity alias") of which exactly
 * one is switched on. Switched when you leave the app, so the launcher refresh isn't in your way.
 */
object AppIcon {
    fun variantFor(s: AppSettings): String = when {
        !s.iconFollowsTheme -> IconVariants.DEFAULT
        s.barebones -> if (s.accent in IconVariants.accents) "a_" + s.accent.lowercase() else IconVariants.DEFAULT
        s.themeMode == "AERO" -> if (s.brightness == "LIGHT") "p_aero" else "p_aero_dark"
        s.themeMode in IconVariants.presets -> "p_" + s.themeMode.lowercase()
        s.accent in IconVariants.accents -> "a_" + s.accent.lowercase()
        else -> IconVariants.DEFAULT
    }

    fun apply(context: Context, s: AppSettings = Settings.current) {
        val pm = context.packageManager
        val target = variantFor(s)
        fun component(v: String) = ComponentName(context.packageName, "io.github.aeradawn.riptide.Icon_$v")
        fun isOn(v: String) = when (pm.getComponentEnabledSetting(component(v))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> v == IconVariants.DEFAULT // as in the manifest
            else -> false
        }
        runCatching {
            if (isOn(target) && IconVariants.all.none { it != target && isOn(it) }) return
            // Switch the new one on before the old one off, so there's always a launcher entry.
            pm.setComponentEnabledSetting(component(target), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            for (v in IconVariants.all) if (v != target && isOn(v)) {
                pm.setComponentEnabledSetting(component(v), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
            TorrentEngine.note("APP", "App icon set to the ${target.removePrefix("p_").removePrefix("a_")} colours")
        }
    }
}
