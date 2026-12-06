package com.example.arkmobile.importing

import java.io.Closeable

/**
 * JNI entry points for renameat2(RENAME_NOREPLACE), directory flock, and the
 * categorization xattr. A missing library disables categorization. It does not
 * change marker inspection's own load of libark_rename.
 */
internal object NativeRename {
    private val gate = Any()

    @Volatile private var loaded = false
    @Volatile private var unavailable = false

    fun available(): Boolean {
        if (loaded) return true
        if (unavailable) return false
        synchronized(gate) {
            if (loaded) return true
            if (unavailable) return false
            try {
                System.loadLibrary("ark_rename")
                loaded = true
                return true
            } catch (_: UnsatisfiedLinkError) {
                unavailable = true
                return false
            }
        }
    }

    fun openDirectory(path: String): Int = nativeOpenDir(path)

    fun close(fd: Int) = nativeClose(fd)

    fun fsync(fd: Int): Int = nativeFsync(fd)

    fun flock(fd: Int, mode: Int): Int = nativeFlock(fd, mode)

    fun createNew(dirfd: Int, name: String): Int = nativeCreateNew(dirfd, name)

    fun openRead(dirfd: Int, name: String): Int = nativeOpenRead(dirfd, name)

    fun write(fd: Int, data: ByteArray, offset: Int, length: Int): Int = nativeWrite(fd, data, offset, length)

    fun read(fd: Int, data: ByteArray): Int = nativeRead(fd, data)

    fun fstat(fd: Int): LongArray? = nativeFstat(fd)

    fun fstatAt(dirfd: Int, name: String): LongArray? = nativeFstatAt(dirfd, name)

    fun setXattr(fd: Int, value: String): Int = nativeSetXattr(fd, value)

    fun getXattr(fd: Int, out: Array<String?>): Int = nativeGetXattr(fd, out)

    fun renameNoReplace(fromDir: Int, fromName: String, toDir: Int, toName: String): Int =
        nativeRenameNoReplace(fromDir, fromName, toDir, toName)

    fun unlinkAt(dirfd: Int, name: String): Int = nativeUnlinkAt(dirfd, name)

    private external fun nativeOpenDir(path: String): Int
    private external fun nativeClose(fd: Int)
    private external fun nativeFsync(fd: Int): Int
    private external fun nativeFlock(fd: Int, mode: Int): Int
    private external fun nativeCreateNew(dirfd: Int, name: String): Int
    private external fun nativeOpenRead(dirfd: Int, name: String): Int
    private external fun nativeWrite(fd: Int, data: ByteArray, offset: Int, length: Int): Int
    private external fun nativeRead(fd: Int, data: ByteArray): Int
    private external fun nativeFstat(fd: Int): LongArray?
    private external fun nativeFstatAt(dirfd: Int, name: String): LongArray?
    private external fun nativeSetXattr(fd: Int, value: String): Int
    private external fun nativeGetXattr(fd: Int, out: Array<String?>): Int
    private external fun nativeRenameNoReplace(fromDir: Int, fromName: String, toDir: Int, toName: String): Int
    private external fun nativeUnlinkAt(dirfd: Int, name: String): Int
}

internal data class VolumeIdentity(
    val device: Long,
    val inode: Long,
    val size: Long,
    val ctimeSec: Long,
    val ctimeNsec: Long,
    val regular: Boolean,
)

internal class VolumeOpen(val code: Int, val file: VolumeFile?)

internal interface VolumeFile : Closeable {
    fun writeFully(bytes: ByteArray): Int
    fun read(buffer: ByteArray): Int
    fun fsync(): Int
    fun setDocumentId(id: String): Int
    fun documentId(): String?
    val documentIdErrno: Int get() = 0
    fun identity(): VolumeIdentity
    val identityErrno: Int get() = 0
}

internal interface VolumeDir : Closeable {
    fun createNew(name: String): VolumeOpen
    fun openRead(name: String): VolumeOpen
    fun identityAt(name: String): VolumeIdentity?
    fun renameNoReplace(fromName: String, destination: VolumeDir, toName: String): Int
    fun unlinkIfIdentity(name: String, identity: VolumeIdentity): Int
    fun fsync(): Int
    fun tryLock(): Int
    fun unlock(): Int
}

internal interface CategoryVolume {
    fun publicationEnabled(library: java.io.File): Boolean
    fun openDir(absolutePath: String): VolumeDir?
    val openErrno: Int get() = 0
}

/**
 * Linux volume. Publication stays off for the process when the probe cannot
 * prove EEXIST, xattr survival, exclusive flock, and a native ctime change.
 */
internal object LinuxCategoryVolume : CategoryVolume {
    private val gate = Any()
    private var decided = false
    private var enabled = false
    private var openFailure = 0

