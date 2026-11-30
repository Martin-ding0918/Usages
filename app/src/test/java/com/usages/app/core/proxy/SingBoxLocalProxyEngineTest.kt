package com.usages.app.core.proxy

import com.usages.app.core.model.ProxyNode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SingBoxLocalProxyEngineTest {

    private class FakeHandle(
        override val port: Int
    ) : ProxyInstanceHandle {
        @Volatile
        private var alive = true
        val stopCount = AtomicInteger(0)

        override fun isAlive(): Boolean = alive

        override fun stop() {
            alive = false
            stopCount.incrementAndGet()
        }
    }

    private fun vlessNode(id: String): ProxyNode = ProxyNode(
        id = id,
        name = "Node-$id",
        protocol = "vless",
        host = "example.com",
        port = 443,
        rawUri = "vless://uuid@example.com:443#$id",
        singBoxOutboundJson = """{"type":"vless","tag":"proxy","server":"example.com","server_port":443}"""
    )

    @Test
    fun concurrentWithProxyOnDifferentNodes_doesNotKillActiveInstances() = runBlocking {
        val nextPort = AtomicInteger(20000)
        val handles = ConcurrentHashMap<String, FakeHandle>()
        val engine = SingBoxLocalProxyEngine(
            scope = this,
            idleTimeoutMs = 60_000L,
            instanceStarterOverride = { node ->
                FakeHandle(nextPort.incrementAndGet()).also { handles[node.id] = it }
            }
        )

        val allEntered = AtomicInteger(0)
        val releaseGate = CompletableDeferred<Unit>()

        val jobs = listOf("n1", "n2", "n3").map { id ->
            async {
                engine.withProxy(vlessNode(id)) { endpoint ->
                    if (allEntered.incrementAndGet() == 3) {
                        releaseGate.complete(Unit)
                    }
                    releaseGate.await()
                    assertTrue("Instance $id must remain alive while in use", handles[id]!!.isAlive())
                    endpoint.port
                }
            }
        }

        val ports = jobs.awaitAll()
        assertEquals(3, ports.toSet().size)
        handles.values.forEach { h ->
            assertEquals(0, h.stopCount.get())
        }
        engine.stopNow()
        handles.values.forEach { h ->
            assertFalse(h.isAlive())
        }
    }

    @Test
    fun stopIfIdle_onlyStopsIdleInstancesAndPreservesActiveOnes() = runBlocking {
        val nextPort = AtomicInteger(21000)
        val handles = ConcurrentHashMap<String, FakeHandle>()
        val engine = SingBoxLocalProxyEngine(
            scope = this,
            idleTimeoutMs = 60_000L,
            instanceStarterOverride = { node ->
                FakeHandle(nextPort.incrementAndGet()).also { handles[node.id] = it }
            }
        )

        // Run and finish n1 so it becomes idle (refCount == 0)
        engine.withProxy(vlessNode("n1")) { }
        assertTrue(handles["n1"]!!.isAlive())

        val n2Entered = CompletableDeferred<Unit>()
        val n2Release = CompletableDeferred<Unit>()
        val activeJob = async {
            engine.withProxy(vlessNode("n2")) {
                n2Entered.complete(Unit)
                n2Release.await()
            }
        }

        n2Entered.await()
        engine.stopIfIdle()

        assertFalse("Idle n1 should be stopped", handles["n1"]!!.isAlive())
        assertTrue("Active n2 must NOT be stopped", handles["n2"]!!.isAlive())

        n2Release.complete(Unit)
        activeJob.await()
        engine.stopIfIdle()
        assertFalse("n2 should be stopped once idle", handles["n2"]!!.isAlive())
    }

    @Test
    fun httpAndAuthenticatedSocksRouting() = runBlocking {
        val startedIds = mutableListOf<String>()
        val engine = SingBoxLocalProxyEngine(
            scope = this,
            idleTimeoutMs = 60_000L,
            instanceStarterOverride = { node ->
                startedIds.add(node.id)
                FakeHandle(22001)
            }
        )

        val httpNode = ProxyNode(
            id = "http-1",
            name = "HTTP Auth",
            protocol = "http",
            host = "10.0.0.1",
            port = 8080,
            rawUri = "http://alice:secret@10.0.0.1:8080",
            singBoxOutboundJson = """{"type":"http","tag":"proxy","server":"10.0.0.1","server_port":8080,"username":"alice","password":"secret"}"""
        )
        val httpEndpoint = engine.withProxy(httpNode) { it }
        assertEquals(LocalProxyType.HTTP, httpEndpoint.type)
        assertEquals("alice", httpEndpoint.username)
        assertEquals("secret", httpEndpoint.password)
        assertTrue("HTTP node should not start sing-box", startedIds.isEmpty())

        val authSocksNode = ProxyNode(
            id = "socks-auth",
            name = "SOCKS Auth",
            protocol = "socks",
            host = "10.0.0.2",
            port = 1080,
            rawUri = "socks5://bob:pwd@10.0.0.2:1080",
            singBoxOutboundJson = """{"type":"socks","tag":"proxy","server":"10.0.0.2","server_port":1080,"username":"bob","password":"pwd"}"""
        )
        val socksEndpoint = engine.withProxy(authSocksNode) { it }
        assertEquals("127.0.0.1", socksEndpoint.host)
        assertEquals(22001, socksEndpoint.port)
        assertEquals(listOf("socks-auth"), startedIds)

        delay(10)
        engine.stopNow()
    }
}
