package com.example.arkmobile.importing

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes

internal object FsErrno {
    const val OK = 0
    const val EPERM = 1
    const val ENOENT = 2
    const val EIO = 5
    const val EBADF = 9
    const val EACCES = 13
    const val ENOTDIR = 20
    const val EINVAL = 22
    const val ENAMETOOLONG = 36
    const val ELOOP = 40
}

internal enum class NodeKind {
    NONE,
    REG,
    DIR,
    LNK,
    OTHER,
}

internal data class FsStat(
    val errno: Int,
    val kind: NodeKind,
    val dev: Long,
    val ino: Long,
) {
    val id: Pair<Long, Long> get() = dev to ino
}

internal class DirHandle(val token: Any)

internal data class OpenDir(val errno: Int, val dir: DirHandle?)

internal data class LinkText(val errno: Int, val text: String?)

internal data class NameList(val errno: Int, val names: List<ByteArray>?)

internal data class ByteRead(val errno: Int, val bytes: ByteArray?)

/**
 * Directory-fd operations. Production calls are fstatat/openat/readlinkat.
 * The host implementation exists so JVM tests can run the same walk; it is
 * not used when the process is Android and the native library failed to load.
 */
internal interface MarkerFs {
    fun openRoot(rootKey: String): OpenDir
    fun openAbsolute(path: String): OpenDir
    fun close(dir: DirHandle)
    fun fstat(dir: DirHandle): FsStat
    fun fstatat(dir: DirHandle, name: String, follow: Boolean): FsStat
    fun openDirectory(dir: DirHandle, name: String): OpenDir
    fun openParent(dir: DirHandle): OpenDir
    fun duplicate(dir: DirHandle): OpenDir
    fun readlinkat(dir: DirHandle, name: String): LinkText
    fun fstatat(dir: DirHandle, name: ByteArray, follow: Boolean): FsStat
    fun openDirectory(dir: DirHandle, name: ByteArray): OpenDir
    fun list(dir: DirHandle, dev: Long, ino: Long): NameList
    fun openRegular(dir: DirHandle, name: ByteArray): OpenDir
    fun read(dir: DirHandle, max: Int): ByteRead
}

internal class FsSession(private val fs: MarkerFs) : AutoCloseable {
    private val opened = ArrayList<DirHandle>()
    var failure: MarkerDirectoryGuard.Inspection? = null

    fun openRoot(rootKey: String): OpenDir = track(fs.openRoot(rootKey))

    fun openAbsolute(path: String): OpenDir = track(fs.openAbsolute(path))

    fun openDirectory(dir: DirHandle, name: String): OpenDir = track(fs.openDirectory(dir, name))

    fun openParent(dir: DirHandle): OpenDir = track(fs.openParent(dir))

    fun duplicate(dir: DirHandle): OpenDir = track(fs.duplicate(dir))

    fun fstat(dir: DirHandle): FsStat = fs.fstat(dir)

    fun fstatat(dir: DirHandle, name: String, follow: Boolean): FsStat = fs.fstatat(dir, name, follow)

    fun readlinkat(dir: DirHandle, name: String): LinkText = fs.readlinkat(dir, name)

    fun fstatat(dir: DirHandle, name: ByteArray, follow: Boolean): FsStat = fs.fstatat(dir, name, follow)

    fun openDirectory(dir: DirHandle, name: ByteArray): OpenDir = track(fs.openDirectory(dir, name))

    fun list(dir: DirHandle, dev: Long, ino: Long): NameList = fs.list(dir, dev, ino)

    fun openRegular(dir: DirHandle, name: ByteArray): OpenDir = track(fs.openRegular(dir, name))

    fun read(dir: DirHandle, max: Int): ByteRead = fs.read(dir, max)

    override fun close() {
        for (dir in opened.asReversed()) fs.close(dir)
        opened.clear()
    }

    private fun track(openedDir: OpenDir): OpenDir {
        openedDir.dir?.let { opened += it }
        return openedDir
    }
}

