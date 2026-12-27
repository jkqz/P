package app.prismo

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import app.prismo.imagefx.Preset
import app.prismo.imagefx.SettingsCodec
import org.json.JSONArray
import org.json.JSONObject

enum class ExportSize(val label: String, val maxEdge: Int) {
    MAX("Max", 4096),
    HIGH("High", 3072),
    MEDIUM("Medium", 2048),
    SOCIAL("Social", 1080),
}

enum class ExportFormat(val label: String, val mimeType: String, val extension: String, val lossy: Boolean) {
    JPEG("JPEG", "image/jpeg", "jpg", true),
    PNG("PNG", "image/png", "png", false),
    WEBP("WebP", "image/webp", "webp", true),
    ;

    @Suppress("DEPRECATION")
    val compressFormat: Bitmap.CompressFormat
        get() = when (this) {
            JPEG -> Bitmap.CompressFormat.JPEG
            PNG -> Bitmap.CompressFormat.PNG
            WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        }
}

data class ExportOptions(
    val size: ExportSize = ExportSize.HIGH,
    val format: ExportFormat = ExportFormat.JPEG,
    /** 60..100, used by the lossy formats. */
    val quality: Int = 95,
)

/** Saved presets and export choices, kept in SharedPreferences. */
class EditorPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("prismo", Context.MODE_PRIVATE)

    fun loadPresets(): List<Preset> = runCatching {
        val array = JSONArray(prefs.getString(KEY_PRESETS, "[]"))
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Preset(o.getString("name"), SettingsCodec.decode(o.getString("settings")))
        }
    }.getOrDefault(emptyList())

    fun savePresets(presets: List<Preset>) {
        val array = JSONArray()
        presets.forEach { p ->
            array.put(JSONObject().put("name", p.name).put("settings", SettingsCodec.encode(p.settings)))
        }
        prefs.edit().putString(KEY_PRESETS, array.toString()).apply()
    }

    fun loadExportOptions(): ExportOptions = ExportOptions(
        size = enumOr(prefs.getString(KEY_SIZE, null), ExportSize.HIGH),
        format = enumOr(prefs.getString(KEY_FORMAT, null), ExportFormat.JPEG),
        quality = prefs.getInt(KEY_QUALITY, 95).coerceIn(60, 100),
    )

    fun saveExportOptions(o: ExportOptions) {
        prefs.edit()
            .putString(KEY_SIZE, o.size.name)
            .putString(KEY_FORMAT, o.format.name)
            .putInt(KEY_QUALITY, o.quality)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    private companion object {
        const val KEY_PRESETS = "presets"
        const val KEY_SIZE = "export_size"
        const val KEY_FORMAT = "export_format"
        const val KEY_QUALITY = "export_quality"
    }
}
