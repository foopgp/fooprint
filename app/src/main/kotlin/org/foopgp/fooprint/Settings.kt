package org.foopgp.fooprint

import android.content.Context

/** The one setting: how dark the head prints, 0 to 5. */
object Settings {
    private const val FILE = "settings"
    private const val DENSITY = "density"

    fun density(context: Context): Int =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(DENSITY, Xpp.DEFAULT_DENSITY)

    fun setDensity(context: Context, value: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(DENSITY, value.coerceIn(0, 5)).apply()
    }
}
