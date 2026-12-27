package com.campus.charcoal.data.transport.wifi

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

data class WifiFrame(
    val frameType: Int,
    val payload: ByteArray
)

/**
 * Pure-Kotlin length-prefixed binary frame codec for Charcoal Wi-Fi Direct TCP streams.
 * Matches the Bluetooth RFCOMM wire format:
 *   [1 byte frameType][4 bytes big-endian payloadLength][payload bytes]
 *
 * Uses `readFully` so partial TCP segment reads are reassembled reliably without splitting messages.
 */
object WifiFrameCodec {
    const val FRAME_JSON = 0x01
    const val FRAME_IMG_CHUNK = 0x02
    const val MAX_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB hard cap per frame

    @Throws(IOException::class)
    fun writeFrame(out: DataOutputStream, frameType: Int, payload: ByteArray) {
        if (payload.size > MAX_FRAME_BYTES) {
            throw IOException("Frame payload exceeds limit: ${payload.size}")
        }
        out.writeByte(frameType)
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }

    /**
     * Reads one complete frame from [input].
     * Returns `null` on clean EOF; throws [IOException] on invalid length or truncated stream.
     */
    @Throws(IOException::class)
    fun readFrame(input: DataInputStream): WifiFrame? {
        val frameType = try {
            input.readUnsignedByte()
        } catch (_: EOFException) {
            return null
        }
        val length = input.readInt()
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw IOException("Invalid TCP frame length: $length")
        }
        val payload = ByteArray(length)
        input.readFully(payload)
        return WifiFrame(frameType = frameType, payload = payload)
    }
}
