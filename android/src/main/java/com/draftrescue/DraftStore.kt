package com.draftrescue

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest

class Draft(val key: String, val version: Int, val updatedAt: Long, val expiresAt: Long, val values: String)

class DraftSummary(val key: String, val updatedAt: Long, val hasRescuedPhoto: Boolean)

/**
 * One folder per draft:
 * ```
 * <id>/draft.bin   encrypted form values
 * <id>/photos/     photos taken for this draft
 * <id>/inbox/      photos the form has not received yet
 * ```
 * The id is a hash, because keys often contain a user id.
 */
class DraftStore(
  private val root: File,
  private val cipher: DraftCipher,
  private val now: () -> Long = System::currentTimeMillis,
) {
  val inbox = PhotoInbox(root)

  @Synchronized fun save(key: String, values: String, version: Int, keepForMs: Long) {
    val id = idOf(key)
    val time = now()
    val plain = ByteArrayOutputStream().also { bytes ->
      DataOutputStream(bytes).run {
        writeInt(FORMAT)
        writeInt(version)
        writeLong(time)
        // Infinity in JS arrives as the largest Long.
        writeLong(if (keepForMs > Long.MAX_VALUE - time) Long.MAX_VALUE else time + keepForMs)
        writeBlob(key.toByteArray())
        writeBlob(values.toByteArray())
      }
    }.toByteArray()
    writeSafely(File(folder(id), FILE), cipher.seal(plain, id.toByteArray()))
  }

  /** Returns null, and deletes what is left, when the draft is too old or from another form version. */
  @Synchronized fun load(key: String, version: Int): Draft? {
    val id = idOf(key)
    // Photos without a draft belong to a form that is gone.
    if (!exists(id)) folder(id).deleteRecursively()
    val draft = read(id) ?: return null
    if (draft.version == version && !expired(draft)) return draft
    clear(key)
    return null
  }

  /** Returns null, and deletes the photo, when the draft was cleared while the camera was open. */
  @Synchronized fun addPhoto(id: String, requestId: String, field: String, source: File, extension: String): InboxPhoto? {
    if (exists(id)) return inbox.add(id, requestId, field, source, extension)
    source.delete()
    return null
  }

  /** Newest first. */
  @Synchronized fun list(): List<DraftSummary> =
    root.list().orEmpty().mapNotNull { id ->
      val draft = read(id)
      when {
        draft == null -> null
        expired(draft) -> { File(root, id).deleteRecursively(); null }
        else -> DraftSummary(draft.key, draft.updatedAt, inbox.read(id).isNotEmpty())
      }
    }.sortedByDescending { it.updatedAt }

  @Synchronized fun clear(key: String) {
    File(root, idOf(key)).deleteRecursively()
  }

  @Synchronized fun clearAll() {
    root.deleteRecursively()
  }

  private fun expired(draft: Draft) = now() >= draft.expiresAt

  private fun folder(id: String) = File(root, id)

  private fun exists(id: String) = File(folder(id), FILE).isFile

  /** A draft that cannot be read counts as missing. It is not deleted: Keystore can fail for a moment. */
  private fun read(id: String): Draft? {
    val file = File(folder(id), FILE)
    if (!file.isFile) return null
    return try {
      DataInputStream(ByteArrayInputStream(cipher.open(file.readBytes(), id.toByteArray()))).run {
        if (readInt() != FORMAT) return null
        val version = readInt()
        val updatedAt = readLong()
        val expiresAt = readLong()
        Draft(String(readBlob()), version, updatedAt, expiresAt, String(readBlob()))
      }
    } catch (e: GeneralSecurityException) {
      null
    } catch (e: IOException) {
      null
    }
  }

  companion object {
    private const val FILE = "draft.bin"
    private const val FORMAT = 1

    @Volatile private var instance: DraftStore? = null

    /** Shared by the JS module and [CaptureActivity], so their file access never overlaps. */
    fun get(context: Context): DraftStore = instance ?: synchronized(this) {
      instance ?: DraftStore(File(context.applicationContext.noBackupFilesDir, "draftrescue"), KeystoreCipher())
        .also { instance = it }
    }

    fun idOf(key: String): String =
      MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(32)
  }
}

private fun DataOutputStream.writeBlob(bytes: ByteArray) {
  writeInt(bytes.size)
  write(bytes)
}

private fun DataInputStream.readBlob(): ByteArray {
  val size = readInt()
  if (size < 0 || size > available()) throw IOException("Damaged draft")
  return ByteArray(size).also { readFully(it) }
}

/** The old file stays complete until the new one is fully on disk. */
internal fun writeSafely(target: File, bytes: ByteArray) {
  val dir = target.parentFile!!
  if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Could not create a folder")
  val tmp = File(dir, target.name + ".tmp")
  FileOutputStream(tmp).use {
    it.write(bytes)
    it.fd.sync()
  }
  moveFile(tmp, target)
}

internal fun moveFile(from: File, to: File) {
  if (from.renameTo(to)) return
  // Android replaces the target in one step. Windows, where unit tests run, needs it gone first.
  to.delete()
  if (!from.renameTo(to)) throw IOException("Could not save ${to.name}")
}