internal object NativeMarkerFs : MarkerFs {
    @Volatile private var loaded = false
    @Volatile private var failed = false

    fun load(): Boolean {
        if (loaded) return true
        if (failed) return false
        synchronized(this) {
            if (loaded) return true
            if (failed) return false
            return try {
                System.loadLibrary("ark_rename")
                loaded = true
                true
            } catch (e: UnsatisfiedLinkError) {
                failed = true
                false
            }
        }
    }

    override fun openRoot(rootKey: String): OpenDir {
        if (rootKey != "/") return OpenDir(FsErrno.EINVAL, null)
        return openResult(nativeOpenRoot())
    }

    override fun openAbsolute(path: String): OpenDir {
        if (path.isEmpty() || path[0] != '/' || path.indexOf('\u0000') >= 0) {
            return OpenDir(FsErrno.EINVAL, null)
        }
        return openResult(nativeOpenAbsolute(path))
    }

    override fun close(dir: DirHandle) {
        nativeClose(dir.token as Int)
    }

    override fun fstat(dir: DirHandle): FsStat = readStat(nativeFstat(dir.token as Int))

    override fun fstatat(dir: DirHandle, name: String, follow: Boolean): FsStat =
        readStat(nativeFstatat(dir.token as Int, name, follow))

    override fun openDirectory(dir: DirHandle, name: String): OpenDir =
        openResult(nativeOpenDir(dir.token as Int, name))

    override fun openParent(dir: DirHandle): OpenDir = openResult(nativeOpenDir(dir.token as Int, ".."))

    override fun duplicate(dir: DirHandle): OpenDir = openResult(nativeDup(dir.token as Int))

    override fun readlinkat(dir: DirHandle, name: String): LinkText {
        val errnoOut = IntArray(1)
        val bytes = nativeReadlink(dir.token as Int, name, errnoOut) ?: return LinkText(FsErrno.EIO, null)
        if (errnoOut[0] != FsErrno.OK) return LinkText(errnoOut[0], null)
        return try {
            val text = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
            LinkText(FsErrno.OK, text)
        } catch (e: CharacterCodingException) {
            LinkText(FsErrno.EINVAL, null)
        }
    }

    private fun openResult(result: Int): OpenDir {
        if (result >= 0) return OpenDir(FsErrno.OK, DirHandle(result))
        val errno = if (result == Int.MIN_VALUE) FsErrno.EIO else -result
        return OpenDir(if (errno == 0) FsErrno.EIO else errno, null)
    }

    private fun readStat(values: LongArray?): FsStat {
        if (values == null || values.size < 4) return FsStat(FsErrno.EIO, NodeKind.NONE, 0, 0)
        val kind = when (values[1].toInt()) {
            1 -> NodeKind.REG
            2 -> NodeKind.DIR
            3 -> NodeKind.LNK
            4 -> NodeKind.OTHER
            else -> NodeKind.NONE
        }
        return FsStat(values[0].toInt(), kind, values[2], values[3])
    }

    private external fun nativeOpenRoot(): Int
    private external fun nativeOpenAbsolute(path: String): Int
    private external fun nativeOpenDir(dirfd: Int, name: String): Int
    private external fun nativeDup(dirfd: Int): Int
    private external fun nativeClose(fd: Int)
    private external fun nativeFstat(dirfd: Int): LongArray
    private external fun nativeFstatat(dirfd: Int, name: String, follow: Boolean): LongArray
    override fun fstatat(dir: DirHandle, name: ByteArray, follow: Boolean): FsStat =
        readStat(nativeFstatatBytes(dir.token as Int, name, follow))

    override fun openDirectory(dir: DirHandle, name: ByteArray): OpenDir =
        openResult(nativeOpenDirBytes(dir.token as Int, name))

    override fun list(dir: DirHandle, dev: Long, ino: Long): NameList {
        val errnoOut = IntArray(1)
        val names = nativeGetdents(dir.token as Int, dev, ino, errnoOut)
            ?: return NameList(if (errnoOut[0] == FsErrno.OK) FsErrno.EIO else errnoOut[0], null)
        if (errnoOut[0] != FsErrno.OK) return NameList(errnoOut[0], null)
        return NameList(FsErrno.OK, names.toList())
    }

