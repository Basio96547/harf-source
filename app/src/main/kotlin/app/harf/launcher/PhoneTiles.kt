package app.harf.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.net.VpnService
import android.service.quicksettings.TileService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** بادئة زر تطبيق آخر في [Options.toggles]، وبعدها مكوّنه. ومفتاح التطبيق نفسه بلا بادئة. */
private const val TILE = "tile:"
private const val PICTURE_PX = 96

/** سامسونج تعلن به أزرار تطبيقاتها النشطة، بدل ما يعلنه أندرويد. */
private const val SAMSUNG_ACTIVE = "android.service.quicksettings.SEM_ACTIVE_TILE_SUPPORT_SEM_PLATFORM_VER"

/** «خفت إضافي» عند سامسونج زر تطبيق، وهو مفتاح النظام نفسه. */
private const val SAMSUNG_DIM = "ReduceBrightnessTileService"

/** أسماء مفاتيح النظام في لوحته: عند سامسونج، ثم عند أندرويد. */
private val SPECS = mapOf(
    "Wifi" to Toggle.Wifi, "MobileData" to Toggle.Data, "Bluetooth" to Toggle.Bluetooth, "AirplaneMode" to Toggle.Airplane,
    "Flashlight" to Toggle.Torch, "SoundMode" to Toggle.Vibrate, "Dnd" to Toggle.Quiet, "UiModeNight" to Toggle.Dark,
    "RotationLock" to Toggle.Rotate, "Location" to Toggle.Location, "Nfc" to Toggle.Nfc, "Hotspot" to Toggle.Hotspot,
    "BlueLightFilter" to Toggle.Eyes, "ReduceBrightColors" to Toggle.Dim,
    "internet" to Toggle.Wifi, "cell" to Toggle.Data, "bt" to Toggle.Bluetooth, "airplane" to Toggle.Airplane,
    "flashlight" to Toggle.Torch, "dnd" to Toggle.Quiet, "dark" to Toggle.Dark, "rotation" to Toggle.Rotate, "location" to Toggle.Location,
    "battery" to Toggle.Saver, "nfc" to Toggle.Nfc, "hotspot" to Toggle.Hotspot, "night" to Toggle.Eyes, "reduce_brightness" to Toggle.Dim,
)

/** زر [spec] من لوحة الجوال كما يُحفظ في [Options.toggles]، أو null لمفتاح نظام لا يعرفه حرف. */
fun toggleOf(spec: String): String? {
    if (!spec.startsWith("custom(")) return SPECS[spec]?.name
    val component = spec.removePrefix("custom(").removeSuffix(")")
    return if (component.endsWith(SAMSUNG_DIM)) Toggle.Dim.name else TILE + component
}

/** سطر لكل زر في لوحة الجوال بترتيبها ([list] إعداد النظام): اسمه، ثم حاله من [dump] بأرقام `Tile`، أو -1 إن لم تُعرف. */
fun tilesIn(list: String, dump: String): List<String> {
    val states = Regex("""spec=(custom\([^)]*\)|[^,\]]+),.*?,state=(\d)""").findAll(dump).associate { it.groupValues[1] to it.groupValues[2] }
    return list.trim().split(',').filter { it.isNotEmpty() && it != "null" }.map { "$it ${states[it] ?: -1}" }
}

/**
 * زر من تطبيق آخر يعمل كما في لوحة الجوال. [idle] خامل: لا يربطه النظام ولا يسأله عن حاله والستارة مغلقة.
 * [vpn] خامل تطبيقه VPN، فحاله من الشبكة نفسها.
 */
class PhoneTile(val id: String, val label: String, val icon: ImageBitmap, val idle: Boolean, val vpn: Boolean) {
    val component get() = id.removePrefix(TILE)
}

