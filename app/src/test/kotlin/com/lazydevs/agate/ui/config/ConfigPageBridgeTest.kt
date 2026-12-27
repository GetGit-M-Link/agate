package com.lazydevs.agate.ui.config

import com.lazydevs.agate.apps.ConfigScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeConfigScript(override val name: String = "Face", private val answer: (String) -> String? = { """{"ok":true,"result":$it}""" }) : ConfigScript {
    val received = mutableListOf<String>()
    val events = mutableListOf<String>()
    override val pushes = MutableSharedFlow<String>()
    override suspend fun open() { events += "open" }
    override suspend fun close() { events += "close" }
    override suspend fun send(json: String): String? { received += json; return answer(json) }
}

class ConfigPageBridgeTest {
    private val evaluated = mutableListOf<String>()

    @Test
    fun `hello replays the scripts that are already ready`() = runTest(UnconfinedTestDispatcher()) {
        val bridge = ConfigPageBridge(this).also { it.attach { js -> evaluated += js } }
        bridge.ready("pkjs")
        bridge.onCall("""{"id":1,"method":"hello"}""")
        assertTrue(evaluated[0].contains("""window.__pebbleConfig.ready("pkjs")"""), evaluated[0])
        assertTrue(evaluated[1].contains("""window.__pebbleConfig.reply(1, "{\"ready\":[\"pkjs\"]}")"""), evaluated[1])
        bridge.forget("pkjs")
        bridge.onCall("""{"id":2,"method":"hello"}""")
        assertTrue(evaluated[2].contains("""reply(2, "{\"ready\":[]}")"""), evaluated[2])
    }

    @Test
    fun `sendMessage goes to the named script and its answer back to the page`() = runTest(UnconfinedTestDispatcher()) {
        val script = FakeConfigScript()
        val bridge = ConfigPageBridge(this).also { it.attach { js -> evaluated += js }; it.scripts = mapOf("pkjs" to script) }
        bridge.onCall("""{"id":7,"method":"sendMessage","target":"pkjs","message":{"method":"page","params":{"chunk":0}}}""")
        assertEquals(listOf("""{"method":"page","params":{"chunk":0}}"""), script.received)
        assertTrue(evaluated.single().contains("""reply(7, "{\"ok\":true,\"result\":{\"method\":\"page\""""), evaluated.single())
    }

    @Test
    fun `unknown scripts, unanswered messages and other methods get an error reply`() = runTest(UnconfinedTestDispatcher()) {
        val bridge = ConfigPageBridge(this).also {
            it.attach { js -> evaluated += js }
            it.scripts = mapOf("pkjs" to FakeConfigScript(answer = { null }))
        }
        bridge.onCall("""{"id":1,"method":"sendMessage","target":"plugin","message":{}}""")
        bridge.onCall("""{"id":2,"method":"sendMessage","target":"pkjs","message":{}}""")
        bridge.onCall("""{"id":3,"method":"webSignIn"}""")
        bridge.onCall("not json")
        assertEquals(3, evaluated.size)
        assertTrue(evaluated[0].contains("no script called 'plugin'"), evaluated[0])
        assertTrue(evaluated[1].contains("Face did not answer"), evaluated[1])
        assertTrue(evaluated[2].contains("webSignIn is not available"), evaluated[2])
    }

    @Test
    fun `pushes are guarded so a page without the shim is not broken`() = runTest(UnconfinedTestDispatcher()) {
        val bridge = ConfigPageBridge(this).also { it.attach { js -> evaluated += js } }
        bridge.push("pkjs", """{"a":1}""")
        assertEquals("""if (window.__pebbleConfig) { window.__pebbleConfig.message("pkjs", "{\"a\":1}"); }""", evaluated.single())
    }
}
