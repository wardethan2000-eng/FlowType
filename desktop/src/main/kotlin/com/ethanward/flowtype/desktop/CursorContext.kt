package com.ethanward.flowtype.desktop

import org.json.JSONObject
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Text immediately around the cursor in the focused desktop field (never logged). */
data class CursorSnippet(
    val before: String,
    val after: String = "",
)

/**
 * Reads a short snippet of text around the cursor from `flowtype-focusd`, the
 * lightweight AT-SPI2 focus tracker listening on `$XDG_RUNTIME_DIR/flowtype/focus.sock`
 * (typically ~3–8 ms, even in large Chrome web apps like Clio Manage).
 *
 * Always skips password fields, read-only pages, and terminal TUIs with a
 * frozen cursor, never writes or logs field text, and returns null on any
 * timeout or error so dictation never stalls.
 */
object CursorContext {
    const val MAX_CHARS = 80

    private val BOX_BORDER_LINE = Regex("^[\\s\\u2500-\\u257F]+$")
    private val LEFT_BORDER = Regex("^\\s*[│┃║]\\s?")
    private val TUI_PROMPT = Regex("^\\s*[>❯›➜»](?:[\\s\\u00A0]+(.*)|\\s*)$")
    private val SHELL_PROMPT = Regex("^(?:\\s*|.*(?:@|~|]|/)\\S*)[$#%](?:\\s+(.*)|\\s*)$")

    private val TERMINAL_APPS = setOf(
        "konsole", "org.kde.konsole", "kitty", "alacritty", "wezterm",
        "org.wezfurlong.wezterm", "gnome-terminal", "gnome-terminal-server", "foot",
    )
    private val PLAIN_SHELL_TITLE = Regex("(?i)(?:^|[:\\s/\\-—])(?:bash|zsh|fish)(?:\\s*[—\\-]|\\s|$)")

    /**
     * True when [window] is a terminal running a plain interactive shell
     * (bash/zsh/fish), where the real terminal cursor tracks typing — as
     * opposed to a full-screen TUI app (agy/claude/vim) whose cursor is virtual.
     */
    fun isPlainShell(window: ActiveWindow?): Boolean {
        if (window == null) return false
        val cls = window.resourceClass.trim().lowercase()
        val name = window.resourceName.trim().lowercase()
        if (cls !in TERMINAL_APPS && name !in TERMINAL_APPS) return false
        return PLAIN_SHELL_TITLE.containsMatchIn(window.caption)
    }

