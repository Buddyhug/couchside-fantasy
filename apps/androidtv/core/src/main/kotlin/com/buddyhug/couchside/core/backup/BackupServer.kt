package com.buddyhug.couchside.core.backup

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * The page a phone or computer on the home network opens to save a backup from
 * this TV or give one back. It runs only while the TV shows its address and
 * [code]; every request needs that code, and too many wrong ones shut it.
 *
 * [export] makes a sealed backup with the password given; [restore] applies
 * one. Both run on the server's threads, one at a time.
 */
class BackupServer(
    private val export: (password: String) -> ByteArray,
    private val restore: (file: ByteArray, password: String) -> Unit,
    /** Called once a restore has been answered. */
    private val restored: () -> Unit,
    /** Called when wrong codes shut the server. */
    private val locked: () -> Unit,
    val code: String = newCode(),
) : Closeable {
    private var socket: ServerSocket? = null
    private var wrong = 0
    private val work = Any()

    @Volatile
    private var closed = false

    /** Starts listening on [port], or on any free port when that one is taken. Returns the port. */
    fun start(port: Int = PORT): Int {
        val open = try {
            ServerSocket(port)
        } catch (e: IOException) {
            ServerSocket(0)
        }
        socket = open
        thread(isDaemon = true, name = "backup-server") {
            while (!closed) {
                val client = try {
                    open.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true) { serve(client) }
            }
        }
        return open.localPort
    }

    override fun close() {
        closed = true
        try {
            socket?.close()
        } catch (e: IOException) {
            // Closing anyway.
        }
    }

    private class Reply(
        val status: String,
        val body: ByteArray,
        val type: String = "text/plain; charset=utf-8",
        val after: () -> Unit = {},
    )

    private fun text(status: String, words: String, after: () -> Unit = {}) =
        Reply(status, words.toByteArray(Charsets.UTF_8), after = after)

    private fun serve(client: Socket) {
        client.use {
            // While the socket closes, one more can still get through to a thread that's waiting on it.
            if (closed) return
            try {
                client.soTimeout = TIMEOUT_MS
                val input = BufferedInputStream(client.getInputStream())
                val reply = answer(input)
                val out = client.getOutputStream()
                out.write(
                    (
                        "HTTP/1.1 ${reply.status}\r\nContent-Type: ${reply.type}\r\n" +
                            "Content-Length: ${reply.body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII),
                )
                out.write(reply.body)
                out.flush()
                reply.after()
            } catch (e: IOException) {
                // The other end went away.
            }
        }
    }

    private fun answer(input: InputStream): Reply {
        val request = line(input)?.split(' ') ?: return text("400 Bad Request", "Bad request.")
        val headers = HashMap<String, String>()
        while (true) {
            val line = line(input) ?: return text("400 Bad Request", "Bad request.")
            if (line.isEmpty()) break
            if (headers.size >= MOST_HEADERS) return text("400 Bad Request", "Bad request.")
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':', "").trim()
        }
        val method = request.getOrNull(0)
        val path = request.getOrNull(1)
        if (method == "GET" && path == "/") {
            return Reply("200 OK", PAGE.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8")
        }
        if (method != "POST" || (path != "/backup" && path != "/restore")) return text("404 Not Found", "Not found.")

        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MOST_BYTES) return text("413 Payload Too Large", "That file is too big to be a backup.")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return text("400 Bad Request", "The file didn't arrive whole.")
            read += n
        }

        synchronized(work) {
            if (wrong >= MOST_WRONG) return text("429 Too Many Requests", SHUT)
            if (!MessageDigest.isEqual(headers["x-code"].orEmpty().toByteArray(), code.toByteArray())) {
                wrong += 1
                if (wrong < MOST_WRONG) return text("403 Forbidden", "That isn't the code on the TV.")
                return text("429 Too Many Requests", SHUT) {
                    close()
                    locked()
                }
            }
            return try {
                val password = URLDecoder.decode(headers["x-password"].orEmpty(), "UTF-8")
                if (path == "/backup") {
                    Reply("200 OK", export(password), "application/octet-stream")
                } else {
                    restore(body, password)
                    text("200 OK", "Restored. Couchside is restarting on the TV.") {
                        close()
                        restored()
                    }
                }
            } catch (e: BackupException) {
                text("400 Bad Request", e.message.orEmpty())
            } catch (e: Exception) {
                // Its words could quote a login, so they stay here.
                text("500 Internal Server Error", "The TV couldn't do that.")
            }
        }
    }

    /** One header line, or null when there is none or it's too long. */
    private fun line(input: InputStream): String? {
        val bytes = StringBuilder()
        while (bytes.length <= LONGEST_LINE) {
            val next = input.read()
            if (next < 0) return null
            if (next == '\n'.code) return bytes.toString().trimEnd('\r')
            bytes.append(next.toChar())
        }
        return null
    }

    companion object {
        const val PORT = 8765
        private const val TIMEOUT_MS = 15_000
        private const val MOST_BYTES = 4 * 1024 * 1024
        private const val MOST_HEADERS = 60
        private const val LONGEST_LINE = 8192
        private const val MOST_WRONG = 5
        private const val SHUT = "Too many wrong codes. Open Backup on the TV again for a new one."

        fun newCode(): String = "%06d".format(SecureRandom().nextInt(1_000_000))

        private val PAGE = """
<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Couchside backup</title>
<style>
body{font:16px system-ui,sans-serif;background:#1d2029;color:#f4ead9;max-width:28rem;margin:0 auto;padding:1.5rem}
input,button{font:inherit;box-sizing:border-box;width:100%;padding:.7rem;margin:.35rem 0;border-radius:.6rem;border:0}
button{background:#3cf0a0;color:#10231a;font-weight:600}
h2{margin-top:2rem;font-size:1.1rem}
#say{min-height:1.5rem;margin-top:1rem}
</style></head><body>
<h1>Couchside backup</h1>
<input id="code" inputmode="numeric" placeholder="Code shown on the TV" autocomplete="off">
<input id="password" type="password" placeholder="Backup password (8 or more characters)">
<h2>Save a backup</h2>
<p>The file holds your sources and their logins, locked with the password. Keep both: without the password it can't be opened.</p>
<button id="save">Download backup</button>
<h2>Restore</h2>
<p>This replaces what's on the TV now.</p>
<input id="file" type="file">
<button id="load">Restore this file</button>
<p id="say" role="status"></p>
<script>
const byId = id => document.getElementById(id);
const say = words => byId('say').textContent = words;
function send(path, body) {
  return fetch(path, {method: 'POST', body, headers: {
    'X-Code': byId('code').value.trim(),
    'X-Password': encodeURIComponent(byId('password').value)}});
}
byId('save').onclick = async () => {
  say('Working…');
  try {
    const reply = await send('/backup');
    if (!reply.ok) return say(await reply.text());
    const link = document.createElement('a');
    link.href = URL.createObjectURL(await reply.blob());
    link.download = 'couchside-backup-' + new Date().toISOString().slice(0, 10) + '.csbk';
    link.click();
    say('Saved to your downloads.');
  } catch (e) { say('The TV did not answer. Keep the Backup screen open on it.'); }
};
byId('load').onclick = async () => {
  const file = byId('file').files[0];
  if (!file) return say('Choose the backup file first.');
  if (!confirm('Replace everything on the TV with this backup?')) return;
  say('Working…');
  try { say(await (await send('/restore', file)).text()); }
  catch (e) { say('The TV did not answer. Keep the Backup screen open on it.'); }
};
</script></body></html>
""".trimIndent()
    }
}
