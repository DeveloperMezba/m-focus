package com.focusguard.phone

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocialSiteBlocklistTest {
    @Test
    fun matchesSocialSiteRootsAndSubdomains() {
        assertEquals("facebook.com", SocialSiteBlocklist.matchingDomain("www.facebook.com"))
        assertEquals("facebook.com", SocialSiteBlocklist.matchingDomain("m.facebook.com"))
        assertEquals("instagram.com", SocialSiteBlocklist.matchingDomain("CDN.INSTAGRAM.COM."))
        assertEquals("tiktok.com", SocialSiteBlocklist.matchingDomain("api.tiktok.com"))
    }

    @Test
    fun doesNotMatchLookalikeDomainsOrYouTube() {
        assertNull(SocialSiteBlocklist.matchingDomain("notfacebook.com"))
        assertNull(SocialSiteBlocklist.matchingDomain("facebook.com.example.org"))
        assertNull(SocialSiteBlocklist.matchingDomain("youtube.com"))
        assertNull(SocialSiteBlocklist.matchingDomain("www.youtube.com"))
        assertNull(SocialSiteBlocklist.matchingDomain("youtu.be"))
        assertNull(SocialSiteBlocklist.matchingDomain("r1.googlevideo.com"))
        assertNull(SocialSiteBlocklist.matchingDomain("youtubei.googleapis.com"))
        assertNull(SocialSiteBlocklist.matchingDomain("i.ytimg.com"))
    }

    @Test
    fun parsesDnsQuestionAndCreatesNxdomain() {
        val query = dnsQuery("www.facebook.com")
        assertEquals("www.facebook.com", DnsWire.questionName(query))

        val response = DnsWire.nxdomain(query)!!
        assertEquals(0x8183, u16(response, 2))
        assertEquals(1, u16(response, 4))
        assertEquals(0, u16(response, 6))
        assertEquals(0, u16(response, 8))
        assertEquals(0, u16(response, 10))
        assertContentEquals(
            query.copyOfRange(12, response.size),
            response.copyOfRange(12, response.size),
        )
    }

    @Test
    fun validatesDnsResponseTransactionIdAndResponseBit() {
        val query = dnsQuery("youtube.com")
        val valid = query.copyOf().also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte() }
        assertTrue(DnsWire.matchesResponse(query, valid))
        val stale = valid.copyOf().also { it[1] = (it[1].toInt() + 1).toByte() }
        assertTrue(!DnsWire.matchesResponse(query, stale))
        val notAResponse = valid.copyOf().also { it[2] = 0x01 }
        assertTrue(!DnsWire.matchesResponse(query, notAResponse))
    }

    @Test
    fun rejectsDnsResponseForDifferentQuestion() {
        val query = dnsQuery("youtube.com")
        val response = dnsQuery("facebook.com").also {
            it[2] = 0x81.toByte()
            it[3] = 0x80.toByte()
        }
        assertTrue(!DnsWire.matchesResponse(query, response))
    }

    @Test
    fun acceptsDnsResponseWithCaseChangedQuestion() {
        val query = dnsQuery("YouTube.com")
        val response = dnsQuery("youtube.COM").also {
            it[2] = 0x81.toByte()
            it[3] = 0x80.toByte()
        }
        assertTrue(DnsWire.matchesResponse(query, response))
    }

    @Test
    fun rejectsMalformedDnsQuestions() {
        assertNull(DnsWire.questionName(ByteArray(8)))
        assertNull(DnsWire.questionName(ByteArray(12)))
        val compressed = dnsQuery("facebook.com")
        compressed[12] = 0xc0.toByte()
        assertNull(DnsWire.questionName(compressed))
    }

    @Test
    fun buildsReversibleIpv4UdpDnsPacket() {
        val query = dnsQuery("facebook.com")
        val original = udpPacket(query)
        val parsed = Ipv4UdpDnsPacket.parse(original, original.size)!!
        assertEquals(40000, parsed.sourcePort)
        assertEquals(53, parsed.destinationPort)
        assertEquals("facebook.com", DnsWire.questionName(parsed.dnsMessage))

        val answer = Ipv4UdpDnsPacket.response(parsed, DnsWire.nxdomain(query)!!)!!
        assertEquals(53, u16(answer, 20))
        assertEquals(40000, u16(answer, 22))
        assertEquals(17, answer[9].toInt() and 0xff)
        assertEquals(0x0a, answer[12].toInt() and 0xff)
        assertEquals(0x0a, answer[16].toInt() and 0xff)
        assertTrue((answer[10].toInt() or answer[11].toInt()) != 0)
    }

    private fun dnsQuery(host: String): ByteArray {
        val labels = host.split(".")
        val qname = buildList<Byte> {
            labels.forEach { label ->
                add(label.length.toByte())
                label.toByteArray(Charsets.US_ASCII).forEach { add(it) }
            }
            add(0)
        }.toByteArray()
        return ByteArray(12 + qname.size + 4).also { data ->
            data[0] = 0x12
            data[1] = 0x34
            data[2] = 0x01
            data[5] = 0x01
            qname.copyInto(data, 12)
            val offset = 12 + qname.size
            data[offset + 1] = 1
            data[offset + 3] = 1
        }
    }

    private fun udpPacket(dns: ByteArray): ByteArray {
        val length = 28 + dns.size
        return ByteArray(length).also { data ->
            data[0] = 0x45
            data[2] = (length ushr 8).toByte()
            data[3] = length.toByte()
            data[8] = 64
            data[9] = 17
            data[12] = 10
            data[15] = 1
            data[16] = 10
            data[19] = 2
            data[20] = 0x9c.toByte()
            data[21] = 0x40
            data[22] = 0
            data[23] = 53
            data[24] = ((8 + dns.size) ushr 8).toByte()
            data[25] = (8 + dns.size).toByte()
            dns.copyInto(data, 28)
        }
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)
}
