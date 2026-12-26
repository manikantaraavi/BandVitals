package com.repvitals

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Every daily reading the app stores. min/max are the plausible range accepted from manual entry. */
enum class Metric(val label: String, val unit: String, val decimals: Int, val min: Double, val max: Double, val manual: Boolean = true) {
    RHR("Resting heart rate", "bpm", 0, 30.0, 120.0),
    HRV("HRV (RMSSD)", "ms", 0, 5.0, 250.0),
    SLEEP("Sleep", "h", 1, 0.0, 16.0),
    DEEP("Deep sleep", "h", 1, 0.0, 8.0, false),
    REM("REM sleep", "h", 1, 0.0, 8.0, false),
    AWAKE("Awake in bed", "h", 1, 0.0, 8.0, false),
    /** Sleep outside the main one that day. Before 6 pm it counts towards the same day's score, later towards the next day's. */
    NAP("Naps", "h", 1, 0.0, 8.0, false),
    /** Hours from midnight at the start of the day you woke up: bedtime before midnight is negative. */
    BED("Fell asleep", "", 2, -14.0, 24.0, false),
    WAKE("Woke up", "", 2, 0.0, 24.0, false),
    STEPS("Steps", "", 0, 0.0, 100000.0),
    SPO2("Blood oxygen", "%", 0, 70.0, 100.0),
    RESP("Respiratory rate", "/min", 1, 5.0, 40.0),
    SKIN_TEMP("Skin temperature", "°C", 1, 20.0, 45.0, false),
    VO2MAX("VO₂ max", "ml/kg/min", 1, 10.0, 90.0),
    EXERCISE("Exercise", "min", 0, 0.0, 1000.0),
    /** Banister training impulse derived from heart-rate samples; feeds the Effort score. */
    TRIMP("Training load", "", 0, 0.0, 2000.0, false),
}

val SLEEP_SET = setOf(Metric.SLEEP, Metric.DEEP, Metric.REM, Metric.AWAKE, Metric.BED, Metric.WAKE)

/** Readings that belong to the night, which a nap may not replace. */
val NIGHT_SET = setOf(Metric.RHR, Metric.HRV, Metric.RESP, Metric.SPO2, Metric.SKIN_TEMP)

/** True when [later] is a separate, shorter sleep after [night]: a nap, not a new version of the night. */
fun isNap(night: Map<Metric, Double>, later: Map<Metric, Double>): Boolean {
    val woke = night[Metric.WAKE] ?: return false; val slept = night[Metric.SLEEP] ?: return false
    return (later[Metric.BED] ?: return false) >= woke + .5 && (later[Metric.SLEEP] ?: return false) < slept
}

typealias Days = Map<LocalDate, Map<Metric, Double>>

data class Profile(
    val birth: LocalDate,
    val male: Boolean,
    val heightCm: Double,
    val weightKg: Double,
    val sleepNeedH: Double = 8.0,
) {
    /** Whole years turn on the birthday itself. */
    fun age(on: LocalDate): Double { val y = ChronoUnit.YEARS.between(birth, on); return y + (ChronoUnit.DAYS.between(birth.plusYears(y), on) / 365.25).coerceIn(0.0, .999) }
    val bmi: Double get() = weightKg / ((heightCm / 100) * (heightCm / 100))
    fun maxHr(on: LocalDate): Double = 208 - 0.7 * age(on) // Tanaka 2001
}
