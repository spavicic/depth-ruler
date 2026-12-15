package io.github.spavicic.depthruler.measure

import java.util.Locale

/** Metric display formatting. Below 1 m / 1 m² switches to cm / cm². */
object Format {

    fun length(metres: Double): String =
        if (metres < 1.0) String.format(Locale.US, "%.1f cm", metres * 100.0)
        else String.format(Locale.US, "%.2f m", metres)

    fun area(squareMetres: Double): String =
        if (squareMetres < 1.0) String.format(Locale.US, "%.0f cm²", squareMetres * 10_000.0)
        else String.format(Locale.US, "%.2f m²", squareMetres)
}
