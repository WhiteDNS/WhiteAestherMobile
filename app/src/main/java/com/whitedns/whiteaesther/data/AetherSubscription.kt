package com.whitedns.whiteaesther.data

import java.io.ByteArrayOutputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal object AetherSubscription {
    fun fetch(url: String): AetherProfileImport {
        val uri = URI(url)
        require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null &&
            uri.rawUserInfo == null && uri.rawFragment == null)
        val connection = (uri.toURL().openConnection() as HttpsURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Accept", "text/plain, */*")
        }
        try {
            require(connection.responseCode == 200)
            require(connection.contentLength <= AetherProfile.MAX_SUBSCRIPTION_BYTES)
            return connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var count = input.read(buffer)
                while (count != -1) {
                    require(output.size() + count <= AetherProfile.MAX_SUBSCRIPTION_BYTES)
                    output.write(buffer, 0, count)
                    count = input.read(buffer)
                }
                AetherProfile.readSubscription(output.toString("UTF-8"))
            }
        } finally {
            connection.disconnect()
        }
    }
}
