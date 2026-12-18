package org.foopgp.fooprint

import android.content.Context

/** How dark the head prints, 0 to 5, and which printer was last chosen. */
object Settings {
    private const val FILE = "settings"
    private const val DENSITY = "density"
    private const val PRINTER = "printer"

    fun printer(context: Context): String? =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(PRINTER, null)

    fun setPrinter(context: Context, id: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(PRINTER, id).apply()
    }

    fun density(context: Context): Int =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(DENSITY, Xpp.DEFAULT_DENSITY)

    fun setDensity(context: Context, value: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(DENSITY, value.coerceIn(0, 5)).apply()
    }
}
