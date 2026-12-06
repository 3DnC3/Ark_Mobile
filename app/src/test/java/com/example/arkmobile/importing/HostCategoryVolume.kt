package com.example.arkmobile.importing

import java.io.File
import java.io.RandomAccessFile

private const val ERR_LOOP = 40

/**
 * JVM stand-in for the native no-replace volume.
 * A destination that already exists is left untouched. Publication tests use this
 * because unit tests cannot load libark_rename.so. The copy is a stream copy
 * followed by delete, never File.renameTo or Files.move.
 */
internal class HostCategoryVolume : CategoryVolume {
    var failCrossDirectoryRename = false
    var shareLocks = false

    /** When false, extended-attribute reads and writes return EOPNOTSUPP (95). */
    var xattrSupported = true
    var extendedAttributeCalls = 0

    /** When false, writes leave ctime unchanged. */
    var ctimeAdvances = true

    /** When false, renameat2 returns EINVAL (22). */
    var renameSupported = true

    /** When true, a write into a category folder fails and the destination is discarded. */
    var failCategoryWrite = false

    private val nodes = HashMap<String, Node>()
    private val locks = HashMap<String, HostDir>()
    private var nextInode = 1L
    private var decided = false
    private var enabled = false

    override fun publicationEnabled(library: File): Boolean {
        if (decided) return enabled
        decided = true
        enabled = enablePublication(this, library)
        return enabled
    }

    override fun openDir(absolutePath: String): VolumeDir? {
        val directory = File(absolutePath)
        if (!directory.isDirectory) return null
        return HostDir(directory, this)
    }

    private class Node(var inode: Long) {
        val device = 1L
        var ctimeSec = 10L
        var ctimeNsec = 0L
        var documentId: String? = null
        var symlink = false
    }

    /** Replaces the recorded inode without changing the directory entry or its bytes. */
    fun reissueInode(file: File): Long {
        val node = nodeForExisting(file)
        node.inode = nextInode++
        return node.inode
    }

    /**
     * Marks one directory entry as a symlink. The host does not follow it:
     * identity reads are non-regular and openRead fails, matching O_NOFOLLOW.
     */
    fun plantSymlink(file: File) {
        file.parentFile?.mkdirs()
        if (!file.exists()) file.writeBytes(ByteArray(0))
        nodeForExisting(file).symlink = true
    }

    private class HostDir(
        val directory: File,
        val volume: HostCategoryVolume,
    ) : VolumeDir {
        private val key = directory.canonicalPath
        private var locked = false
        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            if (locked) unlock()
        }

        override fun createNew(name: String): VolumeOpen {
            val file = File(directory, name)
            if (file.exists() || !file.createNewFile()) return VolumeOpen(ERR_EXIST, null)
            return VolumeOpen(0, HostFile(file, volume.mint(file), volume))
        }

        override fun openRead(name: String): VolumeOpen {
            val file = File(directory, name)
            val node = volume.nodes[file.canonicalPath] ?: return VolumeOpen(ERR_NOENT, null)
            if (node.symlink) return VolumeOpen(ERR_LOOP, null)
            if (!file.isFile) return VolumeOpen(ERR_NOENT, null)
            return VolumeOpen(0, HostFile(file, node, volume))
        }

        override fun identityAt(name: String): VolumeIdentity? {
            val file = File(directory, name)
            if (!file.exists()) return null
            val node = volume.nodes[file.canonicalPath]
            if (node?.symlink == true) {
                return VolumeIdentity(node.device, node.inode, 0, node.ctimeSec, node.ctimeNsec, false)
            }
            if (!file.isFile) return VolumeIdentity(1, 0, 0, 0, 0, false)
            val resolved = node ?: volume.nodeForExisting(file)
            return VolumeIdentity(resolved.device, resolved.inode, file.length(), resolved.ctimeSec, resolved.ctimeNsec, true)
        }

        override fun renameNoReplace(fromName: String, destination: VolumeDir, toName: String): Int {
            if (!volume.renameSupported) return 22
            val target = destination as? HostDir ?: return ERR_INVAL
            if (volume.failCrossDirectoryRename && target !== this) return ERR_IO
            val source = File(directory, fromName)
            val dest = File(target.directory, toName)
            if (!source.isFile) return ERR_NOENT
            if (dest.exists()) return ERR_EXIST
            val node = volume.nodes[source.canonicalPath] ?: return ERR_NOENT
            if (node.symlink) return ERR_PERM
            source.inputStream().use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            if (!source.delete()) {
                dest.delete()
                return ERR_IO
            }
            volume.nodes.remove(source.canonicalPath)
            volume.nodes[dest.canonicalPath] = node
            return 0
        }

        override fun unlinkIfIdentity(name: String, identity: VolumeIdentity): Int {
            val file = File(directory, name)
            val node = volume.nodes[file.canonicalPath] ?: return ERR_NOENT
            if (node.symlink || node.inode != identity.inode || node.device != identity.device || !file.isFile) {
                return ERR_PERM
            }
            if (!file.delete()) return ERR_IO
            volume.nodes.remove(file.canonicalPath)
            return 0
        }

        override fun fsync(): Int = 0

        override fun tryLock(): Int {
            if (volume.shareLocks) {
                locked = true
                return 0
            }
            val owner = volume.locks[key]
            if (owner != null && owner !== this) return ERR_AGAIN
            volume.locks[key] = this
            locked = true
            return 0
        }

        override fun unlock(): Int {
            if (volume.locks[key] === this) volume.locks.remove(key)
            locked = false
            return 0
        }
    }

    private class HostFile(
        private val file: File,
        private val node: Node,
        private val volume: HostCategoryVolume,
    ) : VolumeFile {
        private var position = 0L

        override fun close() = Unit

        override fun writeFully(bytes: ByteArray): Int {
            if (volume.failCategoryWrite && file.path.contains("02_DOCUMENTS")) return ERR_IO
            file.appendBytes(bytes)
            if (volume.ctimeAdvances) node.ctimeNsec += 1
            position = file.length()
            return 0
        }

        override fun read(buffer: ByteArray): Int {
            RandomAccessFile(file, "r").use { input ->
                input.seek(position)
                val count = input.read(buffer)
                if (count < 0) return 0
                position += count
                return count
            }
        }

        override fun fsync(): Int = 0

        override fun setDocumentId(id: String): Int {
            volume.extendedAttributeCalls += 1
            if (!volume.xattrSupported) return 95
            node.documentId = id
            return 0
        }

        override fun documentId(): String? {
            volume.extendedAttributeCalls += 1
            if (!volume.xattrSupported) return null
            return node.documentId
        }

        override fun identity(): VolumeIdentity {
            return VolumeIdentity(node.device, node.inode, file.length(), node.ctimeSec, node.ctimeNsec, file.isFile)
        }
    }

    private fun mint(file: File): Node {
        val node = Node(nextInode++)
        nodes[file.canonicalPath] = node
        return node
    }

    private fun nodeForExisting(file: File): Node = nodes[file.canonicalPath] ?: mint(file)
}
