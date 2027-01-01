package com.draftrescue

import com.draftrescue.CaptureRequests.Result
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureRequestsTest {
  private val results = mutableListOf<Result>()

  private fun open(id: String) = CaptureRequests.open(id) { results.add(it) }

  @After fun tearDown() = CaptureRequests.abandon().let { }

  @Test fun allowsOneRequestAndAnswersOnce() {
    assertTrue(open("a"))
    assertFalse(open("b"))
    CaptureRequests.finish("b", Result.Cancelled)
    assertTrue(results.isEmpty())
    CaptureRequests.finish("a", Result.Cancelled)
    CaptureRequests.finish("a", Result.Cancelled)
    assertEquals(1, results.size)
    assertTrue(open("b"))
  }

  @Test fun givesUpOnlyAfterTheAppWasCovered() {
    open("a")
    CaptureRequests.appShown()
    assertTrue(results.isEmpty())
    CaptureRequests.appCovered()
    CaptureRequests.appShown()
    assertEquals(listOf<Result>(Result.Cancelled), results)
  }
}
