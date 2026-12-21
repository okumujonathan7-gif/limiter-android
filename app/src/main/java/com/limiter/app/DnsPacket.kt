package com.limiter.app

import java.net.Inet4Address

/** Minimal IPv4/UDP/DNS packet handling for the DNS-only VPN. */
object DnsPacket {
    const val TYPE_A = 1

    class Query(
        val srcIp: ByteArray, val dstIp: ByteArray,
        val srcPort: Int, val dstPort: Int,
        val dns: ByteArray, val name: String, val type: Int,
    )

    fun parseUdpIpv4(p: ByteArray): Query? {
        if (p.size < 28) return null
        if ((p[0].toInt() shr 4) != 4) return null
        val ihl = (p[0].toInt() and 0x0f) * 4
        if (p[9].toInt() != 17) return null // UDP only
        if (p.size < ihl + 8) return null
        val srcPort = u16(p, ihl)
        val dstPort = u16(p, ihl + 2)
        if (dstPort != 53) return null
        val udpLen = u16(p, ihl + 4)
        val end = minOf(p.size, ihl + udpLen)
        val dns = p.copyOfRange(ihl + 8, end)
        if (dns.size < 12) return null
        if (u16(dns, 4) < 1) return null // no question
        val (name, off) = readName(dns, 12) ?: return null
        if (off + 4 > dns.size) return null
        val type = u16(dns, off)
        return Query(p.copyOfRange(12, 16), p.copyOfRange(16, 20), srcPort, dstPort, dns, name, type)
    }

    private fun readName(dns: ByteArray, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var i = start
        while (i < dns.size) {
            val len = dns[i].toInt() and 0xff
            if (len == 0) return sb.toString() to (i + 1)
            if (len and 0xc0 != 0) return null // compression isn't used in questions
            if (i + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, i + 1, len, Charsets.US_ASCII))
            i += 1 + len
        }
        return null
    }

    /** End of the question section. */
    private fun questionEnd(dns: ByteArray): Int {
        var i = 12
        while (i < dns.size && dns[i].toInt() != 0) i += 1 + (dns[i].toInt() and 0xff)
        return minOf(dns.size, i + 1 + 4)
    }

    private fun header(query: ByteArray, rcode: Int, answers: Int): ByteArray {
        val qEnd = questionEnd(query)
        val out = query.copyOf(qEnd)
        val rd = query[2].toInt() and 0x01
        out[2] = (0x80 or rd).toByte()            // QR=1, keep RD
        out[3] = (0x80 or (rcode and 0x0f)).toByte() // RA=1
        out[4] = 0; out[5] = 1                     // QDCOUNT = 1
        out[6] = (answers shr 8).toByte(); out[7] = answers.toByte()
        out[8] = 0; out[9] = 0; out[10] = 0; out[11] = 0
        return out
    }

    fun nxdomain(query: ByteArray) = header(query, 3, 0)
    fun servfail(query: ByteArray) = header(query, 2, 0)
    fun empty(query: ByteArray) = header(query, 0, 0)

    fun aRecords(query: ByteArray, ips: List<Inet4Address>): ByteArray {
        val head = header(query, 0, ips.size)
        val out = java.io.ByteArrayOutputStream()
        out.write(head)
        for (ip in ips) {
            out.write(byteArrayOf(0xc0.toByte(), 0x0c))          // name -> question
            out.write(byteArrayOf(0, 1, 0, 1))                    // A, IN
            out.write(byteArrayOf(0, 0, 0x01, 0x2c))              // TTL 300
            out.write(byteArrayOf(0, 4))
            out.write(ip.address)
        }
        return out.toByteArray()
    }

    /** Wraps a DNS reply in IPv4 + UDP headers going back to the app that asked. */
    fun buildUdpIpv4Reply(q: Query, dns: ByteArray): ByteArray {
        val total = 20 + 8 + dns.size
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[6] = 0x40 // don't fragment
        p[8] = 64   // TTL
        p[9] = 17   // UDP
        System.arraycopy(q.dstIp, 0, p, 12, 4)
        System.arraycopy(q.srcIp, 0, p, 16, 4)
        val cs = checksum(p, 0, 20)
        p[10] = (cs shr 8).toByte(); p[11] = cs.toByte()
        p[20] = (q.dstPort shr 8).toByte(); p[21] = q.dstPort.toByte()
        p[22] = (q.srcPort shr 8).toByte(); p[23] = q.srcPort.toByte()
        val udpLen = 8 + dns.size
        p[24] = (udpLen shr 8).toByte(); p[25] = udpLen.toByte()
        // UDP checksum 0 = "not computed", which IPv4 allows.
        System.arraycopy(dns, 0, p, 28, dns.size)
        return p
    }

    private fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) {
            sum += ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
            i += 2
        }
        if (len % 2 == 1) sum += (b[off + len - 1].toInt() and 0xff) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xffff) + (sum shr 16)
        return (sum.inv() and 0xffff).toInt()
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
}
