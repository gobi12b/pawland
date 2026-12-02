package com.turfraiders.game

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.view.View
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket

/** Android side of the Wi-Fi party: the local-network permission, our addresses, and Wi-Fi routing. */
object LocalNet {
    /** Android 17+: apps targeting it must hold this runtime permission to reach anything on the LAN. */
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val SDK_LOCAL_NETWORK = 37

    fun needsPermission(): Boolean = Build.VERSION.SDK_INT >= SDK_LOCAL_NETWORK

    fun granted(ctx: Context): Boolean =
        !needsPermission() || ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Every IPv4 address on an up, non-loopback interface. */
    fun addresses(): List<LocalAddr> {
        val out = ArrayList<LocalAddr>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address
                    if (a is Inet4Address) out.add(LocalAddr(ni.name, a.hostAddress ?: continue, ia.networkPrefixLength.toInt()))
                }
            }
        } catch (_: Exception) {
            // no interfaces visible: treat as offline
        }
        return out
    }

    /** Addresses a friend could use to reach this phone, best first. */
    fun partyAddresses(): List<LocalAddr> = NetUtil.partyAddresses(addresses())

    /**
     * The Android network whose subnet holds [target] (usually Wi-Fi). Binding the socket to it keeps
     * the connection on Wi-Fi even when Android prefers mobile data, e.g. on a hotspot without internet.
     */
    @Suppress("DEPRECATION") // allNetworks is the simplest synchronous lookup and still works
    fun networkFor(ctx: Context, target: String): Network? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        return try {
            cm.allNetworks.firstOrNull { n ->
                cm.getLinkProperties(n)?.linkAddresses?.any { la ->
                    val a = la.address
                    a is Inet4Address && NetUtil.sameSubnet(a.hostAddress ?: "", target, la.prefixLength.coerceIn(8, 30))
                } == true
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Returns a socket binder for [target], or null when the default route is fine. */
    fun binderFor(ctx: Context, target: String): ((Socket) -> Unit)? {
        val n = networkFor(ctx, target) ?: return null
        return { s -> n.bindSocket(s) }
    }
}

/** Draws a QR code (dark modules on white, with the standard quiet zone). Built in code only. */
@SuppressLint("ViewConstructor")
class QrView(ctx: Context, private val modules: Array<BooleanArray>) : View(ctx) {
    private val paint = Paint().apply {
        color = Color.BLACK
        isAntiAlias = false
    }

    init {
        contentDescription = "QR code to join the party"
    }

    override fun onDraw(canvas: Canvas) {
        val n = modules.size + QUIET * 2
        val side = minOf(width, height)
        val cell = side / n
        if (cell <= 0) return
        val ox = (width - cell * n) / 2f
        val oy = (height - cell * n) / 2f
        paint.color = Color.WHITE
        canvas.drawRect(ox, oy, ox + cell * n, oy + cell * n, paint)
        paint.color = Color.BLACK
        for (y in modules.indices) {
            val row = modules[y]
            for (x in row.indices) {
                if (!row[x]) continue
                val l = ox + (x + QUIET) * cell
                val t = oy + (y + QUIET) * cell
                canvas.drawRect(l, t, l + cell, t + cell, paint)
            }
        }
    }

    private companion object {
        const val QUIET = 4
    }
}
