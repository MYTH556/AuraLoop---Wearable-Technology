package com.auraloop.app

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Small client for the Python backend. Results arrive on the main thread. */
class Api {
    @Volatile var base = ""
    private val main = Handler(Looper.getMainLooper())
    private val commands = Executors.newSingleThreadExecutor()
    private val polling = Executors.newSingleThreadExecutor()
    private val samples = Executors.newSingleThreadExecutor()
    // Separate, so a slow chat reply never delays the STOP command.
    private val chats = Executors.newSingleThreadExecutor()

    fun chat(body: JSONObject, done: (JSONObject?, String?) -> Unit) =
        chats.execute { run("POST", "/chat", body, done, 40_000) }

    fun command(path: String, body: JSONObject? = null, done: (JSONObject?, String?) -> Unit) =
        commands.execute { run("POST", path, body, done) }

    fun poll(done: (JSONObject?, String?) -> Unit) =
        polling.execute { run("GET", "/session", null, done) }

    fun get(path: String, done: (JSONObject?, String?) -> Unit) =
        commands.execute { run("GET", path, null, done) }

    fun sample(body: JSONObject, done: (JSONObject?, String?) -> Unit) =
        samples.execute { run("POST", "/samples", body, done) }

    private fun run(method: String, path: String, body: JSONObject?,
                    done: (JSONObject?, String?) -> Unit, readMs: Int = 15_000) {
        var result: JSONObject? = null
        var error: String? = null
        var connection: HttpURLConnection? = null
        try {
            val c = URL(base + path).openConnection() as HttpURLConnection
            connection = c
            c.requestMethod = method
            c.connectTimeout = 4000
            c.readTimeout = readMs
            if (method == "POST") {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write((body?.toString() ?: "").toByteArray()) }
            }
            val ok = c.responseCode in 200..299
            val text = (if (ok) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (ok) result = JSONObject(text)
            else error = "Server ${c.responseCode}: " +
                    (runCatching { JSONObject(text).get("detail").toString() }.getOrDefault(text))
        } catch (e: Exception) {
            error = "Cannot reach the server: ${e.message}"
        } finally {
            connection?.disconnect()
        }
        main.post { done(result, error) }
    }

    fun close() {
        commands.shutdown()
        polling.shutdown()
        samples.shutdown()
        chats.shutdown()
    }
}
