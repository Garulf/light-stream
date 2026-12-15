package com.garulf.lightstream.hue

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

internal fun localAddress(value: String): String {
    val address = value.trim()
    val parts = address.split('.').map { part ->
        if (part.length !in 1..3 || part.any { it !in '0'..'9' } || part.toInt().toString() != part) {
            throw IOException("Enter the local IPv4 address of your Hue Bridge.")
        }
        part.toInt()
    }
    if (parts.size != 4 || parts.any { it > 255 } ||
        !(parts[0] == 10 ||
            parts[0] == 172 && parts[1] in 16..31 ||
            parts[0] == 192 && parts[1] == 168 ||
            parts[0] == 169 && parts[1] == 254)
    ) {
        throw IOException("Enter the local IPv4 address of your Hue Bridge.")
    }
    return address
}

@Suppress("DEPRECATION")
internal fun discoverBridges(context: Context): List<String> {
    val nsd = context.getSystemService(NsdManager::class.java) ?: return emptyList()
    val services = LinkedBlockingQueue<NsdServiceInfo>()
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) { services.offer(info) }
        override fun onServiceLost(info: NsdServiceInfo) { services.remove(info) }
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
    }
    val addresses = linkedSetOf<String>()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
    try {
        nsd.discoverServices("_hue._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        // Older TVs only allow one resolve request at a time.
        while (true) {
            val info = services.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: break
            val resolved = CountDownLatch(1)
            var address: String? = null
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, error: Int) = resolved.countDown()
                override fun onServiceResolved(service: NsdServiceInfo) {
                    val hosts = if (Build.VERSION.SDK_INT >= 34) service.hostAddresses else listOf(service.host)
                    address = hosts.firstOrNull { it is Inet4Address }?.hostAddress
                    resolved.countDown()
                }
            })
            if (!resolved.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) break
            address?.let { runCatching { localAddress(it) }.getOrNull() }?.let(addresses::add)
        }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException("Bridge search interrupted.", e)
    } catch (e: RuntimeException) {
        throw IOException("Bridge search unavailable. Enter the bridge address manually.", e)
    } finally {
        runCatching { nsd.stopServiceDiscovery(listener) }
    }
    return addresses.toList()
}