    override fun openRegular(dir: DirHandle, name: ByteArray): OpenDir =
        openResult(nativeOpenRegular(dir.token as Int, name))

    override fun read(dir: DirHandle, max: Int): ByteRead {
        val errnoOut = IntArray(1)
        val bytes = nativeRead(dir.token as Int, max, errnoOut)
            ?: return ByteRead(if (errnoOut[0] == FsErrno.OK) FsErrno.EIO else errnoOut[0], null)
        if (errnoOut[0] != FsErrno.OK) return ByteRead(errnoOut[0], null)
        return ByteRead(FsErrno.OK, bytes)
    }

    private external fun nativeReadlink(dirfd: Int, name: String, errnoOut: IntArray): ByteArray?
    private external fun nativeFstatatBytes(dirfd: Int, name: ByteArray, follow: Boolean): LongArray?
    private external fun nativeOpenDirBytes(dirfd: Int, name: ByteArray): Int
    private external fun nativeOpenRegular(dirfd: Int, name: ByteArray): Int
    private external fun nativeRead(fd: Int, max: Int, errnoOut: IntArray): ByteArray?
    private external fun nativeGetdents(dirfd: Int, dev: Long, ino: Long, errnoOut: IntArray): Array<ByteArray>?
}

internal class HostMarkerFs : MarkerFs {
    private val ids = HashMap<String, Long>()
    private var nextId = 1L

    override fun openRoot(rootKey: String): OpenDir {
        val path = try {
            Paths.get(rootKey)
        } catch (e: java.nio.file.InvalidPathException) {
            return OpenDir(FsErrno.EINVAL, null)
        }
        val stat = statPath(path, follow = false)
        if (stat.errno != FsErrno.OK || stat.kind != NodeKind.DIR) {
            return OpenDir(if (stat.errno == FsErrno.OK) FsErrno.ENOTDIR else stat.errno, null)
        }
        return OpenDir(FsErrno.OK, DirHandle(path))
    }

    override fun openAbsolute(path: String): OpenDir {
        if (path.isEmpty() || path[0] != '/' || path.indexOf('\u0000') >= 0) {
            return OpenDir(FsErrno.EINVAL, null)
        }
        val parsed = try {
            Paths.get(path)
        } catch (e: java.nio.file.InvalidPathException) {
            return OpenDir(FsErrno.EINVAL, null)
        }
        val stat = statPath(parsed, follow = false)
        if (stat.errno != FsErrno.OK) return OpenDir(stat.errno, null)
        if (stat.kind == NodeKind.LNK) return OpenDir(FsErrno.ELOOP, null)
        if (stat.kind != NodeKind.DIR) return OpenDir(FsErrno.ENOTDIR, null)
        return OpenDir(FsErrno.OK, DirHandle(parsed.toAbsolutePath().normalize()))
    }

    override fun close(dir: DirHandle) {
        (dir.token as? HostRead)?.input?.close()
    }

    override fun fstat(dir: DirHandle): FsStat = when (val token = dir.token) {
        is Path -> statPath(token, follow = false)
        is HostRead -> statPath(token.path, follow = false)
        else -> FsStat(FsErrno.EBADF, NodeKind.NONE, 0, 0)
    }

    override fun fstatat(dir: DirHandle, name: String, follow: Boolean): FsStat {
        if (name.isEmpty() || name.contains('/') || name.contains('\\')) {
            return FsStat(FsErrno.EINVAL, NodeKind.NONE, 0, 0)
        }
        return statPath((dir.token as Path).resolve(name), follow)
    }

