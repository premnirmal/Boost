package app.aaps.cgm.libre2.keys

import app.aaps.cgm.libre2.R
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef

enum class Libre2BooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    private val titleResId: Int,
    private val summaryResId: Int? = null,
) : BooleanPreferenceKey {

    /**
     * Off (default): every one-minute value from the sensor is stored, with the sensor's own trend.
     * On: only one value every five minutes is stored, with Trio's trend arrow.
     */
    FiveMinuteValues(
        key = "libre2_five_minute_values",
        defaultValue = false,
        titleResId = R.string.libre2_five_minute_values_title,
        summaryResId = R.string.libre2_five_minute_values_summary
    ),
    ;

    override val title: TextRef = TextRef.AndroidRes(titleResId)
    override val summary: TextRef? = summaryResId?.let { TextRef.AndroidRes(it) }
}
