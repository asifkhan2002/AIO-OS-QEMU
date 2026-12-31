package com.example.vnc

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

sealed class VncConnectionState {
    data object Disconnected : VncConnectionState()
    data class Connecting(val host: String, val port: Int, val attempt: Int = 1) : VncConnectionState()
    data class Connected(val width: Int, val height: Int, val serverName: String) : VncConnectionState()
    data class Failed(val message: String) : VncConnectionState()
}

/**
 * Lightweight, real RFB 3.8 (VNC) client strictly targeting local loopback (127.0.0.1).
 * Supports startup retry while QEMU binds VNC, Raw 32-bpp framebuffer updates, DesktopSize
 * pseudo-encoding (-223) for mid-boot resolution changes, pointer/trackpad/wheel events,
 * and X11 key/text events.
 */
class RfbVncClient {
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    @Volatile var fbWidth: Int = 0
        private set
    @Volatile var fbHeight: Int = 0
        private set
    @Volatile private var cursorX: Int = 0
    @Volatile private var cursorY: Int = 0
    private var pixelBuffer: IntArray = IntArray(0)
    private var bitmap: Bitmap? = null

    suspend fun connectAndStream(
        port: Int,
        onState: (VncConnectionState) -> Unit,
        onFrame: (Bitmap) -> Unit
    ) = withContext(Dispatchers.IO) {
        val host = "127.0.0.1"
        val maxWaitMs = 45_000L
        val retryDelayMs = 450L
        val deadline = System.currentTimeMillis() + maxWaitMs
        var attempt = 0
        var connectedSocket: Socket? = null
        var lastError: String? = null

        try {
            while (isActive && connectedSocket == null) {
                attempt++
                onState(VncConnectionState.Connecting(host, port, attempt))
                val candidate = Socket()
                try {
                    candidate.connect(InetSocketAddress(host, port), 1500)
                    candidate.tcpNoDelay = true
                    candidate.soTimeout = 10_000
                    connectedSocket = candidate
                } catch (e: IOException) {
                    lastError = e.message
                    runCatching { candidate.close() }
                    if (System.currentTimeMillis() >= deadline) {
                        throw IOException(
                            "QEMU did not open local VNC port $port within ${maxWaitMs / 1000}s" +
                                if (!lastError.isNullOrBlank()) " ($lastError)" else ""
                        )
                    }
                    delay(retryDelayMs)
                }
            }

            val s = connectedSocket ?: return@withContext
            socket = s
            val inp = DataInputStream(BufferedInputStream(s.getInputStream()))
            val out = DataOutputStream(s.getOutputStream())
            input = inp
            output = out

            // 1. ProtocolVersion handshake
            val versionBytes = ByteArray(12)
            inp.readFully(versionBytes)
            val serverVer = String(versionBytes, Charsets.US_ASCII)
            if (!serverVer.startsWith("RFB ")) {
                throw IllegalStateException("Unexpected VNC banner: $serverVer")
            }
            out.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
            out.flush()

            // 2. Security handshake (None = 1)
            val numTypes = inp.readUnsignedByte()
            if (numTypes == 0) {
                val reasonLen = inp.readInt()
                val reason = ByteArray(reasonLen.coerceIn(0, 1024))
                inp.readFully(reason)
                throw IllegalStateException("VNC rejected connection: ${String(reason)}")
            }
            val secTypes = ByteArray(numTypes)
            inp.readFully(secTypes)
            if (!secTypes.contains(1.toByte())) {
                throw IllegalStateException("VNC server does not allow None auth on loopback.")
            }
            out.writeByte(1)
            out.flush()

            val secResult = inp.readInt()
            if (secResult != 0) {
                throw IllegalStateException("VNC security handshake failed (code=$secResult)")
            }

            // 3. ClientInit (shared = 1)
            out.writeByte(1)
            out.flush()

            // 4. ServerInit
            val initWidth = inp.readUnsignedShort()
            val initHeight = inp.readUnsignedShort()
            val serverPixFmt = ByteArray(16)
            inp.readFully(serverPixFmt)
            val nameLen = inp.readInt().coerceIn(0, 512)
            val nameBytes = ByteArray(nameLen)
            inp.readFully(nameBytes)
            val serverName = String(nameBytes, Charsets.UTF_8)

            // 5. SetPixelFormat: 32bpp, depth 24, little-endian RGBX (R=16, G=8, B=0)
            out.writeByte(0) // msg type SetPixelFormat
            out.write(ByteArray(3))
            out.writeByte(32) // bits-per-pixel
            out.writeByte(24) // depth
            out.writeByte(0) // big-endian = false
            out.writeByte(1) // true-color = true
            out.writeShort(255)
            out.writeShort(255)
            out.writeShort(255)
            out.writeByte(16)
            out.writeByte(8)
            out.writeByte(0)
            out.write(ByteArray(3))
            out.flush()

            // 6. SetEncodings: Raw (0) + DesktopSize pseudo-encoding (-223)
            out.writeByte(2)
            out.writeByte(0)
            out.writeShort(2)
            out.writeInt(ENC_RAW)
            out.writeInt(ENC_DESKTOP_SIZE)
            out.flush()

            resizeFramebuffer(initWidth, initHeight)
            onState(VncConnectionState.Connected(fbWidth, fbHeight, serverName))

            // Initial non-incremental update request
            requestUpdate(out, incremental = false)

            while (isActive && !s.isClosed) {
                val msgType = try {
                    inp.readUnsignedByte()
                } catch (_: SocketTimeoutException) {
                    requestUpdate(out, incremental = true)
                    continue
                }
                when (msgType) {
                    0 -> { // FramebufferUpdate
                        inp.readUnsignedByte() // padding
                        val numRects = inp.readUnsignedShort()
                        var resized = false
                        var updatedPixels = false

                        for (i in 0 until numRects) {
                            val rx = inp.readUnsignedShort()
                            val ry = inp.readUnsignedShort()
                            val rw = inp.readUnsignedShort()
                            val rh = inp.readUnsignedShort()
                            val enc = inp.readInt()

                            if (enc == ENC_DESKTOP_SIZE) {
                                if (rw > 0 && rh > 0 && rw <= 4096 && rh <= 4096) {
                                    resizeFramebuffer(rw, rh)
                                    onState(VncConnectionState.Connected(fbWidth, fbHeight, serverName))
                                    resized = true
                                }
                                continue
                            }

                            if (enc != ENC_RAW || rw <= 0 || rh <= 0) continue

                            val raw = ByteArray(rw * rh * 4)
                            inp.readFully(raw)
                            var src = 0
                            val curW = fbWidth
                            val curH = fbHeight
                            val buf = pixelBuffer
                            for (row in 0 until rh) {
                                val dstY = ry + row
                                if (dstY >= curH) break
                                var dst = dstY * curW + rx
                                for (col in 0 until rw) {
                                    if (rx + col >= curW) {
                                        src += 4
                                        continue
                                    }
                                    val b = raw[src].toInt() and 0xFF
                                    val g = raw[src + 1].toInt() and 0xFF
                                    val r = raw[src + 2].toInt() and 0xFF
                                    buf[dst] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                    src += 4
                                    dst++
                                }
                            }
                            updatedPixels = true
                        }

                        if (updatedPixels) {
                            val currentBmp = bitmap
                            if (currentBmp != null && currentBmp.width == fbWidth && currentBmp.height == fbHeight) {
                                currentBmp.setPixels(pixelBuffer, 0, fbWidth, 0, 0, fbWidth, fbHeight)
                                onFrame(currentBmp)
                            }
                        }
                        requestUpdate(out, incremental = !resized)
                    }
                    2 -> { /* Bell — ignore */ }
                    3 -> { // ServerCutText
                        inp.skipBytes(3)
                        val len = inp.readInt().coerceAtLeast(0)
                        inp.skipBytes(len)
                    }
                }
            }
        } catch (ce: CancellationException) {
            onState(VncConnectionState.Disconnected)
            throw ce
        } catch (t: Throwable) {
            if (isActive) {
                onState(VncConnectionState.Failed(t.message ?: "VNC connection closed"))
            } else {
                onState(VncConnectionState.Disconnected)
            }
        } finally {
            disconnect()
        }
    }

