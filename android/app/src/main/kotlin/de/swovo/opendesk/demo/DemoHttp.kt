package de.swovo.opendesk.demo

import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/** Counts what must never happen: a name looked up or a socket made. A test reads it; the demo only ever throws. */
class DemoNetworkGuard {
    private val lookups = AtomicInteger()
    private val made = AtomicInteger()
    val dnsLookups: Int get() = lookups.get()
    val sockets: Int get() = made.get()
    internal fun dns() { lookups.incrementAndGet() }
    internal fun socket() { made.incrementAndGet() }
}

/** The demo's transport: an application interceptor that answers from the backend and never continues the chain, so no connection is ever made. */
internal class DemoInterceptor(private val backend: DemoBackend) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = backend.respond(chain.request())
}

/** Second wall: a name never resolves. */
internal class FailingDns(private val guard: DemoNetworkGuard) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        guard.dns()
        throw UnknownHostException("the demo looks nothing up")
    }
}

/** Second wall: a socket is never made. */
internal class FailingSocketFactory(private val guard: DemoNetworkGuard) : SocketFactory() {
    private fun refuse(): Nothing { guard.socket(); throw IOException("the demo opens no connection") }
    override fun createSocket(): Socket = refuse()
    override fun createSocket(host: String?, port: Int): Socket = refuse()
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = refuse()
    override fun createSocket(host: InetAddress?, port: Int): Socket = refuse()
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket = refuse()
}

object DemoHttp {
    fun client(backend: DemoBackend, guard: DemoNetworkGuard = DemoNetworkGuard()): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(DemoInterceptor(backend))
        .dns(FailingDns(guard))
        .socketFactory(FailingSocketFactory(guard))
        .followRedirects(false)
        .followSslRedirects(false)
        .cache(null)
        .build()
}
