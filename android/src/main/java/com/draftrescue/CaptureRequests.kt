package com.draftrescue

/** Connects [CaptureActivity] to the waiting JS promise. Empty after the app was killed. */
internal object CaptureRequests {
  sealed interface Result {
    class Saved(val photo: InboxPhoto) : Result
    object Cancelled : Result
    class Failed(val code: String, val message: String) : Result
  }

  private var requestId: String? = null
  private var listener: ((Result) -> Unit)? = null
  private var covered = false

  /** Returns false when another request is still open. */
  @Synchronized fun open(id: String, onResult: (Result) -> Unit): Boolean {
    if (requestId != null) return false
    requestId = id
    listener = onResult
    covered = false
    return true
  }

  fun finish(id: String, result: Result) = take(id)?.invoke(result)

  fun abandon() = take(null)?.invoke(Result.Cancelled)

  @Synchronized fun appCovered() {
    covered = true
  }

  /** The app was covered and is in front again without a result, so the capture screen is gone. */
  fun appShown() {
    if (synchronized(this) { covered }) abandon()
  }

  @Synchronized private fun take(id: String?): ((Result) -> Unit)? {
    if (id != null && id != requestId) return null
    return listener.also {
      requestId = null
      listener = null
    }
  }
}
