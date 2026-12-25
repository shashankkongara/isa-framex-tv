package com.isa.framextv.align

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoDoorTest {
    private val got = ArrayList<ByteArray>()
    private val door = PhotoDoor("s3cret", { "<p>hello" }) { got.add(it); "thanks ${it.size}" }
    private val port = door.open(InetAddress.getByName("127.0.0.1"))!!

    @After
    fun close() = door.close()

    private fun link(path: String) = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection

    @Test
    fun thePhoneGetsThePageAndSendsAPhoto() {
        assertEquals("<p>hello", link("/s3cret").inputStream.readBytes().decodeToString())
        val photo = ByteArray(3_000_000) { (it * 7).toByte() }
        val c = link("/s3cret/photo").apply { requestMethod = "POST"; doOutput = true; setFixedLengthStreamingMode(photo.size) }
        c.outputStream.use { it.write(photo) }
        assertEquals("thanks 3000000", c.inputStream.readBytes().decodeToString())
        assertTrue(got.single().contentEquals(photo))
    }

    @Test
    fun withoutTheSecretThereIsNothing() {
        for (path in listOf("/", "/other", "/s3cre", "/s3cret2/photo")) assertEquals(404, link(path).responseCode)
        val c = link("/other/photo").apply { requestMethod = "POST"; doOutput = true }
        c.outputStream.use { it.write(1) }
        assertEquals(404, c.responseCode)
        assertTrue(got.isEmpty())
    }

    @Test
    fun aHugePhotoIsRefusedBeforeItIsRead() = Socket("127.0.0.1", port).use {
        it.soTimeout = 3000
        it.getOutputStream().write("POST /s3cret/photo HTTP/1.1\r\nContent-Length: 99999999999\r\n\r\n".toByteArray())
        assertTrue(it.getInputStream().bufferedReader().readLine().contains("413"))
    }

    @Test
    fun aClosedDoorStaysClosed() {
        door.close()
        assertTrue(runCatching { link("/s3cret").responseCode }.isFailure)
    }
}
