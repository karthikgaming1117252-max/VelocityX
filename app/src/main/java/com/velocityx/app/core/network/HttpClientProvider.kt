package com.velocityx.app.core.network

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Custom SocketFactory requesting larger receive buffers (1 MB) and TCP_NODELAY
 * to maximize TCP throughput on high-bandwidth Wi-Fi and 4G/5G links.
 */
private class HighThroughputSocketFactory(
    private val delegate: SocketFactory = SocketFactory.getDefault(),
    private val receiveBufferBytes: Int = 2 * 1024 * 1024,
    private val sendBufferBytes: Int = 256 * 1024
) : SocketFactory() {

    private fun tune(socket: Socket): Socket = socket.apply {
        runCatching { receiveBufferSize = receiveBufferBytes }
        runCatching { sendBufferSize = sendBufferBytes }
        runCatching { tcpNoDelay = true }
    }

    override fun createSocket(): Socket = tune(delegate.createSocket())
    override fun createSocket(host: String, port: Int): Socket = tune(delegate.createSocket(host, port))
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        tune(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress, port: Int): Socket = tune(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        tune(delegate.createSocket(address, port, localAddress, localPort))
}

object HttpClientProvider {

    fun createClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 256
            maxRequestsPerHost = 128
        }
        val pool = ConnectionPool(
            maxIdleConnections = 128,
            keepAliveDuration = 5,
            timeUnit = TimeUnit.MINUTES
        )
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(pool)
            .socketFactory(HighThroughputSocketFactory())
            // Force HTTP/1.1 so every parallel Range chunk opens its own genuine TCP socket
            // instead of OkHttp multiplexing all 16-32 streams onto a single HTTP/2 connection.
            .protocols(listOf(Protocol.HTTP_1_1))
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
