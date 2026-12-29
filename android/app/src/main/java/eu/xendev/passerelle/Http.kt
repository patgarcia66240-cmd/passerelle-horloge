package eu.xendev.passerelle

import java.net.HttpURLConnection
import java.net.URL

/** Appels HTTP à la passerelle. À n'utiliser que hors du fil principal. */
object Http {
    class Reponse(val code: Int, val corps: String)

    fun appeler(url: String, cle: String, json: String? = null): Reponse {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("X-Cle", cle)
            if (json != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(json.toByteArray()) }
            }
            val code = c.responseCode
            val flux = if (code < 400) c.inputStream else c.errorStream
            return Reponse(code, flux?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            c.disconnect()
        }
    }
}