    override fun openDirectory(dir: DirHandle, name: String): OpenDir {
        val stat = fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK) return OpenDir(stat.errno, null)
        if (stat.kind != NodeKind.DIR) return OpenDir(FsErrno.ENOTDIR, null)
        val path = (dir.token as Path).resolve(name).toAbsolutePath().normalize()
        val opened = statPath(path, follow = false)
        if (opened.errno != FsErrno.OK || opened.id != stat.id || opened.kind != NodeKind.DIR) {
            return OpenDir(FsErrno.EIO, null)
        }
        return OpenDir(FsErrno.OK, DirHandle(path))
    }

    override fun openParent(dir: DirHandle): OpenDir {
        val path = dir.token as Path
        val parent = path.parent ?: path
        return OpenDir(FsErrno.OK, DirHandle(parent))
    }

    override fun duplicate(dir: DirHandle): OpenDir = OpenDir(FsErrno.OK, DirHandle(dir.token))

    override fun readlinkat(dir: DirHandle, name: String): LinkText {
        val stat = fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK) return LinkText(stat.errno, null)
        if (stat.kind != NodeKind.LNK) return LinkText(FsErrno.EINVAL, null)
        return try {
            val link = Files.readSymbolicLink((dir.token as Path).resolve(name))
            LinkText(FsErrno.OK, link.toString())
        } catch (e: NoSuchFileException) {
            LinkText(FsErrno.ENOENT, null)
        } catch (e: AccessDeniedException) {
            LinkText(FsErrno.EACCES, null)
        } catch (e: IOException) {
            LinkText(FsErrno.EIO, null)
        }
    }

    override fun fstatat(dir: DirHandle, name: ByteArray, follow: Boolean): FsStat {
        val text = decodeUtf8Name(name) ?: return FsStat(FsErrno.EINVAL, NodeKind.NONE, 0, 0)
        return fstatat(dir, text, follow)
    }

    override fun openDirectory(dir: DirHandle, name: ByteArray): OpenDir {
        val text = decodeUtf8Name(name) ?: return OpenDir(FsErrno.EINVAL, null)
        return openDirectory(dir, text)
    }

    override fun list(dir: DirHandle, dev: Long, ino: Long): NameList {
        val before = fstat(dir)
        if (before.errno != FsErrno.OK || before.kind != NodeKind.DIR || before.dev != dev || before.ino != ino) {
            return NameList(FsErrno.EIO, null)
        }
        val path = dir.token as? Path ?: return NameList(FsErrno.EBADF, null)
        return try {
            val names = ArrayList<ByteArray>()
            Files.newDirectoryStream(path).use { stream ->
                for (child in stream) {
                    val name = child.fileName?.toString() ?: return NameList(FsErrno.EIO, null)
                    if (name == "." || name == "..") continue
                    if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains('\u0000')) {
                        return NameList(FsErrno.EIO, null)
                    }
                    val bytes = name.toByteArray(Charsets.UTF_8)
                    if (decodeUtf8Name(bytes) == null) return NameList(FsErrno.EIO, null)
                    names += bytes
                }
            }
            val after = fstat(dir)
            if (after.errno != FsErrno.OK || after.id != before.id || after.kind != NodeKind.DIR) {
                return NameList(FsErrno.EIO, null)
            }
            NameList(FsErrno.OK, names)
        } catch (e: AccessDeniedException) {
            NameList(FsErrno.EACCES, null)
        } catch (e: IOException) {
            NameList(FsErrno.EIO, null)
        }
    }

    override fun openRegular(dir: DirHandle, name: ByteArray): OpenDir {
        val stat = fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK) return OpenDir(stat.errno, null)
        if (stat.kind == NodeKind.LNK) return OpenDir(FsErrno.ELOOP, null)
        if (stat.kind != NodeKind.REG) return OpenDir(FsErrno.ENOTDIR, null)
        val text = decodeUtf8Name(name) ?: return OpenDir(FsErrno.EINVAL, null)
        val path = (dir.token as Path).resolve(text)
        val opened = statPath(path, follow = false)
        if (opened.errno != FsErrno.OK || opened.id != stat.id || opened.kind != NodeKind.REG) {
            return OpenDir(FsErrno.EIO, null)
        }
        return try {
            val input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)
            OpenDir(FsErrno.OK, DirHandle(HostRead(path, input)))
        } catch (e: AccessDeniedException) {
            OpenDir(FsErrno.EACCES, null)
        } catch (e: IOException) {
            OpenDir(FsErrno.EIO, null)
        }
    }

    override fun read(dir: DirHandle, max: Int): ByteRead {
        val host = dir.token as? HostRead ?: return ByteRead(FsErrno.EBADF, null)
        val buffer = ByteArray(max.coerceIn(1, 8192))
        return try {
            val n = host.input.read(buffer)
            if (n < 0) ByteRead(FsErrno.OK, ByteArray(0)) else ByteRead(FsErrno.OK, buffer.copyOf(n))
        } catch (e: AccessDeniedException) {
            ByteRead(FsErrno.EACCES, null)
        } catch (e: IOException) {
            ByteRead(FsErrno.EIO, null)
        }
    }

    private fun statPath(path: Path, follow: Boolean): FsStat {
        return try {
            val nofollow = Files.readAttributes(
                path,
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
            if (!follow || !nofollow.isSymbolicLink) {
                statOf(path.toAbsolutePath().normalize(), nofollow)
            } else {
                val target = path.toRealPath()
                val followed = Files.readAttributes(target, BasicFileAttributes::class.java)
                statOf(target.toAbsolutePath().normalize(), followed)
            }
        } catch (e: NoSuchFileException) {
            FsStat(FsErrno.ENOENT, NodeKind.NONE, 0, 0)
        } catch (e: AccessDeniedException) {
            FsStat(FsErrno.EACCES, NodeKind.NONE, 0, 0)
        } catch (e: FileSystemException) {
            FsStat(FsErrno.EIO, NodeKind.NONE, 0, 0)
        } catch (e: IOException) {
            FsStat(FsErrno.EIO, NodeKind.NONE, 0, 0)
        }
    }

    private fun statOf(identity: Path, attrs: BasicFileAttributes): FsStat {
        val kind = when {
            attrs.isSymbolicLink -> NodeKind.LNK
            attrs.isDirectory -> NodeKind.DIR
            attrs.isRegularFile -> NodeKind.REG
            else -> NodeKind.OTHER
        }
        val ino = ids.getOrPut(identity.toString()) { nextId++ }
        return FsStat(FsErrno.OK, kind, 1L, ino)
    }
}

