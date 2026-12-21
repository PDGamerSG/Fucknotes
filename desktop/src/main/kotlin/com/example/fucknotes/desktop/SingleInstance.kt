package com.example.fucknotes.desktop

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlin.concurrent.thread

/**
 * One app for one library: two that write the same files would undo each other's work. A second
 * start hands its files to the first and ends.
 */
internal class SingleInstance private constructor(private val lock: FileLock, private val server: ServerSocket) : AutoCloseable {
    @Volatile var onOpen: ((List<Path>) -> Unit)? = null
        set(value) {
            field = value
            if (value != null) synchronized(waiting) { waiting.toList().also { waiting.clear() } }.forEach(value)
        }
    private val waiting = ArrayList<List<Path>>()

    private fun arrived(files: List<Path>) {
        val open = onOpen
        if (open != null) open(files) else synchronized(waiting) { waiting += files }
    }

    override fun close() {
        runCatching { server.close() }
        runCatching { lock.release(); lock.channel().close() }
    }

    companion object {
        /** Null when another app has the library; [files] have then been given to it. */
        fun claim(root: Path, files: List<Path>): SingleInstance? {
            Files.createDirectories(root)
            val address = root.resolve("instance")
            val channel = FileChannel.open(root.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
            if (lock == null) {
                channel.close()
                hand(address, files)
                return null
            }
            val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
            // Any program can reach the port. Only one that can read this folder knows the word.
            val word = UUID.randomUUID().toString()
            writeAtomically(address, "${server.localPort}\n$word")
            val instance = SingleInstance(lock, server)
            thread(isDaemon = true, name = "instance") {
                while (!server.isClosed) runCatching {
                    server.accept().use { socket ->
                        socket.soTimeout = 2_000
                        val input = DataInputStream(socket.getInputStream())
                        if (input.readUTF() == word) {
                            val count = input.readInt().coerceIn(0, 200)
                            instance.arrived(List(count) { Path.of(input.readUTF()) })
                        }
                    }
                }
            }
            return instance
        }

        private fun hand(address: Path, files: List<Path>) = runCatching {
            val (port, word) = Files.readString(address).lines()
            Socket(InetAddress.getLoopbackAddress(), port.toInt()).use { socket ->
                DataOutputStream(socket.getOutputStream()).run {
                    writeUTF(word)
                    writeInt(files.size)
                    files.forEach { writeUTF(it.toAbsolutePath().toString()) }
                    flush()
                }
            }
        }
    }
}
