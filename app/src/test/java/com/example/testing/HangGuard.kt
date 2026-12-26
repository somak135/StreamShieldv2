package com.example.testing

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.atomic.AtomicReference

/**
 * Fails a test that runs longer than [limitMs], with a dump of every thread, instead of letting a
 * hang block the whole unit-test run for hours (a full run once sat for good in
 * `ContinueVmTest.setUp`, see [FreshAppSingletons]).
 *
 * Unlike JUnit's `Timeout` rule, the test keeps running on its own thread: under Robolectric that
 * is the sandbox's main thread, and moving the test to another thread breaks the main looper. A
 * watchdog thread prints the dump and interrupts the test thread (a waiting `runBlocking` then
 * throws); the test fails with the dump as its message. A test that ignores the interrupt still
 * gets its dump on stderr, and Gradle's own limit (`app/build.gradle.kts`) ends the run.
 * Used by the tests that build a StreamShieldViewModel or a BrowserController.
 */
class HangGuard(private val limitMs: Long = 120_000) : TestRule {

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val testThread = Thread.currentThread()
            val dump = AtomicReference<String?>(null)
            val dog = Thread({
                try {
                    Thread.sleep(limitMs)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                val text = threadDump("HangGuard: ${description.displayName} still running after $limitMs ms")
                dump.set(text)
                System.err.println(text)
                testThread.interrupt()
            }, "HangGuard ${description.methodName}")
            dog.isDaemon = true
            dog.start()
            var failure: Throwable? = null
            try {
                base.evaluate()
            } catch (t: Throwable) {
                failure = t
            } finally {
                dog.interrupt()
                dog.join()
            }
            val timedOut = dump.get()
            if (timedOut != null) {
                Thread.interrupted() // the interrupt must not reach the next test
                throw AssertionError(timedOut, failure)
            }
            failure?.let { throw it }
        }
    }

    companion object {
        /** Every live thread's name, state and stack, like jstack. */
        fun threadDump(title: String): String = buildString {
            appendLine(title)
            for ((thread, stack) in Thread.getAllStackTraces().entries.sortedBy { it.key.name }) {
                appendLine()
                append('"').append(thread.name).append("\" ").append(thread.state)
                if (thread.isDaemon) append(" daemon")
                appendLine()
                for (frame in stack) appendLine("    at $frame")
            }
        }
    }
}
