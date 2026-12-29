package app.prismo.imagefx

import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Reads and writes the simple fields of [EditSettings] by name: numbers, switches
 * and enums. Fields are found by reflection, so effects added later are saved in
 * presets and follow the look intensity without extra code.
 */
object SettingsCodec {

    private val fields: List<Field> = EditSettings::class.java.declaredFields
        .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic && isSimple(it.type) }
        .onEach { it.isAccessible = true }

    private fun isSimple(type: Class<*>): Boolean =
        type == java.lang.Float.TYPE || type == java.lang.Float::class.java ||
            type == java.lang.Boolean.TYPE || type == java.lang.Integer.TYPE || type.isEnum

    /** Names of the fields that hold a 0..1 amount. */
    val amountKeys: List<String> = fields.filter { it.type == java.lang.Float.TYPE }.map { it.name }

    fun toMap(s: EditSettings): Map<String, Any?> = fields.associate { it.name to it.get(s) }

    /** A copy of [base] with every recognised entry of [values] applied. Unknown or mistyped entries are ignored. */
    fun fromMap(values: Map<String, Any?>, base: EditSettings = EditSettings()): EditSettings {
        val out = base.copy()
        for (f in fields) {
            if (!values.containsKey(f.name)) continue
            val v = values[f.name]
            val ok = when {
                v == null -> !f.type.isPrimitive && !f.type.isEnum
                f.type == java.lang.Float.TYPE || f.type == java.lang.Float::class.java -> v is Float
                f.type == java.lang.Boolean.TYPE -> v is Boolean
                f.type == java.lang.Integer.TYPE -> v is Int
                else -> f.type.isInstance(v)
            }
            if (ok) f.set(out, v)
        }
        return out
    }

    /** One "name=value" line per field. */
    fun encode(s: EditSettings): String = toMap(s).entries.joinToString("\n") { (k, v) ->
        "$k=${if (v is Enum<*>) v.name else v.toString()}"
    }

    fun decode(text: String, base: EditSettings = EditSettings()): EditSettings {
        val byName = fields.associateBy { it.name }
        val values = HashMap<String, Any?>()
        for (line in text.lineSequence()) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val f = byName[line.substring(0, eq).trim()] ?: continue
            val raw = line.substring(eq + 1).trim()
            val v: Any? = when {
                raw == "null" -> null
                f.type == java.lang.Float.TYPE || f.type == java.lang.Float::class.java -> raw.toFloatOrNull() ?: continue
                f.type == java.lang.Boolean.TYPE -> raw.toBooleanStrictOrNull() ?: continue
                f.type == java.lang.Integer.TYPE -> raw.toIntOrNull() ?: continue
                f.type.isEnum -> f.type.enumConstants.firstOrNull { (it as Enum<*>).name == raw } ?: continue
                else -> continue
            }
            values[f.name] = v
        }
        return fromMap(values, base)
    }
}

/** A look the user saved. */
data class Preset(val name: String, val settings: EditSettings) {

    /** [onto] with this preset's style. Crop, face privacy and a placed flare stay as they were. */
    fun applyTo(onto: EditSettings): EditSettings {
        val values = SettingsCodec.toMap(settings).filterKeys { it !in PHOTO_SPECIFIC }
        return SettingsCodec.fromMap(values, onto)
    }

    companion object {
        /** Settings that belong to one photo rather than to a style. */
        val PHOTO_SPECIFIC = setOf("facePrivacy", "faceStrength", "eyeSize", "flareX", "flareY")
    }
}

/**
 * Turns a look up or down as a whole: its colour grade and every effect it loaded.
 * Tweaks the user made on top of the look are kept.
 */
fun EditSettings.withLookIntensity(target: Float): EditSettings {
    val t = clamp01(target)
    if (look == Look.NONE) return copy(lookStrength = t)
    val delta = t - lookStrength
    if (delta == 0f) return this
    val preset = SettingsCodec.toMap(withLook(look))
    val neutral = SettingsCodec.toMap(withLook(Look.NONE))
    val values = SettingsCodec.toMap(this).toMutableMap()
    val flareFromLook = preset["flare"] != neutral["flare"]
    for (key in SettingsCodec.amountKeys) {
        if (key == "lookStrength") continue
        val full = preset[key] as Float
        val none = if (key == "flareAmount" && flareFromLook) 0f else neutral[key] as Float
        val contribution = full - none
        if (contribution == 0f) continue
        values[key] = clamp01(values[key] as Float + contribution * delta)
    }
    values["lookStrength"] = t
    return SettingsCodec.fromMap(values, this)
}
