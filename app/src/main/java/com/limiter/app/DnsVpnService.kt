package com.limiter.app

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/**
 * A local, on-phone "VPN" that only handles DNS (website name lookups). No browsing
 * traffic goes through it and nothing leaves the phone except normal DNS questions.
 *
 *  - Adult domains on the bundled list (and keyword matches) get "does not exist".
 *  - Google, Bing and DuckDuckGo are forced into SafeSearch.
 *  - YouTube is forced into Restricted Mode (if that setting is on).
 *  - Everything else is asked of Cloudflare for Families (1.1.1.3), which itself
 *    blocks adult content and malware, so new adult sites are caught too.
 *
 * Because this works for every app, it also covers in-app browsers and apps
 * other than the ones Limiter times.
 */
class DnsVpnService : VpnService() {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    private var thread: Thread? = null
    private val pool = Executors.newFixedThreadPool(4)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun startVpn() {
        if (running) return
        AdultFilter.load(this)
        val builder = Builder()
            .setSession("Limiter content filter")
            .addAddress(VPN_ADDRESS, 32)
            .addDnsServer(FAKE_DNS)
            .addRoute(FAKE_DNS, 32)
            .setBlocking(true)
        try {
            // Limiter's own lookups go straight to the real network.
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {}
        val fd = builder.establish() ?: return
        tun = fd
        running = true
        isRunning = true
        thread = Thread({ loop(fd) }, "limiter-dns").also { it.start() }
    }

    private fun stopVpn() {
        running = false
        isRunning = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        thread?.interrupt()
        thread = null
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        while (running) {
            val n = try { input.read(buf) } catch (e: Exception) { break }
            if (n <= 0) continue
            val packet = buf.copyOf(n)
            val query = DnsPacket.parseUdpIpv4(packet) ?: continue
            pool.execute {
                val reply = try { answer(query) } catch (e: Exception) {
                    Log.w(TAG, "DNS failed for ${query.name}", e); null
                } ?: return@execute
                val out = DnsPacket.buildUdpIpv4Reply(query, reply)
                synchronized(output) {
                    try { output.write(out) } catch (_: Exception) {}
                }
            }
        }
    }

    /** Returns the DNS response payload for this query. */
    private fun answer(q: DnsPacket.Query): ByteArray? {
        val name = q.name.lowercase().trimEnd('.')

        if (AdultFilter.isAdultHost(name)) return DnsPacket.nxdomain(q.dns)

        val safeTarget = safeSearchTarget(name)
        if (safeTarget != null) {
            // Only answer with IPv4 for these, so the safe address is always used.
            if (q.type != DnsPacket.TYPE_A) return DnsPacket.empty(q.dns)
            val ips = try {
                InetAddress.getAllByName(safeTarget).filterIsInstance<Inet4Address>()
            } catch (e: Exception) { emptyList() }
            if (ips.isNotEmpty()) return DnsPacket.aRecords(q.dns, ips)
        }

        return forward(q.dns)
    }

    private fun safeSearchTarget(name: String): String? {
        if (name == "www.google.com" || name == "google.com" ||
            (name.startsWith("www.google.") || name.startsWith("google.")) && !name.endsWith(".googleapis.com")) {
            return "forcesafesearch.google.com"
        }
        if (name == "www.bing.com" || name == "bing.com") return "strict.bing.com"
        if (name == "duckduckgo.com" || name == "www.duckduckgo.com") return "safe.duckduckgo.com"
        if (Prefs(this).youtubeRestricted && name in YOUTUBE_HOSTS) return "restrict.youtube.com"
        return null
    }

    private fun forward(dns: ByteArray): ByteArray? {
        for (upstream in UPSTREAMS) {
            try {
                DatagramSocket().use { s ->
                    protect(s)
                    s.soTimeout = 4000
                    s.send(DatagramPacket(dns, dns.size, InetSocketAddress(upstream, 53)))
                    val resp = ByteArray(4096)
                    val p = DatagramPacket(resp, resp.size)
                    s.receive(p)
                    return resp.copyOf(p.length)
                }
            } catch (_: Exception) { /* try the next one */ }
        }
        return DnsPacket.servfail(dns)
    }

    companion object {
        private const val TAG = "LimiterDns"
        const val ACTION_STOP = "com.limiter.app.STOP_VPN"
        private const val VPN_ADDRESS = "10.111.222.1"
        private const val FAKE_DNS = "10.111.222.2"

        /** Cloudflare for Families: blocks malware and adult content. */
        private val UPSTREAMS = listOf("1.1.1.3", "1.0.0.3")

        private val YOUTUBE_HOSTS = setOf(
            "www.youtube.com", "m.youtube.com", "youtubei.googleapis.com",
            "youtube.googleapis.com", "www.youtube-nocookie.com",
        )

        @Volatile var isRunning = false
            private set
    }
}
