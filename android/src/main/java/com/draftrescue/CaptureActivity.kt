package com.draftrescue

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Invisible screen between the app and the camera. When Android kills the app behind the camera, it
 * starts this screen again and hands it the photo. React Native is not running yet at that moment
 * and would drop it, so the photo is stored here, without any JS.
 */
class CaptureActivity : ComponentActivity() {
  private lateinit var requestId: String
  private lateinit var draftId: String
  private lateinit var field: String

  private var launched = false
  private var taken = false
  private var storing = false
  private var picked: Uri? = null

  private val giveUp = Runnable { if (!storing && hasWindowFocus()) cancel() }

  private val camera = registerForActivityResult(TakePhoto()) { success ->
    taken = success
    if (success) store("jpg") { } else cancel()
  }

  private val gallery = registerForActivityResult(PickVisualMedia()) { uri ->
    if (uri == null) cancel() else copyPicked(uri)
  }

  private val permission = registerForActivityResult(RequestPermission()) { granted ->
    if (granted) openCamera()
    else done(CaptureRequests.Result.Failed("permission-denied", "The camera permission was denied"))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    requestId = intent.getStringExtra(REQUEST) ?: return finish()
    draftId = intent.getStringExtra(DRAFT) ?: return finish()
    field = intent.getStringExtra(FIELD) ?: return finish()

    if (savedInstanceState != null) {
      launched = savedInstanceState.getBoolean(LAUNCHED)
      taken = savedInstanceState.getBoolean(TAKEN)
      @Suppress("DEPRECATION")
      picked = savedInstanceState.getParcelable(PICKED)
    }
    val uri = picked
    when {
      uri != null -> copyPicked(uri) // Stopped while copying: copy again.
      taken -> store("jpg") { } // Rebuilt while storing: make sure it is done.
      launched -> Unit // The result is on its way.
      intent.getBooleanExtra(GALLERY, false) -> launch {
        gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
      }
      needsPermission() -> launch { permission.launch(Manifest.permission.CAMERA) }
      else -> openCamera()
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putBoolean(LAUNCHED, launched)
    outState.putBoolean(TAKEN, taken)
    outState.putParcelable(PICKED, picked)
  }

  /**
   * This screen is invisible, so it must never stay in front: the app would look frozen. That can
   * happen when the camera app disappears without an answer.
   */
  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    window.decorView.removeCallbacks(giveUp)
    if (hasFocus) window.decorView.postDelayed(giveUp, GIVE_UP_MS)
  }

  override fun onDestroy() {
    window.decorView.removeCallbacks(giveUp)
    super.onDestroy()
  }

  private fun openCamera() = launch {
    val file = captureFile().apply { parentFile?.mkdirs() }
    camera.launch(FileProvider.getUriForFile(this, "$packageName.draftrescue", file))
  }

  private fun launch(block: () -> Unit) {
    launched = true
    try {
      block()
    } catch (e: ActivityNotFoundException) {
      done(CaptureRequests.Result.Failed("no-app", "No camera or gallery app was found"))
    } catch (e: SecurityException) {
      done(CaptureRequests.Result.Failed("permission-denied", e.message ?: "The camera was refused"))
    }
  }

  /** Android refuses to open the camera app when the manifest lists CAMERA but it is not granted. */
  private fun needsPermission(): Boolean {
    val declared = packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
    return declared.orEmpty().contains(Manifest.permission.CAMERA) &&
      checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
  }

  private fun copyPicked(uri: Uri) {
    picked = uri
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)) ?: "jpg"
    val resolver = applicationContext.contentResolver
    store(extension) { file ->
      file.parentFile?.mkdirs()
      val input = resolver.openInputStream(uri) ?: throw IOException("The photo could not be opened")
      input.use { from -> file.outputStream().use { from.copyTo(it) } }
    }
  }

  private fun store(extension: String, fill: (File) -> Unit) {
    storing = true
    val file = captureFile()
    val drafts = DraftStore.get(this)
    worker.execute {
      val result = try {
        fill(file)
        if (!isImage(file)) throw IOException("No photo was received")
        drafts.addPhoto(draftId, requestId, field, file, extension)
          ?.let { CaptureRequests.Result.Saved(it) } ?: CaptureRequests.Result.Cancelled
      } catch (e: Exception) { // Content providers of other apps can throw anything.
        file.delete()
        CaptureRequests.Result.Failed("photo-failed", e.message ?: "The photo could not be saved")
      }
      runOnUiThread { done(result) }
    }
  }

  private fun isImage(file: File): Boolean {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, size)
    return size.outWidth > 0 && size.outHeight > 0
  }

  private fun cancel() {
    captureFile().delete()
    done(CaptureRequests.Result.Cancelled)
  }

  private fun done(result: CaptureRequests.Result) {
    CaptureRequests.finish(requestId, result)
    finish()
  }

  private fun captureFile() = File(captureDir(this), requestId)

  /** Grants access by hand, because newer Android versions stop doing it for us. */
  private class TakePhoto : TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
      super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri("", input)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
      }
  }

  companion object {
    private const val REQUEST = "request"
    private const val DRAFT = "draft"
    private const val FIELD = "field"
    private const val GALLERY = "gallery"
    private const val LAUNCHED = "launched"
    private const val TAKEN = "taken"
    private const val PICKED = "picked"
    private const val GIVE_UP_MS = 5_000L
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    private val worker = Executors.newSingleThreadExecutor()

    fun intent(context: Context, requestId: String, draftId: String, field: String, gallery: Boolean): Intent =
      Intent(context, CaptureActivity::class.java)
        .putExtra(REQUEST, requestId)
        .putExtra(DRAFT, draftId)
        .putExtra(FIELD, field)
        .putExtra(GALLERY, gallery)

    fun captureDir(context: Context) = File(context.cacheDir, "draftrescue")

    /** Camera files that were never collected, for example after the app was swiped away. */
    fun deleteLeftovers(context: Context) {
      val old = System.currentTimeMillis() - DAY_MS
      captureDir(context).listFiles().orEmpty().filter { it.lastModified() < old }.forEach { it.delete() }
    }
  }
}
