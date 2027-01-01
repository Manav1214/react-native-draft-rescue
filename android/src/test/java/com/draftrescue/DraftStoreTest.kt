package com.draftrescue

import java.io.File
import java.security.GeneralSecurityException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftStoreTest {
  @get:Rule val temp = TemporaryFolder()

  private lateinit var root: File
  private lateinit var store: DraftStore
  private var time = 1_000L
  private val cipher = FakeCipher()
  private val id = DraftStore.idOf("kyc")

  /** Keystore exists only on a device. This one keeps its rule: changed data or a lost key throws. */
  private class FakeCipher : DraftCipher {
    var keyLost = false

    override fun seal(plain: ByteArray, aad: ByteArray) = aad + plain.map { (it.toInt() xor 0x5a).toByte() }

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
      if (keyLost || sealed.size < aad.size || !sealed.copyOf(aad.size).contentEquals(aad)) {
        throw GeneralSecurityException("bad")
      }
      return sealed.drop(aad.size).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
    }
  }

  @Before fun setUp() {
    root = File(temp.root, "drafts")
    store = restart()
  }

  private fun restart() = DraftStore(root, cipher) { time }

  private fun file(path: String) = File(root, "$id/$path")

  private fun addPhoto(request: String, field: String = "idPhoto", text: String = request): InboxPhoto {
    val source = temp.newFile().apply { writeText(text) }
    return store.inbox.add(id, request, field, source, "jpg").also { assertFalse(source.exists()) }
  }

  @Test fun restoresAfterRestartWithoutLeakingTheKey() {
    store.save("kyc", """{"name":"रवि 😀"}""", 1, 100)
    assertEquals("""{"name":"रवि 😀"}""", restart().load("kyc", 1)!!.values)
    assertFalse(root.walk().any { it.name.contains("kyc") })
    assertNull(store.load("other", 1))
  }

  @Test fun savingAgainReplacesTheDraft() {
    store.save("kyc", "first, and longer", 1, 100)
    store.save("kyc", "second", 1, 100)
    assertEquals("second", store.load("kyc", 1)!!.values)
  }

  @Test fun deletesExpiredDraftsWithTheirPhotos() {
    store.save("kyc", "{}", 1, 100)
    addPhoto("r1")
    time += 99
    assertNotNull(store.load("kyc", 1))
    time += 1
    assertNull(store.load("kyc", 1))
    assertFalse(File(root, id).exists())
  }

  @Test fun deletesDraftsOfAnotherVersion() {
    store.save("kyc", "{}", 1, 100)
    assertNull(store.load("kyc", 2))
    assertFalse(File(root, id).exists())
  }

  @Test fun treatsDamagedAndCutOffDraftsAsMissing() {
    store.save("kyc", "{}", 1, 100)
    val good = file("draft.bin").readBytes()
    for (size in 0 until good.size) {
      file("draft.bin").writeBytes(good.copyOf(size))
      assertNull("cut at $size", store.load("kyc", 1))
    }
    file("draft.bin").writeBytes(ByteArray(200) { 7 })
    assertNull(store.load("kyc", 1))
    assertTrue(store.list().isEmpty())
    store.save("kyc", "new", 1, 100)
    assertEquals("new", store.load("kyc", 1)!!.values)
  }

  @Test fun aFailingKeystoreDoesNotDeleteTheDraft() {
    store.save("kyc", "{}", 1, 100)
    cipher.keyLost = true
    assertNull(store.load("kyc", 1))
    cipher.keyLost = false
    assertNotNull(store.load("kyc", 1))
  }

  @Test fun listsNewestFirstAndDropsExpired() {
    store.save("old", "{}", 1, 5)
    store.save("kyc", "{}", 1, 1000)
    time += 10
    store.save("survey", "{}", 1, 1000)
    addPhoto("r1")
    assertEquals(listOf("survey" to false, "kyc" to true), store.list().map { it.key to it.hasRescuedPhoto })
    assertFalse(File(root, DraftStore.idOf("old")).exists())
  }

  @Test fun photoStaysInTheInboxUntilConfirmed() {
    store.save("kyc", "{}", 1, 100)
    val added = addPhoto("r1", text = "image")
    val found = restart().inbox.read(id).single()
    assertEquals("idPhoto", found.field)
    assertEquals("image", found.file.readText())
    store.inbox.remove(id, listOf("other"))
    assertEquals(1, store.inbox.read(id).size)
    store.inbox.remove(id, listOf("r1"))
    assertTrue(store.inbox.read(id).isEmpty())
    assertTrue(added.file.exists())
  }

  @Test fun addingTheSameRequestTwiceKeepsOnePhoto() {
    addPhoto("r1", text = "half")
    addPhoto("r1", text = "whole")
    assertEquals("whole", store.inbox.read(id).single().file.readText())
  }

  @Test fun skipsDamagedRecordsAndMissingPhotos() {
    addPhoto("good")
    addPhoto("gone").file.delete()
    file("inbox/damaged").writeBytes(byteArrayOf(0, 9, 1))
    file("inbox/r9.tmp").writeBytes(byteArrayOf(1))
    assertEquals(listOf("good"), store.inbox.read(id).map { it.id })
  }

  @Test fun deletesOnlyPhotosOfThisDraft() {
    val mine = addPhoto("r1").file
    val outside = temp.newFile("keep.jpg")
    val sneaky = File(mine.parentFile, "../draft.bin")
    store.save("kyc", "{}", 1, 100)
    store.inbox.deletePhotos(id, listOf(outside.path, sneaky.path, mine.path, ""))
    assertFalse(mine.exists())
    assertTrue(outside.exists())
    assertNotNull(store.load("kyc", 1))
  }

  @Test fun neverExpiresWithAHugeLimit() {
    for (limit in listOf(Long.MAX_VALUE, Long.MAX_VALUE - 5)) {
      store.save("kyc", "{}", 1, limit)
      assertNotNull(store.load("kyc", 1))
    }
  }

  @Test fun throwsAwayAPhotoForAClearedDraft() {
    store.save("kyc", "{}", 1, 100)
    val source = temp.newFile().apply { writeText("image") }
    assertNotNull(store.addPhoto(id, "r1", "idPhoto", source, "jpg"))
    store.clear("kyc")
    val late = temp.newFile().apply { writeText("image") }
    assertNull(store.addPhoto(id, "r2", "idPhoto", late, "jpg"))
    assertFalse(late.exists())
    assertFalse(File(root, id).exists())
  }

  @Test fun deletesPhotosThatLostTheirDraft() {
    addPhoto("r1")
    assertNull(store.load("kyc", 1))
    assertFalse(File(root, id).exists())
  }

  @Test fun clearRemovesEverything() {
    store.save("kyc", "{}", 1, 100)
    store.save("survey", "{}", 1, 100)
    addPhoto("r1")
    store.clear("kyc")
    assertFalse(File(root, id).exists())
    assertNotNull(store.load("survey", 1))
    store.clearAll()
    assertFalse(root.exists())
  }
}
