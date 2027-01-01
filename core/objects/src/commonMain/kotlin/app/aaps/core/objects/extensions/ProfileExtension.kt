package app.aaps.core.objects.extensions

import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.TargetAdjustReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.profile.Profile
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs

/**
 * The BG target the APS is currently running (in mg/dL) when it differs from the plain profile target,
 * i.e. the loop (or, on a client, the master) has overridden it — otherwise `null`.
 *
 * The profile side uses [Profile.getRoundedTargetMgdl] so it's compared the same way the APS rounds
 * min_bg/max_bg to 0.1 mg/dL; without that a non-integer mmol→mg/dL conversion would make every loop
 * run look "adjusted".
 */
fun Profile.apsAdjustedTargetMgdl(loop: Loop, config: Config, deviceStatus: ProcessedDeviceStatusData): Double? {
    val targetUsed = when {
        config.APS        -> loop.lastRun?.constraintsProcessed?.targetBG ?: 0.0
        config.AAPSCLIENT -> deviceStatus.getAPSResult()?.targetBG ?: 0.0
        else              -> 0.0
    }
    return if (targetUsed != 0.0 && abs(getRoundedTargetMgdl() - targetUsed) > 0.01) targetUsed else null
}

/**
 * Why the APS runs [adjustedTargetMgdl], the value from [apsAdjustedTargetMgdl], or `null` when it is not known.
 * Only Boost writes a reason. It is used only when it was written for the same target, because on a client the
 * target and the Boost record can come from different device statuses.
 */
fun apsTargetAdjustReason(adjustedTargetMgdl: Double, loop: Loop, config: Config, deviceStatus: ProcessedDeviceStatusData): TargetAdjustReason? {
    val boost = when {
        config.APS        -> loop.lastRun?.constraintsProcessed?.boost
        config.AAPSCLIENT -> deviceStatus.openAPSData.suggestedBoost
        else              -> null
    }
    val target = boost?.get("target") as? JsonObject ?: return null
    val recordedMgdl = (target["mgdl"] as? JsonPrimitive)?.doubleOrNull ?: return null
    if (abs(recordedMgdl - adjustedTargetMgdl) > 0.1) return null
    return TargetAdjustReason.fromCode((target["reason"] as? JsonPrimitive)?.contentOrNull)
}
