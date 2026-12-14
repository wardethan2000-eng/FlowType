package com.ethanward.flowtype.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference

class CursorContextTest {
    @Test
    fun fieldContextStripsEmbeddedCharsAndLimitsAfterToSameLine() {
        val c = CursorContext.cleanField("Hello \uFFFCworld", " more words\nnext paragraph")
        assertEquals("Hello world", c.before)
        assertEquals(" more words", c.after)
    }

    @Test
    fun terminalEmptyPromptsNeverLeakPreviousOutput() {
        val tui = CursorContext.cleanTerminal("Previous response without a period\n> ", "    \nstatus bar")
        assertEquals("", tui?.before)
        assertEquals("", tui?.after)

        val claude = CursorContext.cleanTerminal("Done!\n────────────────────\n❯ ", "   ")
        assertEquals("", claude?.before)
        assertEquals("", claude?.after)

        val bash = CursorContext.cleanTerminal("old output\n[ethan@galaxybook FlowType-desktop]$ ", "     ")
        assertEquals("", bash?.before)
        assertEquals("", bash?.after)
    }

    @Test
    fun terminalExtractsMidSentencePromptAndWrappedLines() {
        val single = CursorContext.cleanTerminal("────────────────────\n> I was thinking we could", "   \n────────────────────")
        assertEquals("I was thinking we could", single?.before)
        assertEquals("", single?.after)

        val trailingSpace = CursorContext.cleanTerminal("> I was thinking we could ", "")
        assertEquals("I was thinking we could ", trailingSpace?.before)

        val wrapped = CursorContext.cleanTerminal(
            "Old output without period\n────────────────────\n│ > I was thinking we could meet at\n│   the office",
            "   │\n────────────────────\nstatus bar",
        )
        assertEquals("I was thinking we could meet at the office", wrapped?.before)
        assertEquals("", wrapped?.after)
    }

    @Test
    fun terminalHandlesMiddleOfLineAndShellCommands() {
        val mid = CursorContext.cleanTerminal("> I went to the ", "store yesterday.   │\nstatus bar")
        assertEquals("I went to the ", mid?.before)
        assertEquals("store yesterday.", mid?.after)

        val bash = CursorContext.cleanTerminal("ethan@laptop:~/repo$ git commit -m \"fix the", "\"   ")
        assertEquals("git commit -m \"fix the", bash?.before)
        assertEquals("\"", bash?.after)

        // Dollar amount inside text is not a shell prompt.
        val dollars = CursorContext.cleanTerminal("> It costs $25 ", "")
        assertEquals("It costs $25 ", dollars?.before)
    }

    @Test
    fun parsesJsonResponsesSafely() {
        val field = CursorContext.parseResponse("""{"terminal":false,"before":"Dear Client, I spoke with","after":" about the filing."}""")
        assertEquals(CursorSnippet("Dear Client, I spoke with", " about the filing."), field)

        val term = CursorContext.parseResponse("""{"terminal":true,"before":"> We should check","after":"   \nfooter"}""")
        assertEquals(CursorSnippet("We should check", ""), term)

        assertNull(CursorContext.parseResponse(""))
        assertNull(CursorContext.parseResponse("not json"))
    }

    @Test
    fun detectsPlainShellTabsAndRequiresShellPromptWhenAsked() {
        assertEquals(true, CursorContext.isPlainShell(ActiveWindow("org.kde.konsole", "konsole", "~ : bash — Konsole")))
        assertEquals(true, CursorContext.isPlainShell(ActiveWindow("konsole", "konsole", "FlowType : zsh — Konsole")))
        assertEquals(false, CursorContext.isPlainShell(ActiveWindow("org.kde.konsole", "konsole", "~ : agy — Konsole")))
        assertEquals(false, CursorContext.isPlainShell(ActiveWindow("org.kde.konsole", "konsole", "~ : claude — Konsole")))
        assertEquals(false, CursorContext.isPlainShell(ActiveWindow("google-chrome", "chrome", "bash guide - Google Chrome")))

        assertNull(CursorContext.cleanTerminal("Previous response line\nwithout a shell prompt", "", requireShellPrompt = true))
        assertEquals(
            CursorSnippet("git commit -m \"fix the", ""),
            CursorContext.cleanTerminal("old output\n[ethan@laptop ~]$ git commit -m \"fix the", "", requireShellPrompt = true),
        )
    }

    @Test
    fun queriesUnixSocketWithWindowPid() {
        val dir = Files.createTempDirectory("flowtype-sock-test")
        val sock = dir.resolve("focus.sock")
        val seen = AtomicReference<String>()
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        server.bind(UnixDomainSocketAddress.of(sock))
        val t = Thread {
            server.accept().use { ch ->
                val buf = ByteBuffer.allocate(64)
                val n = ch.read(buf)
                seen.set(String(buf.array(), 0, maxOf(0, n), Charsets.UTF_8).trim())
                val reply = """{"terminal":false,"before":"I spoke with","after":" on Monday."}""" + "\n"
                ch.write(ByteBuffer.wrap(reply.toByteArray(Charsets.UTF_8)))
            }
        }.apply { isDaemon = true; start() }
        try {
            val win = ActiveWindow("google-chrome", "chrome", "Clio Manage", 9058L)
            val snippet = CursorContext.queryAtSpi(win, timeoutMs = 1000, socket = sock)
            t.join(1000)
            assertEquals("9058", seen.get())
            assertEquals(CursorSnippet("I spoke with", " on Monday."), snippet)
            assertNull(CursorContext.queryAtSpi(win, socket = dir.resolve("missing.sock")))
        } finally {
            server.close()
            Files.deleteIfExists(sock)
            Files.deleteIfExists(dir)
        }
    }
}
