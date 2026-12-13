package id.androp.probe.airdrop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class ResponderHttpTest {

    private fun streamOf(bytes: ByteArray) = ByteArrayInputStream(bytes)

    private fun ByteArrayInputStream.readRemaining(): ByteArray =
        readBytes()

    @Test
    fun discardExactCountsBytesNotChars() {
        // Multibyte UTF-8 plus raw binary bytes: byte length differs
        // from the decoded char length, which is exactly the old bug.
        val bodyText = "héllo—🌍"
        val body = bodyText.toByteArray(StandardCharsets.UTF_8) +
            byteArrayOf(0x00, 0x01, 0x02, 0xFE.toByte(), 0xFF.toByte())
        val trailing = "NEXT".toByteArray(StandardCharsets.UTF_8)
        assertTrue(body.size > bodyText.length)

        val input = streamOf(body + trailing)
        assertTrue(ResponderHttp.discardExact(input, body.size.toLong()))
        assertEquals("NEXT", String(input.readRemaining(), StandardCharsets.UTF_8))
    }

    @Test
    fun discardExactReturnsFalseOnTruncatedBody() {
        val input = streamOf(byteArrayOf(1, 2, 3))
        assertFalse(ResponderHttp.discardExact(input, 5))
        assertEquals(0, input.available())
    }

    @Test
    fun discardExactZeroIsNoOp() {
        val input = streamOf("AB".toByteArray(StandardCharsets.UTF_8))
        assertTrue(ResponderHttp.discardExact(input, 0))
        assertEquals("AB", String(input.readRemaining(), StandardCharsets.UTF_8))
    }

    @Test
    fun chunkedDecodingConsumesDataExtensionsAndTrailers() {
        val wire = (
            "5\r\nhello\r\n" +
                "6;foo=bar\r\n world\r\n" +
                "0\r\n" +
                "X-Trailer: value\r\n" +
                "\r\n" +
                "NEXT"
            ).toByteArray(StandardCharsets.UTF_8)
        val input = streamOf(wire)
        assertTrue(ResponderHttp.discardChunked(input))
        assertEquals("NEXT", String(input.readRemaining(), StandardCharsets.UTF_8))
    }

    @Test
    fun chunkedDecodingHandlesBinaryChunkData() {
        val chunkData = byteArrayOf(0x00, 0xFF.toByte(), 0x0A, 0x0D, 0x41)
        val wire = chunkData.size.toString(16).toByteArray(StandardCharsets.UTF_8) +
            "\r\n".toByteArray(StandardCharsets.UTF_8) +
            chunkData +
            "\r\n0\r\n\r\n".toByteArray(StandardCharsets.UTF_8) +
            "NEXT".toByteArray(StandardCharsets.UTF_8)
        val input = streamOf(wire)
        assertTrue(ResponderHttp.discardChunked(input))
        assertEquals("NEXT", String(input.readRemaining(), StandardCharsets.UTF_8))
    }

    @Test
    fun chunkedDecodingReturnsFalseOnTruncationAndBadSize() {
        assertFalse(
            ResponderHttp.discardChunked(
                streamOf("5\r\nhel".toByteArray(StandardCharsets.UTF_8)),
            ),
        )
        assertFalse(
            ResponderHttp.discardChunked(
                streamOf("ZZ\r\nhello\r\n".toByteArray(StandardCharsets.UTF_8)),
            ),
        )
    }

    @Test
    fun parseChunkSizeIgnoresExtensions() {
        assertEquals(10L, ResponderHttp.parseChunkSize("a"))
        assertEquals(10L, ResponderHttp.parseChunkSize("A;foo=bar"))
        assertEquals(0L, ResponderHttp.parseChunkSize("0"))
        assertEquals(null, ResponderHttp.parseChunkSize(""))
        assertEquals(null, ResponderHttp.parseChunkSize("ZZ"))
    }

    @Test
    fun parseHeadersHandlesCaseAndChunked() {
        val headers = ResponderHttp.parseHeaders(
            listOf(
                "Content-Length: 1234",
                "transfer-encoding: GZip, Chunked",
                "Expect: 100-continue",
                "X-Ignored: yes",
                "MalformedLineWithoutColon",
            ),
        )
        assertEquals(1234L, headers.contentLength)
        assertTrue(headers.chunked)
        assertTrue(headers.expectContinue)
    }

    @Test
    fun consumeBodyPrefersChunkedOverContentLength() {
        val chunkedWire = "3\r\nabc\r\n0\r\n\r\n".toByteArray(StandardCharsets.UTF_8)
        val trailing = "NEXT".toByteArray(StandardCharsets.UTF_8)
        val headers = ResponderHttp.Headers(contentLength = 999, chunked = true)
        val input = streamOf(chunkedWire + trailing)
        assertTrue(ResponderHttp.consumeBody(input, headers))
        assertEquals("NEXT", String(input.readRemaining(), StandardCharsets.UTF_8))
    }

    @Test
    fun consumeBodyUsesExactByteCountForContentLength() {
        val body = "héllo".toByteArray(StandardCharsets.UTF_8)
        val trailing = "NEXT".toByteArray(StandardCharsets.UTF_8)
        val headers = ResponderHttp.Headers(contentLength = body.size.toLong())
        val input = streamOf(body + trailing)
        assertTrue(ResponderHttp.consumeBody(input, headers))
        assertEquals("NEXT", String(input.readRemaining(), StandardCharsets.UTF_8))
    }

    @Test
    fun readLineStripsCrLfAndHandlesEof() {
        val input = streamOf("one\r\ntwo\nthree".toByteArray(StandardCharsets.UTF_8))
        assertEquals("one", ResponderHttp.readLine(input))
        assertEquals("two", ResponderHttp.readLine(input))
        assertEquals("three", ResponderHttp.readLine(input))
        assertEquals(null, ResponderHttp.readLine(input))
    }

    @Test
    fun headersThenBodyOnSameStreamAccountsBufferedBytes() {
        // Mirrors production: header lines and body share one stream,
        // so discarding Content-Length bytes leaves exactly the bytes
        // that follow the body.
        val body = byteArrayOf(0x00, 0x61, 0xC3.toByte(), 0xA9.toByte(), 0xFF.toByte())
        val wire = "POST /Ask HTTP/1.1\r\nContent-Length: ${body.size}\r\n\r\n"
            .toByteArray(StandardCharsets.UTF_8) + body + "NEXT"
            .toByteArray(StandardCharsets.UTF_8)
        val input = streamOf(wire)
        assertEquals("POST /Ask HTTP/1.1", ResponderHttp.readLine(input))
        val lines = mutableListOf<String>()
        while (true) {
            val line = ResponderHttp.readLine(input) ?: break
            if (line.isEmpty()) break
            lines += line
        }
        val headers = ResponderHttp.parseHeaders(lines)
        assertTrue(ResponderHttp.consumeBody(input, headers))
        assertEquals("NEXT", String(input.readRemaining(), StandardCharsets.UTF_8))
    }
}
