package com.focusguard.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.content.pm.ServiceInfo
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * The session foreground service also owns a DNS-only VPN. Only packets sent to the
 * synthetic DNS server enter the TUN; all other app traffic remains on Android's normal path.
 */
class KeepAliveService : VpnService() {
    companion object {
        const val NOTIFICATION_ID = 1

        @Volatile private var tunnelReady = false
        fun isTunnelActive(): Boolean = tunnelReady

        fun cancelNotification(c: Context) {
            runCatching { c.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var tunnel: ParcelFileDescriptor? = null
    private var tunnelThread: Thread? = null
    private var dnsSocket: DatagramSocket? = null
    @Volatile private var tunnelRunning = false
    @Volatile private var upstreamDns: InetAddress? = null
    @Volatile private var underlyingNetwork: Network? = null
    private var callbackRegistered = false
    private val knownDns = ConcurrentHashMap<Network, InetAddress>()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateUnderlyingNetwork(network)
            retryTunnelWhenReady()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            updateUnderlyingNetwork(network, linkProperties)
            retryTunnelWhenReady()
        }

        override fun onLost(network: Network) {
            knownDns.remove(network)
            if (underlyingNetwork == network) chooseUnderlyingNetwork()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val remaining = Session.remainingMs(this)
        val active = remaining > 0L
        // startForeground() must come first, even when there is nothing to do.
        runCatching {
            val n = notification(active, remaining)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
        }
        if (!active) {
            Session.complete(this)
            finish()
            return START_NOT_STICKY
        }

        handler.removeCallbacksAndMessages(null)
        if (!Apps.needsSiteFiltering(this)) {
            stopTunnel()
        } else if (tunnel == null && !startTunnel()) {
            tunnelReady = false
            GuardService.instance?.onFilteringStopped()
        }
        scheduleSessionEnd()
        return START_STICKY
    }

    private fun scheduleSessionEnd() {
        val remaining = Session.remainingMs(this)
        handler.postDelayed({
            if (Session.isActive(this)) {
                scheduleSessionEnd()
            } else {
                finish()
            }
        }, remaining.coerceAtLeast(1L))
    }

    private fun finish() {
        stopTunnel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        cancelNotification(this)
        stopSelf()
    }

    private fun startTunnel(): Boolean {
        return try {
            // Register first: if the device is briefly offline when Focus starts, the
            // callback will retry once an Internet network and its DNS servers appear.
            if (!callbackRegistered) {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivity.registerNetworkCallback(request, networkCallback)
                callbackRegistered = true
            }
            connectivity.activeNetwork?.let { updateUnderlyingNetwork(it) }
            if (upstreamDns == null) return false

            val pfd = Builder()
                .setSession("M Focus")
                .setMtu(1500)
                .setBlocking(true)
                .addAddress("10.77.0.1", 32)
                .addDnsServer("10.77.0.2")
                .addRoute("10.77.0.2", 32)
                .establish() ?: return false

            tunnel = pfd
            underlyingNetwork?.let { runCatching { setUnderlyingNetworks(arrayOf(it)) } }

            val socket = DatagramSocket()
            if (!protect(socket)) {
                socket.close()
                stopTunnel()
                return false
            }
            socket.soTimeout = 2500
            dnsSocket = socket

            tunnelRunning = true
            val worker = Thread({ readDnsPackets(pfd, socket) }, "MFocus-DNS")
            worker.priority = Thread.MIN_PRIORITY
            tunnelThread = worker
            worker.start()
            tunnelReady = true
            GuardService.instance?.onFilteringStarted()
            true
        } catch (t: Throwable) {
            Diag.logCrash(this, t)
            stopTunnel()
            false
        }
    }

    private fun retryTunnelWhenReady() {
        if (!Session.isActive(this) || tunnel != null || tunnelRunning) return
        handler.post {
            if (Session.isActive(this) && tunnel == null) {
                if (!startTunnel()) {
                    tunnelReady = false
                    GuardService.instance?.onFilteringStopped()
                }
            }
        }
    }

    private fun updateUnderlyingNetwork(network: Network, props: LinkProperties? = null) {
        val caps = runCatching { connectivity.getNetworkCapabilities(network) }.getOrNull() ?: return
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
        val link = props ?: runCatching { connectivity.getLinkProperties(network) }.getOrNull() ?: return
        val dns = link.dnsServers.firstOrNull() ?: return
        knownDns[network] = dns
        if (underlyingNetwork == null || network == connectivity.activeNetwork) {
            underlyingNetwork = network
            upstreamDns = dns
            if (tunnel != null) runCatching { setUnderlyingNetworks(arrayOf(network)) }
        }
    }

    private fun chooseUnderlyingNetwork() {
        val choice = knownDns.entries.firstOrNull()
        underlyingNetwork = choice?.key
        upstreamDns = choice?.value
        choice?.key?.let { network ->
            if (tunnel != null) runCatching { setUnderlyingNetworks(arrayOf(network)) }
        }
        if (choice == null) {
            tunnelReady = false
            GuardService.instance?.onFilteringStopped()
        }
    }

    private fun readDnsPackets(pfd: ParcelFileDescriptor, socket: DatagramSocket) {
        try {
            val input = FileInputStream(pfd.fileDescriptor)
            val output = FileOutputStream(pfd.fileDescriptor)
            val buffer = ByteArray(32767)
            while (tunnelRunning && Session.isActive(this)) {
                val length = input.read(buffer)
                if (length <= 0) continue
                val query = Ipv4UdpDnsPacket.parse(buffer, length) ?: continue
                val host = DnsWire.questionName(query.dnsMessage) ?: continue
                val blockedDomain = SocialSiteBlocklist.matchingDomain(host)
                val response = if (
                    blockedDomain != null &&
                    Session.isActive(this) &&
                    !Session.phase(this).onBreak
                ) {
                    DnsWire.nxdomain(query.dnsMessage)
                } else {
                    forwardDns(query.dnsMessage, socket)
                } ?: continue

                val packet = Ipv4UdpDnsPacket.response(query, response) ?: continue
                output.write(packet)
            }
        } catch (e: IOException) {
            if (tunnelRunning) Diag.logCrash(this, e)
        } catch (t: Throwable) {
            if (tunnelRunning) Diag.logCrash(this, t)
        } finally {
            tunnelReady = false
            if (Session.isActive(this)) GuardService.instance?.onFilteringStopped()
        }
    }

    private fun forwardDns(query: ByteArray, socket: DatagramSocket): ByteArray? {
        val server = upstreamDns ?: return null
        return try {
            socket.send(DatagramPacket(query, query.size, server, 53))
            // A slow response from the previous lookup can arrive after a socket timeout.
            // Ignore mismatched transaction IDs and keep waiting for this query's response
            // instead of failing the current app's DNS lookup immediately.
            val deadline = android.os.SystemClock.elapsedRealtime() + 2500L
            while (true) {
                val remaining = (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1L)
                socket.soTimeout = remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val data = ByteArray(4096)
                val packet = DatagramPacket(data, data.size)
                try {
                    socket.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    break
                }
                if (packet.address != server || packet.port != 53 || packet.length < 12) continue
                val response = packet.data.copyOf(packet.length)
                if (!DnsWire.matchesResponse(query, response)) continue
                if (DnsWire.isTruncated(response)) {
                    return forwardDnsOverTcp(query, server) ?: response
                }
                return response
            }
            forwardDnsOverTcp(query, server)
        } catch (_: IOException) {
            forwardDnsOverTcp(query, server)
        }
    }

    private fun forwardDnsOverTcp(query: ByteArray, server: InetAddress): ByteArray? {
        val socket = Socket()
        return try {
            if (!protect(socket)) return null
            socket.connect(InetSocketAddress(server, 53), 2500)
            socket.soTimeout = 2500
            val output = DataOutputStream(socket.getOutputStream())
            output.writeShort(query.size)
            output.write(query)
            output.flush()
            val input = DataInputStream(socket.getInputStream())
            val responseLength = input.readUnsignedShort()
            if (responseLength < 12) return null
            val response = ByteArray(responseLength)
            input.readFully(response)
            if (!DnsWire.matchesResponse(query, response)) return null
            response
        } catch (_: IOException) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun stopTunnel() {
        tunnelRunning = false
        tunnelReady = false
        runCatching { dnsSocket?.close() }
        dnsSocket = null
        runCatching { tunnel?.close() }
        tunnel = null
        tunnelThread?.interrupt()
        tunnelThread = null
        if (callbackRegistered) {
            runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
            callbackRegistered = false
        }
        knownDns.clear()
        upstreamDns = null
        underlyingNetwork = null
    }

    private fun notification(active: Boolean, remainingMs: Long): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("session", "Focus session", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "session")
        else Notification.Builder(this)
        builder.setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("M Focus")
            .setContentText(if (active) "Focus session running" else "Finishing session")
            .setOngoing(active)
        if (active && remainingMs > 0L) {
            builder.setShowWhen(true).setWhen(System.currentTimeMillis() + remainingMs)
                .setUsesChronometer(true).setChronometerCountDown(true)
        } else {
            builder.setShowWhen(false).setUsesChronometer(false)
        }
        return builder.build()
    }

    override fun onRevoke() {
        stopTunnel()
        GuardService.instance?.onFilteringStopped()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        if (Session.endAt(this) > 0) Session.complete(this)
        handler.removeCallbacksAndMessages(null)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        cancelNotification(this)
        super.onDestroy()
    }
}
