package com.koss.amethystmodbrowser.integration.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import rikka.shizuku.Shizuku

/**
 * Optional Shizuku bridge. It intentionally accepts only the ADB shell backend
 * (UID 2000); a root-backed server is not used by this project.
 */
class ShizukuProbeBridge(context: Context) {
    private val appContext = context.applicationContext
    private val args = Shizuku.UserServiceArgs(
        ComponentName(appContext, ShizukuFileProbeService::class.java)
    )
        .daemon(false)
        .processNameSuffix("file-probe")
        .tag("amethyst-mod-browser-file-probe")
        .version(1)

    private var remote: IShizukuFileProbe? = null
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            remote = IShizukuFileProbe.Stub.asInterface(service)
            onConnectionChanged?.invoke(true)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            remote = null
            onConnectionChanged?.invoke(false)
        }
    }

    var onConnectionChanged: ((Boolean) -> Unit)? = null
    val isConnected: Boolean get() = remote != null

    fun bind(onResult: (Boolean, String) -> Unit) {
        try {
            if (!Shizuku.pingBinder()) {
                onResult(false, "Shizuku-сервер не запущен")
                return
            }
            if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                onResult(false, "Нет разрешения Shizuku для этого приложения")
                return
            }
            val uid = Shizuku.getUid()
            if (uid != 2000) {
                onResult(
                    false,
                    "Получен UID $uid. Этот тест разрешает только ADB shell (UID 2000); root не используется"
                )
                return
            }

            Shizuku.bindUserService(args, connection)
            bound = true
            onResult(true, "Запрошено подключение Shizuku UserService (ADB UID 2000)")
        } catch (error: Exception) {
            onResult(false, error.message ?: error.javaClass.simpleName)
        }
    }

    fun inspect(path: String): String {
        return remote?.inspect(path) ?: "Shizuku UserService ещё не подключён"
    }

    fun testWrite(path: String): String {
        return remote?.testWrite(path) ?: "Shizuku UserService ещё не подключён"
    }

    fun close() {
        if (!bound) return
        runCatching {
            Shizuku.unbindUserService(args, connection, true)
        }
        remote = null
        bound = false
    }
}
