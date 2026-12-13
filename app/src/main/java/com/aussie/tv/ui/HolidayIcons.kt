package com.aussie.tv.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aussie.tv.R

/**
 * One full-colour icon per holiday, shared by the On Demand holiday rows and the
 * holiday theme chips. Art is Microsoft Fluent Emoji 3D (MIT licence); the Anzac
 * poppy is an original vector drawn to match.
 */
object HolidayIcons {

    private val BY_KEY = mapOf(
        "newyear" to R.drawable.holiday_newyear,
        "australiaday" to R.drawable.holiday_australiaday,
        "easter" to R.drawable.holiday_easter,
        "anzac" to R.drawable.holiday_anzac,
        "labour" to R.drawable.holiday_labour,
        "kings" to R.drawable.holiday_kings,
        "halloween" to R.drawable.holiday_halloween,
        "christmas" to R.drawable.holiday_christmas,
    )

    /** The icon for a holiday key ("christmas") or a holiday shelf key ("movie:h:christmas"). */
    @DrawableRes
    fun forKey(key: String): Int? {
        BY_KEY[key]?.let { return it }
        val parts = key.split(':')
        if (parts.size >= 3 && (parts[1] == "h" || parts[1] == "season")) return BY_KEY[parts[2]]
        return null
    }
}

@Composable
fun HolidayIcon(@DrawableRes res: Int, size: Dp = 24.dp) {
    Image(painterResource(res), contentDescription = null, modifier = Modifier.size(size))
}
