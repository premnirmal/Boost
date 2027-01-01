package app.aaps.core.interfaces.aps

/**
 * Why the algorithm uses another target than the one in the profile.
 * Boost writes [code] to the `target.reason` field of its record, so a follower can read it too.
 */
enum class TargetAdjustReason(val code: String) {

    /** Raised because the quick low check came out at or below its limit. */
    LOW_PROTECTION("low_protection"),

    /** Raised because the sensitivity ratio is below 1. */
    SENSITIVE("sensitive"),

    /** Lowered because the sensitivity ratio is above 1. */
    RESISTANT("resistant"),

    /** Lowered because glucose is above the target range. */
    HIGH_GLUCOSE("high_glucose");

    companion object {

        fun fromCode(code: String?): TargetAdjustReason? = entries.firstOrNull { it.code == code }
    }
}
