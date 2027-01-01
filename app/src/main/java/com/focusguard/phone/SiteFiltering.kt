package com.focusguard.phone

import java.util.Locale

/**
 * A small, static deny-list used only by the local DNS filter.
 * YouTube domains are intentionally absent so educational video links remain reachable.
 */
object SocialSiteBlocklist {
    private val domains = setOf(
        "facebook.com", "facebook.net", "fb.com", "fb.watch", "fb.gg", "m.me",
        "messenger.com", "fbcdn.net", "fbsbx.com",
        "instagram.com", "instagr.am", "cdninstagram.com",
        "threads.net", "threads.com",
        "tiktok.com", "tiktokv.com", "tiktokcdn.com", "musical.ly", "likee.video",
        "twitter.com", "x.com", "t.co", "twimg.com", "periscope.tv",
        "snapchat.com", "snap.com", "sc-cdn.net",
        "reddit.com", "redd.it", "redditmedia.com", "redditstatic.com",
        "pinterest.com", "pinimg.com",
        "discord.com", "discord.gg", "discordapp.com", "discordapp.net",
        "linkedin.com", "licdn.com",
        "telegram.org", "telegram.me", "t.me", "telegra.ph",
        "whatsapp.com", "whatsapp.net", "wa.me",
        "viber.com", "line.me", "line-apps.com", "imo.im",
        "tumblr.com", "twitch.tv", "twitchcdn.net", "quora.com",
        "vk.com", "vk.ru", "ok.ru", "weibo.com", "weibo.cn", "weibocdn.com",
        "wechat.com", "weixin.qq.com", "kakao.com", "kakaocdn.net",
        "bereal.com", "kwai.com", "kwai.net", "sharechat.com", "yubo.live",
        "clubhouse.com", "bsky.app", "bsky.social", "mastodon.social",
    )

    /** Returns the matched base domain, so www/m/mobile subdomains report as facebook.com. */
    fun matchingDomain(host: String): String? {
        val normalized = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (normalized.isEmpty() || normalized.length > 253 || normalized.any { it.isWhitespace() }) return null
        return domains.firstOrNull { normalized == it || normalized.endsWith(".$it") }
    }
}

/** Parses and creates the minimal DNS messages needed by the VPN's UDP DNS proxy. */
object DnsWire {
    private data class Question(val host: String, val endOffset: Int, val type: Int, val classification: Int)

    fun questionName(message: ByteArray): String? = parseQuestion(message)?.host

    private fun parseQuestion(message: ByteArray, allowResponse: Boolean = false): Question? {
        if (message.size < 12) return null
        val flags = readU16(message, 2)
        if ((!allowResponse && (flags and 0x8000) != 0) || readU16(message, 4) != 1) return null

        var offset = 12
        val labels = ArrayList<String>()
        var totalLength = 0
        while (offset < message.size) {
            val size = message[offset++].toInt() and 0xff
            if (size == 0) break
            if ((size and 0xc0) != 0 || size > 63 || offset + size > message.size) return null
            val label = message.copyOfRange(offset, offset + size).toString(Charsets.US_ASCII)
            if (label.isEmpty()) return null
            labels += label
            totalLength += size + 1
            if (totalLength > 254) return null
            offset += size
        }
        if (labels.isEmpty() || offset + 4 > message.size) return null
        val type = readU16(message, offset)
        val classification = readU16(message, offset + 2)
        offset += 4
        return Question(labels.joinToString(".").lowercase(Locale.ROOT), offset, type, classification)
    }

    /** NXDOMAIN response for a blocked question, without answer or additional records. */
    fun nxdomain(query: ByteArray): ByteArray? {
        val question = parseQuestion(query) ?: return null
        val response = query.copyOf(question.endOffset)
        val queryFlags = readU16(response, 2)
        val flags = ((queryFlags or 0x8080) and 0xfff0) or 0x0003
        writeU16(response, 2, flags)
        writeU16(response, 6, 0)
        writeU16(response, 8, 0)
        writeU16(response, 10, 0)
        return response
    }

