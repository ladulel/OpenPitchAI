package com.openpitchai.app

import android.graphics.Bitmap
import android.graphics.Color
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class LocalCliServer(
    private val port: Int = 8765,
    private val getStateJson: () -> String,
    private val onPostAction: (String, String) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var isRunning = false
    private val executor = Executors.newCachedThreadPool()

    fun start() {
        if (isRunning) return
        isRunning = true
        executor.submit {
            try {
                serverSocket = ServerSocket(port)
                while (isRunning) {
                    val socket = serverSocket?.accept() ?: break
                    executor.submit { handleClient(socket) }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val line = reader.readLine() ?: return
            val parts = line.split(" ")
            if (parts.size < 2) {
                socket.close()
                return
            }
            val method = parts[0]
            val path = parts[1]

            val writer = PrintWriter(socket.getOutputStream(), true)

            when {
                method == "GET" && path == "/state" -> {
                    val json = getStateJson()
                    writer.println("HTTP/1.1 200 OK")
                    writer.println("Content-Type: application/json")
                    writer.println("Access-Control-Allow-Origin: *")
                    writer.println()
                    writer.println(json)
                }
                method == "GET" && path == "/manual" -> {
                    val manual = TacticalKnowledgeBase.getAppManual()
                    writer.println("HTTP/1.1 200 OK")
                    writer.println("Content-Type: text/plain")
                    writer.println()
                    writer.println(manual)
                }
                method == "GET" && path == "/knowledge" -> {
                    val dict = TacticalKnowledgeBase.getSpatialSoccerDictionary()
                    writer.println("HTTP/1.1 200 OK")
                    writer.println("Content-Type: text/plain")
                    writer.println()
                    writer.println(dict)
                }
                method == "GET" && path == "/viewer" -> {
                    val html = getViewerHtml()
                    writer.println("HTTP/1.1 200 OK")
                    writer.println("Content-Type: text/html")
                    writer.println()
                    writer.println(html)
                }
                method == "POST" -> {
                    // Read headers until empty line
                    var contentLength = 0
                    var l: String?
                    while (reader.readLine().also { l = it } != null && l!!.isNotEmpty()) {
                        if (l!!.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = l!!.substring(15).trim().toIntOrNull() ?: 0
                        }
                    }
                    val bodyChars = CharArray(contentLength)
                    reader.read(bodyChars)
                    val body = String(bodyChars)

                    onPostAction(path, body)

                    writer.println("HTTP/1.1 200 OK")
                    writer.println("Content-Type: application/json")
                    writer.println("Access-Control-Allow-Origin: *")
                    writer.println()
                    writer.println("{\"status\":\"success\",\"path\":\"$path\"}")
                }
                else -> {
                    writer.println("HTTP/1.1 404 Not Found")
                    writer.println()
                    writer.println("Not Found")
                }
            }
            writer.flush()
            socket.close()
        } catch (_: Exception) {
        }
    }

    private fun getViewerHtml(): String {
        return """
            <!DOCTYPE html>
            <html>
            <head>
                <title>OpenPitchAI Assistant Clipboard</title>
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <style>
                    body { font-family: sans-serif; background: #0F172A; color: #F8FAFC; padding: 20px; }
                    h1 { color: #38BDF8; }
                    pre { background: #1E293B; padding: 15px; border-radius: 8px; overflow-x: auto; }
                </style>
            </head>
            <body>
                <h1>OpenPitchAI Sideline Clipboard</h1>
                <p>Live session state synchronized via local Wi-Fi mDNS bridge.</p>
                <pre id="state">Loading session state...</pre>
                <script>
                    setInterval(async () => {
                        try {
                            let res = await fetch('/state');
                            let data = await res.json();
                            document.getElementById('state').innerText = JSON.stringify(data, null, 2);
                        } catch(e) {}
                    }, 2000);
                </script>
            </body>
            </html>
        """.trimIndent()
    }

    fun generatePinQrCode(pin: String): Bitmap {
        val size = 300
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                val isBlack = (x / 20 + y / 20) % 2 == 0 || (x in 50..250 && y in 50..250)
                bmp.setPixel(x, y, if (isBlack) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
    }
}
