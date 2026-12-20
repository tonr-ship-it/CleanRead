package com.michel.cleanread

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer

class LocalDnsVpnService : VpnService() {

    companion object {
        @Volatile var isVpnRunning = false
        @Volatile var blockedCount = 0
        var onStatusChanged: ((Boolean, Int) -> Unit)? = null
    }

    private var vpnInterface: ParcelFileDescriptor? = null

    private val blockedKeywords = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google", "taboola.com", "outbrain.com", "criteo.com",
        "pubmatic.com", "rubiconproject.com", "smartadserver.com",
        "appnexus.com", "advertising.com", "adnxs.com", "teads.tv"
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopVpn()
            return START_NOT_STICKY
        }
        if (!isVpnRunning) {
            isVpnRunning = true
            notifyStatus()
            startVpn()
        }
        return START_STICKY
    }

    private fun startVpn() {
        val builder = Builder()
            .setSession("CleanRead AdBlocker")
            .addAddress("10.0.0.2", 32)
            .addDnsServer("10.0.0.1")
            .addRoute("10.0.0.1", 32)

        vpnInterface = builder.establish() ?: run {
            isVpnRunning = false
            notifyStatus()
            return
        }

        Thread {
            val input = FileInputStream(vpnInterface!!.fileDescriptor)
            val output = FileOutputStream(vpnInterface!!.fileDescriptor)
            val buffer = ByteArray(32767)

            while (isVpnRunning) {
                try {
                    val length = input.read(buffer)
                    if (length > 28) {
                        processPacket(buffer, length, output)
                    }
                } catch (e: Exception) {
                    if (isVpnRunning) e.printStackTrace()
                }
            }
        }.start()
    }

    private fun processPacket(packet: ByteArray, length: Int, output: FileOutputStream) {
        val version = (packet[0].toInt() shr 4) and 0xF
        val protocol = packet[9].toInt() and 0xFF
        if (version != 4 || protocol != 17) return

        val ipHeaderLength = (packet[0].toInt() and 0xF) * 4
        val dnsOffset = ipHeaderLength + 8
        if (length <= dnsOffset + 12) return

        val domain = extractDomainName(packet, dnsOffset + 12, length).lowercase()
        val isBlocked = blockedKeywords.any { domain.contains(it) }

        val dnsQuery = packet.copyOfRange(dnsOffset, length)

        val dnsResponse: ByteArray? = if (isBlocked) {
            blockedCount++
            notifyStatus()
            buildBlockedDnsResponse(dnsQuery)
        } else {
            forwardDnsQuery(dnsQuery)
        }

        if (dnsResponse != null) {
            val ipResponse = buildUdpIpResponse(packet, ipHeaderLength, dnsResponse)
            output.write(ipResponse)
        }
    }

    private fun extractDomainName(packet: ByteArray, start: Int, maxLen: Int): String {
        val sb = StringBuilder()
        var pos = start
        while (pos < maxLen) {
            val len = packet[pos].toInt() and 0xFF
            if (len == 0) break
            if (sb.isNotEmpty()) sb.append('.')
            pos++
            for (i in 0 until len) {
                if (pos + i < maxLen) sb.append(packet[pos + i].toChar())
            }
            pos += len
        }
        return sb.toString()
    }

    private fun buildBlockedDnsResponse(query: ByteArray): ByteArray {
        val response = query.copyOf()
        response[2] = 0x81.toByte()
        response[3] = 0x83.toByte()
        return response
    }

    private fun forwardDnsQuery(query: ByteArray): ByteArray? {
        return try {
            val socket = DatagramSocket()
            protect(socket)
            socket.soTimeout = 3000
            val dnsServer = InetAddress.getByName("1.1.1.1")
            socket.send(DatagramPacket(query, query.size, dnsServer, 53))

            val respBuf = ByteArray(1024)
            val respPacket = DatagramPacket(respBuf, respBuf.size)
            socket.receive(respPacket)
            socket.close()
            respBuf.copyOfRange(0, respPacket.length)
        } catch (e: Exception) {
            null
        }
    }

    private fun buildUdpIpResponse(origPacket: ByteArray, ipHeaderLen: Int, dnsPayload: ByteArray): ByteArray {
        val totalLen = ipHeaderLen + 8 + dnsPayload.size
        val out = ByteBuffer.allocate(totalLen)

        val ipHeader = origPacket.copyOfRange(0, ipHeaderLen)
        System.arraycopy(origPacket, 16, ipHeader, 12, 4)
        System.arraycopy(origPacket, 12, ipHeader, 16, 4)
        ipHeader[2] = (totalLen shr 8).toByte()
        ipHeader[3] = (totalLen and 0xFF).toByte()
        ipHeader[10] = 0
        ipHeader[11] = 0
        val checksum = calculateIpChecksum(ipHeader)
        ipHeader[10] = (checksum shr 8).toByte()
        ipHeader[11] = (checksum and 0xFF).toByte()
        out.put(ipHeader)

        val udpLen = 8 + dnsPayload.size
        out.put(origPacket[ipHeaderLen + 2])
        out.put(origPacket[ipHeaderLen + 3])
        out.put(origPacket[ipHeaderLen])
        out.put(origPacket[ipHeaderLen + 1])
        out.putShort(udpLen.toShort())
        out.putShort(0)
        out.put(dnsPayload)

        return out.array()
    }

    private fun calculateIpChecksum(header: ByteArray): Int {
        var sum = 0
        for (i in header.indices step 2) {
            val word = ((header[i].toInt() and 0xFF) shl 8) or (header[i + 1].toInt() and 0xFF)
            sum += word
        }
        while ((sum shr 16) > 0) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun notifyStatus() {
        onStatusChanged?.invoke(isVpnRunning, blockedCount)
    }

    private fun stopVpn() {
        isVpnRunning = false
        vpnInterface?.close()
        vpnInterface = null
        notifyStatus()
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }
}