    fun isTruncated(response: ByteArray): Boolean =
        response.size >= 4 && (readU16(response, 2) and 0x0200) != 0

    fun matchesResponse(query: ByteArray, response: ByteArray): Boolean {
        if (query.size < 12 || response.size < 12) return false
        val queryQuestion = parseQuestion(query) ?: return false
        val responseQuestion = parseQuestion(response, allowResponse = true) ?: return false
        val queryId = readU16(query, 0)
        val responseId = readU16(response, 0)
        val queryOpcode = readU16(query, 2) and 0x7800
        val flags = readU16(response, 2)
        return queryId == responseId && (flags and 0x8000) != 0 &&
            (flags and 0x7800) == queryOpcode &&
            responseQuestion.host == queryQuestion.host &&
            responseQuestion.type == queryQuestion.type &&
            responseQuestion.classification == queryQuestion.classification
    }

    private fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun writeU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }
}

data class Ipv4DnsQuery(
    val sourceAddress: ByteArray,
    val destinationAddress: ByteArray,
    val sourcePort: Int,
    val destinationPort: Int,
    val dnsMessage: ByteArray,
)

/** Non-DNS traffic is never routed into this tunnel; only UDP/53 is processed. */
object Ipv4UdpDnsPacket {
    fun parse(packet: ByteArray, length: Int): Ipv4DnsQuery? {
        if (length < 28 || length > packet.size) return null
        if (((packet[0].toInt() ushr 4) and 0x0f) != 4) return null
        val headerLength = (packet[0].toInt() and 0x0f) * 4
        if (headerLength < 20 || headerLength + 8 > length) return null
        val totalLength = readU16(packet, 2)
        if (totalLength > length || totalLength < headerLength + 8) return null
        if ((packet[9].toInt() and 0xff) != 17) return null
        if ((readU16(packet, 6) and 0x3fff) != 0) return null
        val udpOffset = headerLength
        val udpLength = readU16(packet, udpOffset + 4)
        if (udpLength < 8 || udpOffset + udpLength > totalLength) return null
        val sourcePort = readU16(packet, udpOffset)
        val destinationPort = readU16(packet, udpOffset + 2)
        if (destinationPort != 53) return null
        return Ipv4DnsQuery(
            sourceAddress = packet.copyOfRange(12, 16),
            destinationAddress = packet.copyOfRange(16, 20),
            sourcePort = sourcePort,
            destinationPort = destinationPort,
            dnsMessage = packet.copyOfRange(udpOffset + 8, udpOffset + udpLength),
        )
    }

    fun response(query: Ipv4DnsQuery, dnsMessage: ByteArray): ByteArray? {
        val totalLength = 20 + 8 + dnsMessage.size
        if (totalLength > 65535) return null
        val packet = ByteArray(totalLength)
        packet[0] = 0x45
        writeU16(packet, 2, totalLength)
        packet[8] = 64
        packet[9] = 17
        query.destinationAddress.copyInto(packet, 12)
        query.sourceAddress.copyInto(packet, 16)
        writeU16(packet, 10, checksum(packet, 0, 20))
        writeU16(packet, 20, 53)
        writeU16(packet, 22, query.sourcePort)
        writeU16(packet, 24, 8 + dnsMessage.size)
        dnsMessage.copyInto(packet, 28)
        return packet
    }

    private fun checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += (((data[i].toInt() and 0xff) shl 8) or (data[i + 1].toInt() and 0xff)).toLong()
            i += 2
        }
        if (i < end) sum += ((data[i].toInt() and 0xff) shl 8).toLong()
        while ((sum ushr 16) != 0L) sum = (sum and 0xffffL) + (sum ushr 16)
        return sum.inv().toInt() and 0xffff
    }

    private fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun writeU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }
}
