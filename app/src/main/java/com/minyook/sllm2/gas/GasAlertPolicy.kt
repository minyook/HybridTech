package com.minyook.sllm2.gas

enum class GasAlertOutput { SILENT, CAUTION, URGENT, MEASUREMENT }

/** One notification policy shared by presentation and the native output adapter. */
object GasAlertPolicy {
    fun output(level: GasRiskLevel) = when (level) {
        GasRiskLevel.WITHIN, GasRiskLevel.ATTENTION -> GasAlertOutput.SILENT
        GasRiskLevel.WARNING -> GasAlertOutput.CAUTION
        GasRiskLevel.DANGER, GasRiskLevel.CRITICAL -> GasAlertOutput.URGENT
        GasRiskLevel.UNKNOWN -> GasAlertOutput.MEASUREMENT
    }
}
