package com.shortsflow.app.domain.model

import org.json.JSONObject

/**
 * One draggable element on the camera-side camouflage ("lock-screen風") display.
 * Position is stored as a normalized center fraction (0..1) of the screen, so it
 * survives different screen sizes/orientations.
 */
data class DisguiseElement(
    val show: Boolean,
    val xFrac: Float,
    val yFrac: Float,
    val scale: Float = 1.0f
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("show", show)
        put("x", xFrac.toDouble())
        put("y", yFrac.toDouble())
        put("scale", scale.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject?, def: DisguiseElement): DisguiseElement {
            if (o == null) return def
            return DisguiseElement(
                show = o.optBoolean("show", def.show),
                xFrac = o.optDouble("x", def.xFrac.toDouble()).toFloat(),
                yFrac = o.optDouble("y", def.yFrac.toDouble()).toFloat(),
                scale = o.optDouble("scale", def.scale.toDouble()).toFloat()
            )
        }
    }
}

/**
 * Camouflage display shown on the CAMERA (server) device while it records, so the
 * screen looks like an ordinary lock screen (background photo + clock/date widgets).
 * Recording keeps running underneath regardless of what this layer shows.
 *
 * Default is OFF (opt-in). All widgets default to visible.
 */
data class DisguiseConfig(
    val enabled: Boolean = false,
    val imagePath: String? = null,
    val clock: DisguiseElement = DisguiseElement(true, 0.5f, 0.20f, 1.0f),
    val date: DisguiseElement = DisguiseElement(true, 0.5f, 0.30f, 1.0f),
    val battery: DisguiseElement = DisguiseElement(true, 0.88f, 0.035f, 1.0f),
    val dummyNotif: DisguiseElement = DisguiseElement(true, 0.5f, 0.64f, 1.0f)
) {
    fun toJson(): String = JSONObject().apply {
        put("enabled", enabled)
        if (!imagePath.isNullOrBlank()) put("imagePath", imagePath)
        put("clock", clock.toJson())
        put("date", date.toJson())
        put("battery", battery.toJson())
        put("dummyNotif", dummyNotif.toJson())
    }.toString()

    companion object {
        val DEFAULT = DisguiseConfig()

        fun fromJson(s: String?): DisguiseConfig {
            if (s.isNullOrBlank()) return DEFAULT
            return try {
                val o = JSONObject(s)
                DisguiseConfig(
                    enabled = o.optBoolean("enabled", false),
                    imagePath = o.optString("imagePath", "").ifBlank { null },
                    clock = DisguiseElement.fromJson(o.optJSONObject("clock"), DEFAULT.clock),
                    date = DisguiseElement.fromJson(o.optJSONObject("date"), DEFAULT.date),
                    battery = DisguiseElement.fromJson(o.optJSONObject("battery"), DEFAULT.battery),
                    dummyNotif = DisguiseElement.fromJson(o.optJSONObject("dummyNotif"), DEFAULT.dummyNotif)
                )
            } catch (t: Throwable) {
                DEFAULT
            }
        }
    }
}