/** أزرار التطبيقات في لوحة الجوال. لا يسمح أندرويد لغير نظامه بربطها، فتُضغط وتُقرأ من لوحته نفسها عبر Shizuku. */
object PhoneTiles {
    /** بمعرّفاتها، وليس فيها ما حُذف تطبيقه. */
    var known by mutableStateOf(emptyMap<String, PhoneTile>())
        private set
    /** ما في لوحة الجوال بترتيبه. */
    var order by mutableStateOf(emptyList<String>())
        private set
    /** حال ما عُرف حاله. */
    var on by mutableStateOf(emptyMap<String, Boolean>())
        private set
    /** مفاتيح نظام لا يقرأ حالها إلا Shizuku. */
    var lit by mutableStateOf(emptySet<Toggle>())
        private set
    /** ما ضغطه حرف منها: حال الخامل قبلها قديم أو لم يُسأل عنه بعد التشغيل، وبعدها صحيح. */
    private val pressed = mutableSetOf<String>()

    /** ما كان مثبتًا حين رُسمت [known]، فلا تُرسم من جديد إلا بعد تحديث أو تثبيت. */
    private var drawnFor: List<AppEntry>? = null
    val looked get() = drawnFor != null

    /** يقرأ لوحة الجوال، ومعها أسماء [saved] ورسومها: تبقى ظاهرة بلا Shizuku، ولا تُعرف حالها. */
    suspend fun look(context: Context, apps: List<AppEntry>, saved: List<String>) {
        val rows = Shell.tiles()?.mapNotNull { row -> toggleOf(row.substringBeforeLast(' '))?.let { it to row.substringAfterLast(' ') } }
        val ids = (saved + rows.orEmpty().map { it.first }).filter { it.startsWith(TILE) }.distinct()
        val drawn = if (drawnFor === apps) known else emptyMap()
        if (drawn.keys != ids.toSet()) known = withContext(Dispatchers.Default) { ids.mapNotNull { drawn[it] ?: context.tileOf(it) }.associateBy { it.id } }
        drawnFor = apps
        if (rows != null) order = rows.map { it.first }.distinct()
        on = rows.orEmpty().filter { (id, state) -> (state == "1" || state == "2") && (known[id]?.idle == false || id in pressed) }.associate { (id, state) -> id to (state == "2") }
        lit = Shell.lit().orEmpty()
    }

    /** false بلا Shizuku، أو لزر أُزيل من لوحة الجوال: لا يصل إليه أحد. */
    suspend fun press(tile: PhoneTile): Boolean {
        if (tile.id !in order) return false
        pressed += tile.id
        return Shell.press(tile)
    }
}

private fun Context.tileOf(id: String): PhoneTile? {
    val component = ComponentName.unflattenFromString(id.removePrefix(TILE)) ?: return null
    val info = try {
        packageManager.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
    } catch (_: PackageManager.NameNotFoundException) {
        return null
    }
    val icon = info.loadIcon(packageManager).let { if (it is AdaptiveIconDrawable) it.monochrome ?: it.foreground else it }
    val active = info.metaData?.run { getBoolean(TileService.META_DATA_ACTIVE_TILE) || getInt(SAMSUNG_ACTIVE) != 0 } == true
    val vpn = !active && packageManager.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE).setPackage(component.packageName), PackageManager.ResolveInfoFlags.of(0)).isNotEmpty()
    return PhoneTile(id, info.loadLabel(packageManager).toString(), icon.toBitmap(PICTURE_PX, PICTURE_PX).asImageBitmap(), !active, vpn)
}

/** كضغطة مطولة عليه في لوحة الجوال: الصفحة التي أعلنها تطبيقه لأزراره، أو التطبيق نفسه. */
fun Context.openPage(tile: PhoneTile) {
    val component = ComponentName.unflattenFromString(tile.component) ?: return
    val page = Intent(TileService.ACTION_QS_TILE_PREFERENCES).setPackage(component.packageName).putExtra(Intent.EXTRA_COMPONENT_NAME, component)
    val open = page.takeIf { it.resolveActivity(packageManager) != null } ?: packageManager.getLaunchIntentForPackage(component.packageName)
    if (open == null) toast("لا صفحة لهذا الزر") else tryStart(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "لا توجد هذه الصفحة على جهازك")
}
