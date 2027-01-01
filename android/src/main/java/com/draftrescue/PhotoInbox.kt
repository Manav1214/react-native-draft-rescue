package com.draftrescue

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

class InboxPhoto(val id: String, val field: String, val file: File)

/** Photos wait here until the form has saved them, so a crash in between loses nothing. */
class PhotoInbox(private val root: File) {

  /** Takes over [source]. Adding the same [requestId] again replaces the earlier photo. */
  @Synchronized fun add(draftId: String, requestId: String, field: String, source: File, extension: String): InboxPhoto {
    val photo = File(photos(draftId).apply { mkdirs() }, "$requestId.$extension")
    moveFile(source, photo)
    val record = ByteArrayOutputStream().also {
      DataOutputStream(it).run {
        writeUTF(field)
        writeUTF(photo.name)
        writeLong(System.currentTimeMillis())
      }
    }.toByteArray()
    writeSafely(File(records(draftId), requestId), record)
    return InboxPhoto(requestId, field, photo)
  }

  /** Oldest first, so the newest photo wins when a field has two. */
  @Synchronized fun read(draftId: String): List<InboxPhoto> =
    records(draftId).listFiles().orEmpty()
      .filter { !it.name.endsWith(".tmp") }
      .mapNotNull { record ->
        try {
          DataInputStream(ByteArrayInputStream(record.readBytes())).run {
            val field = readUTF()
            val photo = File(photos(draftId), readUTF())
            val time = readLong()
            if (photo.length() > 0) time to InboxPhoto(record.name, field, photo) else null
          }
        } catch (e: IOException) {
          null
        }
      }
      .sortedBy { it.first }
      .map { it.second }

  /** Forgets the records. The photos stay. */
  @Synchronized fun remove(draftId: String, requestIds: List<String>) {
    records(draftId).listFiles().orEmpty().filter { it.name in requestIds }.forEach { it.delete() }
  }

  /** Deletes photos of this draft. Any other path is ignored. */
  @Synchronized fun deletePhotos(draftId: String, paths: List<String>) {
    val dir = photos(draftId)
    for (path in paths) {
      val file = File(path)
      if (file.parentFile?.canonicalFile == dir.canonicalFile) file.delete()
    }
  }

  private fun photos(draftId: String) = File(root, "$draftId/photos")

  private fun records(draftId: String) = File(root, "$draftId/inbox")
}