    override val openErrno: Int get() = openFailure

    override fun publicationEnabled(library: java.io.File): Boolean {
        synchronized(gate) {
            if (decided) return enabled
            decided = true
            if (!NativeRename.available()) {
                enabled = false
                ImportCategorization.log("Categorization disabled: native library unavailable")
                return false
            }
            enabled = try {
                enablePublication(this, library)
            } catch (error: Exception) {
                ImportCategorization.probeDetail = "exception ${error.javaClass.simpleName}"
                false
            }
            ImportCategorization.log(
                if (enabled) {
                    "Categorization probe passed"
                } else {
                    "Categorization disabled: volume probe failed: ${ImportCategorization.probeDetail}"
                },
            )
            return enabled
        }
    }

    override fun openDir(absolutePath: String): VolumeDir? {
        val fd = NativeRename.openDirectory(absolutePath)
        if (fd < 0) {
            openFailure = -fd
            return null
        }
        openFailure = 0
        return LinuxDir(fd)
    }

    private class LinuxDir(private val fd: Int) : VolumeDir {
        private var locked = false
        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            if (locked) {
                NativeRename.flock(fd, 0)
                locked = false
            }
            NativeRename.close(fd)
        }

        override fun createNew(name: String): VolumeOpen {
            val opened = NativeRename.createNew(fd, name)
            if (opened < 0) return VolumeOpen(-opened, null)
            return VolumeOpen(0, LinuxFile(opened))
        }

        override fun openRead(name: String): VolumeOpen {
            val opened = NativeRename.openRead(fd, name)
            if (opened < 0) return VolumeOpen(-opened, null)
            return VolumeOpen(0, LinuxFile(opened))
        }

        override fun identityAt(name: String): VolumeIdentity? = identityOf(NativeRename.fstatAt(fd, name))

        override fun renameNoReplace(fromName: String, destination: VolumeDir, toName: String): Int {
            val target = destination as? LinuxDir ?: return ERR_INVAL
            val code = NativeRename.renameNoReplace(fd, fromName, target.fd, toName)
            return if (code < 0) -code else code
        }

        override fun unlinkIfIdentity(name: String, identity: VolumeIdentity): Int {
            val current = identityAt(name) ?: return ERR_NOENT
            if (current.device != identity.device || current.inode != identity.inode || !current.regular) {
                return ERR_PERM
            }
            val code = NativeRename.unlinkAt(fd, name)
            return if (code < 0) -code else code
        }

        override fun fsync(): Int = errnoOf(NativeRename.fsync(fd))

        override fun tryLock(): Int {
            val code = errnoOf(NativeRename.flock(fd, 2))
            if (code == 0) locked = true
            return code
        }

        override fun unlock(): Int {
            val code = errnoOf(NativeRename.flock(fd, 0))
            if (code == 0) locked = false
            return code
        }
    }

    private class LinuxFile(private val fd: Int) : VolumeFile {
        private var closed = false
        private var xattrErrno = 0
        private var statErrno = 0

        override val documentIdErrno: Int get() = xattrErrno
        override val identityErrno: Int get() = statErrno

        override fun close() {
            if (closed) return
            closed = true
            NativeRename.close(fd)
        }

        override fun writeFully(bytes: ByteArray): Int {
            var offset = 0
            while (offset < bytes.size) {
                val wrote = NativeRename.write(fd, bytes, offset, bytes.size - offset)
                if (wrote < 0) return -wrote
                if (wrote == 0) return ERR_IO
                offset += wrote
            }
            return 0
        }

        override fun read(buffer: ByteArray): Int = NativeRename.read(fd, buffer)

        override fun fsync(): Int = errnoOf(NativeRename.fsync(fd))

        override fun setDocumentId(id: String): Int = errnoOf(NativeRename.setXattr(fd, id))

        override fun documentId(): String? {
            val out = arrayOfNulls<String>(1)
            val code = NativeRename.getXattr(fd, out)
            xattrErrno = errnoOf(code)
            if (code != 0) return null
            return out[0]
        }

        override fun identity(): VolumeIdentity {
            val values = NativeRename.fstat(fd)
            val parsed = identityOf(values)
            statErrno = if (parsed != null || values == null || values.isEmpty()) 0 else values[0].toInt()
            return parsed ?: VolumeIdentity(0, 0, 0, 0, 0, false)
        }
    }
}

private fun errnoOf(code: Int): Int = if (code < 0) -code else code

private fun identityOf(values: LongArray?): VolumeIdentity? {
    if (values == null || values.size < 7 || values[0] != 0L) return null
    return VolumeIdentity(
        device = values[1],
        inode = values[2],
        size = values[3],
        ctimeSec = values[4],
        ctimeNsec = values[5],
        regular = values[6] == 1L,
    )
}