    fun socketPath(): Path {
        val runtime = System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }
            ?: "/run/user/${ProcessHandle.current().info().user().orElse("1000")}"
        return Path.of(runtime, "flowtype", "focus.sock")
    }

    /**
     * Queries `flowtype-focusd` over its user-private Unix socket for the
     * focused field in [window]. Returns null when the daemon isn't running,
     * the field is a password or read-only, or the read exceeds [timeoutMs].
     */
    fun queryAtSpi(
        window: ActiveWindow? = null,
        timeoutMs: Long = 250,
        socket: Path = socketPath(),
    ): CursorSnippet? {
        if (!Files.exists(socket)) return null
        val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "flowtype-focus-read").apply { isDaemon = true } }
        val allowShell = isPlainShell(window)
        return try {
            val future = exec.submit(Callable { readSocket(socket, window?.pid, allowShell) })
            parseResponse(future.get(timeoutMs, TimeUnit.MILLISECONDS), requireShellPrompt = allowShell)
        } catch (_: Throwable) {
            null
        } finally {
            exec.shutdownNow()
        }
    }

    private fun readSocket(socket: Path, pid: Long?, allowShell: Boolean): String {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { ch ->
            ch.connect(UnixDomainSocketAddress.of(socket))
            val parts = buildList {
                pid?.let { add(it.toString()) }
                if (allowShell) add("shell")
            }
            val req = (parts.joinToString(" ") + "\n").toByteArray(Charsets.UTF_8)
            val out = ByteBuffer.wrap(req)
            while (out.hasRemaining()) ch.write(out)

            val bytes = java.io.ByteArrayOutputStream()
            val buf = ByteBuffer.allocate(1024)
            while (true) {
                buf.clear()
                val n = ch.read(buf)
                if (n <= 0) break
                bytes.write(buf.array(), 0, n)
                if (bytes.size() > 16_384 || buf.array()[n - 1] == '\n'.code.toByte()) break
            }
            return bytes.toString(Charsets.UTF_8).trim()
        }
    }

    /** Parses the JSON response from `flowtype-focusd` and cleans field or terminal text. */
    internal fun parseResponse(json: String, requireShellPrompt: Boolean = false): CursorSnippet? {
        if (json.isEmpty()) return null
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val rawBefore = obj.optString("before", "")
        val rawAfter = obj.optString("after", "")
        return if (obj.optBoolean("terminal", false)) {
            cleanTerminal(rawBefore, rawAfter, requireShellPrompt)
        } else {
            cleanField(rawBefore, rawAfter)
        }
    }

    /** Cleans text from a normal GUI or browser text box. */
    internal fun cleanField(rawBefore: String, rawAfter: String): CursorSnippet {
        val before = rawBefore.replace("\uFFFC", "").takeLast(MAX_CHARS)
        val afterSameLine = rawAfter.replace("\uFFFC", "").substringBefore('\n')
        val after = afterSameLine.take(MAX_CHARS)
        return CursorSnippet(before = before, after = after)
    }

    /**
     * Extracts just the user's current input around the cursor from a terminal
     * screen buffer, stripping prompt prefixes (`> `, `❯ `, `user@host:~$ `),
     * box-drawing borders (`───`, `│`), and trailing screen-padding spaces, and
     * never crossing above a prompt or border into previous terminal output.
     */
    internal fun cleanTerminal(rawBefore: String, rawAfter: String, requireShellPrompt: Boolean = false): CursorSnippet? {
        // After cursor: only the current line up to any box-drawing border, with trailing pad spaces trimmed.
        val afterLine = rawAfter
            .substringBefore('\n')
            .takeWhile { it !in '\u2500'..'\u257F' }
            .trimEnd(' ', '\t', '\u00A0')
            .take(MAX_CHARS)

        val rawLines = rawBefore.replace("\uFFFC", "").split('\n')
        val collected = ArrayList<String>()
        val startIdx = rawLines.lastIndex
        val minIdx = maxOf(0, startIdx - 4)
        var foundShellPrompt = false

        for (i in startIdx downTo minIdx) {
            val isCursorLine = (i == startIdx)
            val line = rawLines[i].replace('\u00A0', ' ')
            val unboxed = LEFT_BORDER.replace(line, "")
            if (!isCursorLine && unboxed.isBlank()) break
            if (BOX_BORDER_LINE.matches(line) || (!isCursorLine && BOX_BORDER_LINE.matches(unboxed))) break

            val promptStripped = stripPrompt(unboxed)
            if (promptStripped != null) {
                if (SHELL_PROMPT.matches(unboxed)) foundShellPrompt = true
                collected.add(if (isCursorLine) promptStripped else promptStripped.trimEnd())
                break
            }
            if (isCursorLine) {
                collected.add(unboxed)
            } else {
                collected.add(unboxed.trim())
            }
        }
        if (requireShellPrompt && !foundShellPrompt) return null

        collected.reverse()
        val before = buildString {
            for ((idx, part) in collected.withIndex()) {
                if (idx == 0) {
                    append(if (collected.size > 1) part.trimStart() else part)
                } else {
                    val trimmed = part.trimStart()
                    if (isNotEmpty() && !last().isWhitespace() && last() != '-' && trimmed.isNotEmpty()) {
                        append(' ')
                    }
                    append(trimmed)
                }
            }
        }
        val finalBefore = if (before.isBlank()) "" else before.takeLast(MAX_CHARS)
        return CursorSnippet(before = finalBefore, after = afterLine)
    }

    /** Strips a TUI or shell prompt prefix if present; returns null if the line has no prompt. */
    internal fun stripPrompt(line: String): String? {
        TUI_PROMPT.matchEntire(line)?.let { m ->
            return m.groupValues[1]
        }
        SHELL_PROMPT.matchEntire(line)?.let { m ->
            return m.groupValues[1]
        }
        return null
    }
}
