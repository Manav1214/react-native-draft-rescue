package com.draftrescue

import android.net.Uri
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.WritableArray
import com.facebook.react.bridge.WritableMap
import com.facebook.react.common.LifecycleState
import com.facebook.react.module.annotations.ReactModule
import java.util.UUID
import java.util.concurrent.Executors

@ReactModule(name = DraftRescueModule.NAME)
class DraftRescueModule(private val context: ReactApplicationContext) :
  NativeDraftRescueSpec(context), LifecycleEventListener {

  private val store = DraftStore.get(context)

  init {
    context.addLifecycleEventListener(this)
    worker.execute { CaptureActivity.deleteLeftovers(context) }
  }

  override fun getName() = NAME

  override fun save(key: String, values: String, version: Double, keepForMs: Double, promise: Promise) =
    run(promise) {
      store.save(key, values, version.toInt(), keepForMs.toLong())
      null
    }

  override fun load(key: String, version: Double, promise: Promise) = run(promise) {
    store.load(key, version.toInt())?.let { draft ->
      Arguments.createMap().apply {
        putString("values", draft.values)
        putDouble("updatedAt", draft.updatedAt.toDouble())
        putArray("photos", photos(key))
      }
    }
  }

  override fun waitingPhotos(key: String, promise: Promise) = run(promise) { photos(key) }

  override fun list(promise: Promise) = run(promise) {
    store.list().toArray {
      Arguments.createMap().apply {
        putString("key", it.key)
        putDouble("updatedAt", it.updatedAt.toDouble())
        putBoolean("hasRescuedPhoto", it.hasRescuedPhoto)
      }
    }
  }

  override fun openPhoto(key: String, field: String, source: String, promise: Promise) {
    val activity = context.currentActivity
    // Android silently ignores screens started from the background, and the promise would never end.
    if (activity == null || context.lifecycleState != LifecycleState.RESUMED) {
      return promise.reject("not-visible", "The app must be open on screen to take a photo")
    }
    val requestId = UUID.randomUUID().toString()
    val opened = CaptureRequests.open(requestId) { result ->
      when (result) {
        is CaptureRequests.Result.Saved -> promise.resolve(result.photo.toMap())
        is CaptureRequests.Result.Cancelled -> promise.resolve(null)
        is CaptureRequests.Result.Failed -> promise.reject(result.code, result.message)
      }
    }
    if (!opened) return promise.reject("busy", "Another photo is already being taken")
    val intent = CaptureActivity.intent(activity, requestId, DraftStore.idOf(key), field, source == "gallery")
    activity.runOnUiThread { activity.startActivity(intent) }
  }

  override fun confirmPhotos(key: String, ids: ReadableArray, promise: Promise) = run(promise) {
    store.inbox.remove(DraftStore.idOf(key), ids.strings())
    null
  }

  override fun deletePhotos(key: String, uris: ReadableArray, promise: Promise) = run(promise) {
    store.inbox.deletePhotos(DraftStore.idOf(key), uris.strings().mapNotNull { Uri.parse(it).path })
    null
  }

  override fun clear(key: String, promise: Promise) = run(promise) {
    store.clear(key)
    null
  }

  override fun clearAll(promise: Promise) = run(promise) {
    store.clearAll()
    CaptureActivity.captureDir(context).deleteRecursively()
    null
  }

  override fun onHostResume() {
    CaptureRequests.appShown()
  }

  override fun onHostPause() {
    CaptureRequests.appCovered()
  }

  override fun onHostDestroy() = Unit

  override fun invalidate() {
    context.removeLifecycleEventListener(this)
    CaptureRequests.abandon()
    super.invalidate()
  }

  private fun photos(key: String) = store.inbox.read(DraftStore.idOf(key)).toArray { it.toMap() }

  private fun InboxPhoto.toMap() = Arguments.createMap().apply {
    putString("id", id)
    putString("field", field)
    putString("uri", Uri.fromFile(file).toString())
  }

  private fun <T> List<T>.toArray(map: (T) -> WritableMap): WritableArray =
    Arguments.createArray().also { array -> forEach { array.pushMap(map(it)) } }

  private fun ReadableArray.strings() = (0 until size()).mapNotNull { getString(it) }

  private fun run(promise: Promise, block: () -> Any?) {
    worker.execute {
      try {
        promise.resolve(block())
      } catch (e: Exception) {
        promise.reject("storage-failed", e.message ?: e.javaClass.simpleName, e)
      }
    }
  }

  companion object {
    const val NAME = "DraftRescue"

    /** One thread, so a load always sees the save that was asked for before it. */
    private val worker = Executors.newSingleThreadExecutor()
  }
}