private class HostRead(val path: Path, val input: java.io.InputStream)

private typealias AccessDeniedException = java.nio.file.AccessDeniedException

/**
 * Strict UTF-8, then a byte-for-byte round trip, then Java modified UTF-8.
 * Supplementary characters are not the same bytes in modified UTF-8, so they
 * are rejected. [String] decoding that inserts U+FFFD is not used.
 */
internal fun decodeUtf8Name(bytes: ByteArray): String? {
    if (bytes.isEmpty()) return null
    val text = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        return null
    }
    if (!text.toByteArray(Charsets.UTF_8).contentEquals(bytes)) return null
    if (!modifiedUtf8(text).contentEquals(bytes)) return null
    if (text == "." || text == ".." || text.contains('/') || text.contains('\\') || text.contains('\u0000')) {
        return null
    }
    return text
}

internal fun modifiedUtf8(text: String): ByteArray {
    val out = ArrayList<Byte>(text.length)
    var index = 0
    while (index < text.length) {
        val code = text[index].code
        when {
            code == 0 -> {
                out += 0xC0.toByte()
                out += 0x80.toByte()
            }
            code < 0x80 -> out += code.toByte()
            code < 0x800 -> {
                out += (0xC0 or (code shr 6)).toByte()
                out += (0x80 or (code and 0x3F)).toByte()
            }
            else -> {
                out += (0xE0 or (code shr 12)).toByte()
                out += (0x80 or ((code shr 6) and 0x3F)).toByte()
                out += (0x80 or (code and 0x3F)).toByte()
            }
        }
        index += 1
    }
    return out.toByteArray()
}
