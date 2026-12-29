package com.droiddeck.launcher.black

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessTreeTest {
    @Test fun `a name with spaces and parentheses does not move the fields`() {
        val stat = "4321 (black (x) 7) T 1200 1200 0 0 -1 4210944"
        assertEquals('T', ProcessTree.state(stat))
        assertEquals(1200, ProcessTree.parent(stat))
    }

    @Test fun `a game comes with what it started, after it, and nothing else`() {
        val parents = mapOf(1 to 0, 50 to 1, 90 to 50, 80 to 90, 81 to 90, 70 to 81, 60 to 50)
        assertEquals(listOf(90, 80, 81, 70), ProcessTree.below(90, parents))
        assertEquals(emptyList<Int>(), ProcessTree.below(91, parents))
    }

    @Test fun `the number of a process is read from what Android prints`() {
        assertEquals(31337, ProcessTree.pid(FakeProcess("Process[pid=31337, hasExited=false]")))
        assertEquals(0, ProcessTree.pid(FakeProcess("something else")))
    }

    private class FakeProcess(private val text: String) : Process() {
        override fun toString() = text
        override fun getOutputStream() = throw UnsupportedOperationException()
        override fun getInputStream() = throw UnsupportedOperationException()
        override fun getErrorStream() = throw UnsupportedOperationException()
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() = Unit
    }
}
