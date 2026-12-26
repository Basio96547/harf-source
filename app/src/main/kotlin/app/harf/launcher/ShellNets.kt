package app.harf.launcher

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.net.wifi.SupplicantState
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.Process
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.function.Supplier

/** ما ينتظره طلب الاتصال حتى يقول النظام إنه قبله أو رفضه. */
private const val ANSWER_MS = 3_000L
private const val SHARE_MS = 8_000L
/** `TetheringManager.TETHERING_WIFI` */
private const val TETHERING_WIFI = 0

/** الصدفة في هذه العملية رقمها، والنظام يرفض من يناديه باسم حزمة ليست لرقمه. */
private const val SHELL_NAME = "com.android.shell"

private class ShellContext(system: Context) : ContextWrapper(system) {
    override fun getPackageName() = SHELL_NAME
    override fun getOpPackageName() = SHELL_NAME
    override fun getAttributionSource() = AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_NAME).build()
    override fun getApplicationContext() = this
}

/**
 * الواي فاي والبلوتوث لقائمتيهما في اللوحة، داخل [ShellService]. أذوناتهما عند الصدفة، فلا يحتاج حرف موقعًا ولا إذن بلوتوث.
 * تُنادى دوال النظام نفسها لا أوامر `cmd wifi`: الأوامر لا تتصل بشبكة محفوظة إلا بكلمة مرورها، وتظهر كلمتها في قائمة العمليات.
 * كل دالة هنا ترمي ما يرميه النظام، ومن يناديها يعدّه رفضًا.
 */
@SuppressLint("MissingPermission", "PrivateApi", "SoonBlockedPrivateApi")
@Suppress("DEPRECATION") // المهجور للتطبيقات هو ما يعمل للصدفة.
class ShellNets {
    private val context = Class.forName("android.app.ActivityThread").let { thread ->
        ShellContext(thread.getMethod("getSystemContext").invoke(thread.getMethod("currentActivityThread").invoke(null)) as Context)
    }

    private val wifi by lazy {
        // المدير الذي يعطيه السياق يحمل اسم النظام لا اسم الصدفة.
        context.getSystemService(WifiManager::class.java).also { manager ->
            WifiManager::class.java.getDeclaredField("mContext").apply { isAccessible = true }.set(manager, context)
        }
    }

    fun nets(scan: Boolean): List<Net> {
        if (scan) wifi.startScan()
        val seen = wifi.scanResults.map { Beacon(it.wifiSsid?.toString().orEmpty(), it.securityTypes.toList(), wavesOf(it.level)) }
        val known = wifi.configuredNetworks.map { Known(it.networkId, it.SSID, securityOf(it.allowedKeyManagement, it.wepKeys[0] != null), troubleOf(it)) }
        val info = wifi.connectionInfo
        val tie = when (info.supplicantState) {
            SupplicantState.COMPLETED -> if (info.ipAddress != 0) Tie.Joined else Tie.Joining
            SupplicantState.AUTHENTICATING, SupplicantState.ASSOCIATING, SupplicantState.ASSOCIATED,
            SupplicantState.FOUR_WAY_HANDSHAKE, SupplicantState.GROUP_HANDSHAKE -> Tie.Joining
            else -> Tie.Apart
        }
        return netsOf(seen, known, if (tie == Tie.Apart) null else Current(info.networkId, info.ssid, info.currentSecurityType, wavesOf(info.rssi), tie))
    }

    private fun troubleOf(net: WifiConfiguration): Int {
        val status = net.call("getNetworkSelectionStatus")!!
        val why = status.call("getNetworkSelectionDisableReason") as Int
        return if (why != 0) why else TROUBLES.firstOrNull { status.call("getDisableReasonCounter", it) as Int > 0 } ?: 0
    }

    /** [key] من [keyOf]، ولا يُكتب في سجل ولا يبقى بعد هذه الدالة. */
    fun join(id: Int, ssid: String, security: Int, key: String?): Boolean {
        val answer = CompletableFuture<Boolean>()
        val type = Class.forName("android.net.wifi.WifiManager\$ActionListener")
        val listener = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> answer.complete(method.name == "onSuccess"); null }
        if (id != UNSAVED && key == null) WifiManager::class.java.getMethod("connect", Int::class.java, type).invoke(wifi, id, listener)
        else {
            val net = WifiConfiguration().apply {
                SSID = ssid
                setSecurityParams(security)
                if (security == WifiConfiguration.SECURITY_TYPE_WEP) wepKeys[0] = key else preSharedKey = key
            }
            WifiManager::class.java.getMethod("connect", WifiConfiguration::class.java, type).invoke(wifi, net, listener)
        }
        // لم يجب بعد: الطلب عنده، ونتيجته تُعرف من [nets].
        return answer.completeOnTimeout(true, ANSWER_MS, TimeUnit.MILLISECONDS).get()
    }

    fun forget(id: Int) = wifi.removeNetwork(id)

    /** كزر «قطع» في إعدادات الجوال: لا يعود إليها وحده بعد لحظة. */
    fun leave(ssid: String): Boolean {
        wifi.call("disableEphemeralNetwork", ssid)
        return wifi.disconnect()
    }

    fun shares() = wifi.call("isWifiApEnabled") == true

    /** نقطة الاتصال كما يشغّلها مفتاح النظام، باسمها وكلمتها المحفوظين. */
    fun share(on: Boolean): Boolean {
        val service = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "tethering") as IBinder
        val manager = Class.forName("android.net.TetheringManager")
        val tethering = manager.getDeclaredConstructor(Context::class.java, Supplier::class.java).apply { isAccessible = true }.newInstance(context, Supplier { service })
        if (!on) { manager.getMethod("stopTethering", Int::class.java).invoke(tethering, TETHERING_WIFI); return true }
        val answer = CompletableFuture<Boolean>()
        val type = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
        val listener = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> answer.complete(method.name == "onTetheringStarted"); null }
        manager.getMethod("startTethering", Int::class.java, Executor::class.java, type).invoke(tethering, TETHERING_WIFI, Executor(Runnable::run), listener)
        return answer.completeOnTimeout(false, SHARE_MS, TimeUnit.MILLISECONDS).get()
    }

    private val bluetooth: BluetoothAdapter by lazy {
        // تُعرَّف خدمته في بداية كل تطبيق، وعملية الصدفة لا تمر بها، فيرجع بلاها فارغًا.
        val setup = Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
        if (setup.getMethod("getBluetoothServiceManager").invoke(null) == null) {
            val services = Class.forName("android.os.BluetoothServiceManager")
            setup.getMethod("setBluetoothServiceManager", services).invoke(null, services.getConstructor().newInstance())
        }
        BluetoothManager::class.java.getConstructor(Context::class.java).newInstance(context).adapter
    }

    fun paired() = bluetooth.bondedDevices.map {
        val joined = it.call("isConnected") as Boolean
        Paired(it.address, it.alias ?: it.name ?: it.address, it.bluetoothClass?.deviceClass ?: 0, if (joined) it.call("getBatteryLevel") as Int else -1, joined)
    }.sortedWith(compareByDescending<Paired> { it.joined }.thenBy { it.name }.thenBy { it.address })

    /** كل ما يقدر عليه الجهاز معًا: صوته ومكالماته ومفاتيحه، كزر إعدادات الجوال. */
    fun link(address: String, on: Boolean): Boolean {
        val device: BluetoothDevice = bluetooth.getRemoteDevice(address)
        return device.call(if (on) "connect" else "disconnect") == BluetoothStatusCodes.SUCCESS
    }
}