    private fun resizeFramebuffer(newWidth: Int, newHeight: Int) {
        fbWidth = newWidth.coerceAtLeast(1)
        fbHeight = newHeight.coerceAtLeast(1)
        cursorX = cursorX.coerceIn(0, fbWidth - 1)
        cursorY = cursorY.coerceIn(0, fbHeight - 1)
        pixelBuffer = IntArray(fbWidth * fbHeight)
        bitmap = Bitmap.createBitmap(fbWidth, fbHeight, Bitmap.Config.ARGB_8888)
    }

    private fun requestUpdate(out: DataOutputStream, incremental: Boolean) {
        synchronized(out) {
            out.writeByte(3)
            out.writeByte(if (incremental) 1 else 0)
            out.writeShort(0)
            out.writeShort(0)
            out.writeShort(fbWidth)
            out.writeShort(fbHeight)
            out.flush()
        }
    }

    fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) {
        val out = output ?: return
        val maxX = (fbWidth - 1).coerceAtLeast(0)
        val maxY = (fbHeight - 1).coerceAtLeast(0)
        val cx = x.coerceIn(0, maxX)
        val cy = y.coerceIn(0, maxY)
        cursorX = cx
        cursorY = cy
        runCatching {
            synchronized(out) {
                out.writeByte(5)
                out.writeByte(buttonMask and 0xFF)
                out.writeShort(cx)
                out.writeShort(cy)
                out.flush()
            }
        }
    }

    fun movePointerRelative(dx: Int, dy: Int) {
        sendPointerEvent(cursorX + dx, cursorY + dy, 0)
    }

    fun clickLeftAt(x: Int = cursorX, y: Int = cursorY) {
        sendPointerEvent(x, y, 0x01)
        sendPointerEvent(x, y, 0x00)
    }

    fun clickRightAt(x: Int = cursorX, y: Int = cursorY) {
        sendPointerEvent(x, y, 0x04)
        sendPointerEvent(x, y, 0x00)
    }

    fun scrollWheel(up: Boolean) {
        val mask = if (up) 0x08 else 0x10
        sendPointerEvent(cursorX, cursorY, mask)
        sendPointerEvent(cursorX, cursorY, 0x00)
    }

    fun sendKeyEvent(keysym: Int, down: Boolean) {
        val out = output ?: return
        runCatching {
            synchronized(out) {
                out.writeByte(4)
                out.writeByte(if (down) 1 else 0)
                out.writeShort(0)
                out.writeInt(keysym)
                out.flush()
            }
        }
    }

    fun sendKeyCombo(vararg keysyms: Int) {
        keysyms.forEach { sendKeyEvent(it, true) }
        keysyms.reversed().forEach { sendKeyEvent(it, false) }
    }

    fun sendUnicodeChar(codePoint: Int) {
        val keysym = when (codePoint) {
            '\n'.code, '\r'.code -> RETURN
            '\t'.code -> TAB
            '\b'.code, 0x7F -> BACKSPACE
            in 0x20..0xFF -> codePoint
            else -> if (codePoint > 0xFF) (0x01000000 or codePoint) else return
        }
        sendKeyCombo(keysym)
    }

    fun disconnect() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    companion object X11Keysym {
        private const val ENC_RAW = 0
        private const val ENC_DESKTOP_SIZE = -223

        const val CTRL_L = 0xFFE3
        const val ALT_L = 0xFFE9
        const val SUPER_L = 0xFFEB
        const val SHIFT_L = 0xFFE1
        const val ESC = 0xFF1B
        const val TAB = 0xFF09
        const val RETURN = 0xFF0D
        const val BACKSPACE = 0xFF08
        const val DELETE = 0xFFFF
        const val F1 = 0xFFBE
        const val F2 = 0xFFBF
        const val F3 = 0xFFC0
        const val F4 = 0xFFC1
        const val F5 = 0xFFC2
        const val F6 = 0xFFC3
        const val F7 = 0xFFC4
        const val F8 = 0xFFC5
        const val F9 = 0xFFC6
        const val F10 = 0xFFC7
        const val F11 = 0xFFC8
        const val F12 = 0xFFC9
        const val UP = 0xFF52
        const val DOWN = 0xFF54
        const val LEFT = 0xFF51
        const val RIGHT = 0xFF53
    }
}
