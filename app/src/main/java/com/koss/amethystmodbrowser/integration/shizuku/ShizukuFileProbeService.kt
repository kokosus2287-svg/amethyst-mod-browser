package com.koss.amethystmodbrowser.integration.shizuku

import com.koss.amethystmodbrowser.integration.access.AccessPathProbe

/**
 * Runs inside the Shizuku UserService process. For this release it only probes
 * the user-selected Amethyst files directory; it does not install or delete mods.
 */
class ShizukuFileProbeService : IShizukuFileProbe.Stub() {
    override fun inspect(absolutePath: String): String {
        val snapshot = AccessPathProbe.inspect(absolutePath)
        return AccessPathProbe.format(snapshot)
    }

    override fun testWrite(absolutePath: String): String {
        val result = AccessPathProbe.testWrite(absolutePath)
        return "${if (result.success) "PASS" else "FAIL"}: ${result.details}"
    }

    override fun destroy() {
        System.exit(0)
    }
}
