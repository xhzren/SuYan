package cn.lumina.translation

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class TranslationSessionTest {
    private fun until(condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            Thread.sleep(10)
        }
        fail("Timed out")
    }

    @Test fun seekDropsBacklogAndNeverShowsAnotherSentence() {
        val started = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val calls = CopyOnWriteArrayList<String>()
        val engine = object : Engine {
            override fun translate(line: String): String {
                calls.add(line)
                started.countDown()
                check(proceed.await(3, TimeUnit.SECONDS))
                return "译$line"
            }
            override fun close() { proceed.countDown() }
        }
        TranslationSession({ engine }, { fail() }).use { session ->
            assertEquals("A", session.display("A", listOf("A", "B"), true))
            assertTrue(started.await(3, TimeUnit.SECONDS))
            assertEquals("C", session.display("C", listOf("C", "D"), false))
            proceed.countDown()
            until { session.display("C", listOf("C", "D"), true) == "C\n译C" }
            until { session.display("D", listOf("D"), false) == "译D" }
            assertEquals("", session.display("", emptyList(), false))
            assertEquals("字\n译D", session.display("字", listOf("D"), true))
            assertEquals("", session.display("", listOf("D"), false))
            assertEquals("译A", session.display("A", listOf("A"), false))
            assertEquals(listOf("A","C","D"), calls)
        }
    }

    @Test fun engineFailureLeavesOriginalVisibleAndDoesNotRetryOnEveryTick() {
        val failed = AtomicBoolean()
        val session = TranslationSession({ throw java.io.IOException() }, { failed.set(true) })
        assertEquals("", session.display("", listOf("X"), true))
        until { failed.get() }
        assertEquals("X", session.display("X", listOf("X"), false))
        session.close()
    }

    @Test fun closedSessionIgnoresLateWorkerAndDoesNotStartOnSilence() {
        val started = CountDownLatch(1)
        val done = CountDownLatch(1)
        val engine = object : Engine {
            override fun translate(line: String): String {
                started.countDown()
                done.await(3, TimeUnit.SECONDS)
                return "late"
            }
            override fun close() { done.countDown() }
        }
        val session = TranslationSession({ engine }, { fail() })
        assertEquals("", session.display("", emptyList(), true))
        assertEquals(1L, started.count)
        session.display("cue", listOf("cue"), true)
        assertTrue(started.await(3, TimeUnit.SECONDS))
        session.close()
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals("cue", session.display("cue", listOf("cue"), true))
    }

    @Test fun invalidOrCancelledImportsLeavePreviousModelIntact() {
        val dir = Files.createTempDirectory("mt-test").toFile()
        val file = File(dir, "sample")
        try {
            file.writeText("old")
            val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
            for (input in listOf("bad", "ab", "abcd")) {
                assertThrows(IllegalArgumentException::class.java) {
                    TranslationModel.verifiedCopy(input.byteInputStream(), file, 3, sha) {}
                }
            }
            assertThrows(IllegalStateException::class.java) {
                TranslationModel.verifiedCopy("abc".byteInputStream(), file, 3, sha) { error("cancel") }
            }
            assertEquals("old", file.readText())
            assertEquals(listOf("sample"), dir.list()!!.toList())
            TranslationModel.verifiedCopy("abc".byteInputStream(), file, 3, sha) {}
            assertEquals("abc", file.readText())
        } finally {
            file.delete()
            dir.delete()
        }
    }

    @Test fun onlySupportedLanguagePairsCanStart() {
        assertTrue(TranslationSession.instruction("ja", "zh-Hans").contains("简体中文"))
        assertTrue(TranslationSession.instruction("en", "ja").contains("Japanese"))
        assertTrue(TranslationSession.instruction("ja", "en").contains("English"))
        assertThrows(IllegalArgumentException::class.java) { TranslationSession.instruction("ja", "ja") }
        assertThrows(IllegalArgumentException::class.java) { TranslationSession.instruction("ja", "unknown") }
    }
}
