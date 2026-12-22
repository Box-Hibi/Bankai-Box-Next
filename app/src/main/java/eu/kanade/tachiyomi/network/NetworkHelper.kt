package eu.kanade.tachiyomi.network

import okhttp3.OkHttpClient

class NetworkHelper(val client: OkHttpClient) {
    val cloudflareClient
        get() = client

    fun defaultUserAgentProvider() = "BankaiBox/1.0 (Android)"
}
