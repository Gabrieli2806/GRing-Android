package com.gabrieli2806.gring.shared

/** The families of rings that GRing can talk to. The names are stored: never rename them. */
enum class RingKind(val label: String) { OURA("Oura Ring"), QRING("QRing") }

/** What a ring can do. The pages show only what the ring in use has. The names are stored: never rename them. */
enum class Feature {
    /** Kept by the ring through the day and the night. */
    PULSE, SLEEP, HRV, OXYGEN, TEMPERATURE, BREATHING, STRESS, STEPS, PRESSURE,
    /** When the person asks. */
    LIVE, OXYGEN_NOW, HRV_NOW, STRESS_NOW, TEMPERATURE_NOW,
    /** Beyond health. */
    PHOTOS, SCROLL, MOUSE, TOUCH, FIND;

    companion object {
        val DATA = listOf(PULSE, SLEEP, HRV, OXYGEN, TEMPERATURE, BREATHING, STRESS, STEPS, PRESSURE)
        val NOW = listOf(LIVE, OXYGEN_NOW, HRV_NOW, STRESS_NOW, TEMPERATURE_NOW)
        val EXTRAS = listOf(PHOTOS, SCROLL, MOUSE, TOUCH, FIND)
        val OURA = setOf(PULSE, SLEEP, HRV, OXYGEN, TEMPERATURE, BREATHING, STEPS, PRESSURE, LIVE, OXYGEN_NOW, HRV_NOW, PHOTOS, SCROLL, MOUSE)
    }
}

/** What some rings measure at once, one at a time. */
enum class Vital(val feature: Feature) { PULSE(Feature.LIVE), OXYGEN(Feature.OXYGEN_NOW), HRV(Feature.HRV_NOW), STRESS(Feature.STRESS_NOW), TEMPERATURE(Feature.TEMPERATURE_NOW) }

/** What a finger on the ring controls. The code is the ring's. */
enum class TouchMode(val code: Int) { OFF(0), MUSIC(1), VIDEO(2), CAMERA(3), BOOK(4) }
