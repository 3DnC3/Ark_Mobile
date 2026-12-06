package com.example.arkmobile.importing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MarkerDirectoryGuardTest {

    @Test
    fun outwardSymlinkInsideAProtectedDirectoryIsRefusedBeforeReadlink() {
        val fs = libraryFs()
        fs.symlink(fs.pending, "out", "/library/documents/note.txt")

        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryInside), inspect(fs, "databases/categorize-pending/out"))
        assertTrue(fs.readlinkNames.isEmpty())
    }

    @Test
    fun symlinkWhoseParentIsAProtectedAncestorIsRefusedBeforeReadlink() {
        val fs = libraryFs()
        fs.symlink(fs.databases, "alias", "/library/documents/note.txt")
        fs.symlink(fs.library, "top", "/library/documents/note.txt")

        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), inspect(fs, "databases/alias"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), inspect(fs, "top"))
        assertTrue(fs.readlinkNames.isEmpty())
    }

    @Test
    fun inwardSymlinksAreRefusedFromTheTargetWalk() {
        val fs = libraryFs()
        fs.symlink(fs.documents, "absolute", "/library/databases/categorize-pending/secret")
        fs.symlink(fs.documents, "relative", "../databases/categorize-pending/secret")
        fs.symlink(fs.documents, "leaf", "/library/databases/categorize-pending")
        fs.symlink(fs.documents, "ancestor", "/library/databases")
        fs.symlink(fs.documents, "via", "/library/databases/categorize-pending")
        fs.symlink(fs.documents, "index", "/library/databases/document_index.db")

        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetInside), inspect(fs, "documents/absolute"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetInside), inspect(fs, "documents/relative"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetEquals), inspect(fs, "documents/leaf"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetAncestor), inspect(fs, "documents/ancestor"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryInside), inspect(fs, "documents/via/secret"))
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(absent = false, link = true),
            inspect(fs, "documents/index"),
        )
    }

    @Test
    fun danglingSymlinkIsUnresolvedAndOrdinaryAbsenceIsClear() {
        val fs = libraryFs()
        fs.symlink(fs.documents, "dangling", "/library/documents/missing-target")
        fs.symlink(fs.documents, "dangling-protected-name", "/library/databases/categorize-pending/missing")

        assertEquals(unresolved(MarkerDirectoryGuard.Reason.Dangling), inspect(fs, "documents/dangling"))
        assertEquals(
            unresolved(MarkerDirectoryGuard.Reason.Dangling),
            inspect(fs, "documents/dangling-protected-name"),
        )
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = true), inspect(fs, "documents/missing-target"))
        assertEquals(
            protected(MarkerDirectoryGuard.Reason.EntryInside),
            inspect(fs, "databases/categorize-pending/missing"),
        )
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(absent = true),
            inspect(fs, "documents/missing-dir/file.txt"),
        )
        assertEquals(
            protected(MarkerDirectoryGuard.Reason.EntryInside),
            inspect(fs, "databases/categorize-pending/nested/file.txt"),
        )
    }

    @Test
    fun danglingLinkToAnAbsentProtectedDirectoryStaysDangling() {
        val fs = MemFs()
        val library = fs.mkdir(fs.root, "library")
        fs.mkdir(library, "databases")
        val documents = fs.mkdir(library, "documents")
        fs.symlink(documents, "dangling-leaf", "/library/databases/categorize-held")

        assertEquals(unresolved(MarkerDirectoryGuard.Reason.Dangling), inspect(fs, "documents/dangling-leaf"))
        assertEquals(
            protected(MarkerDirectoryGuard.Reason.EntryEquals),
            inspect(fs, "databases/categorize-held"),
        )
    }

    @Test
    fun inaccessiblePathAndUnreadableProtectedDirectoryAreUnresolved() {
        val fs = libraryFs()
        fs.documents.denied["locked"] = FsErrno.EACCES
        assertEquals(unresolved(MarkerDirectoryGuard.Reason.Inaccessible), inspect(fs, "documents/locked"))

        val blocked = libraryFs()
        blocked.library.denied["databases"] = FsErrno.EACCES
        assertEquals(unresolved(MarkerDirectoryGuard.Reason.Inaccessible), inspect(blocked, "documents/note.txt"))
    }

    @Test
    fun symlinkOrFileInPlaceOfAProtectedLeafFailsClosed() {
        val linked = libraryFs()
        linked.databases.children.remove("categorize-staging")
        linked.symlink(linked.databases, "categorize-staging", "/library/documents")
        assertEquals(
            unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure),
            inspect(linked, "documents/note.txt"),
        )

        val filed = libraryFs()
        filed.databases.children.remove("categorize-invalid")
        filed.file(filed.databases, "categorize-invalid")
        assertEquals(
            unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure),
            inspect(filed, "documents/note.txt"),
        )
    }

    @Test
    fun symlinkHopLimitAndFollowDisagreementAreResolutionFailures() {
        val allowed = libraryFs()
        for (index in 0 until 39) {
            allowed.symlink(allowed.documents, "s$index", "s${index + 1}")
        }
        allowed.symlink(allowed.documents, "s39", "/library/documents/note.txt")
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(absent = false, link = true),
            inspect(allowed, "documents/s0"),
        )

        val tooDeep = libraryFs()
        for (index in 0 until 40) {
            tooDeep.symlink(tooDeep.documents, "t$index", "t${index + 1}")
        }
        tooDeep.symlink(tooDeep.documents, "t40", "/library/documents/note.txt")
        assertEquals(
            unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure),
            inspect(tooDeep, "documents/t0"),
        )

        val mismatch = libraryFs()
        val odd = mismatch.symlink(mismatch.documents, "odd", "/library/documents/note.txt")
        odd.followStat = FsStat(FsErrno.OK, NodeKind.REG, 1L, 999_999L)
        assertEquals(unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure), inspect(mismatch, "documents/odd"))
    }

    @Test
    fun protectedAncestorsAndLookalikesAreClassifiedWithoutTheLeavesExisting() {
        val fs = MemFs()
        val library = fs.mkdir(fs.root, "library")
        val databases = fs.mkdir(library, "databases")
        val documents = fs.mkdir(library, "documents")
        fs.file(documents, "note.txt")
        fs.file(databases, "document_index.db")
        val extra = fs.mkdir(databases, "categorize-pending-extra")
        fs.file(extra, "ok.txt")

        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), inspect(fs, ""))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), inspect(fs, "databases"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), inspect(fs, "databases/categorize-pending"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), inspect(fs, "databases/categorize-held"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), inspect(fs, "databases/categorize-invalid"))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), inspect(fs, "databases/categorize-staging"))
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), inspect(fs, "databases/document_index.db"))
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), inspect(fs, "databases/categorize-pending-extra/ok.txt"))
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), inspect(fs, "documents/note.txt"))
    }

    @Test
    fun secondInspectSeesASymlinkThatReplacedAClearFile() {
        val fs = libraryFs()
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), inspect(fs, "documents/note.txt"))

        fs.documents.children.remove("note.txt")
        fs.symlink(fs.documents, "note.txt", "/library/databases/categorize-pending/secret")

        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetInside), inspect(fs, "documents/note.txt"))
    }

    @Test
    fun hostDirectoriesMatchTheProtectedLexicalAndInodeRules() {
        val root = tempDir()
        try {
            val library = File(root, "library")
            val databases = File(library, "databases")
            val documents = File(library, "documents")
            documents.mkdirs()
            val note = File(documents, "note.txt")
            note.writeText("note")
            val missing = File(documents, "missing.txt")
            val leaves = listOf(
                "categorize-pending",
                "categorize-held",
                "categorize-invalid",
                "categorize-staging",
            )

            assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), MarkerDirectoryGuard.inspect(library, library))
            assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), MarkerDirectoryGuard.inspect(library, databases))
            leaves.forEach { leaf ->
                assertEquals(
                    protected(MarkerDirectoryGuard.Reason.EntryAncestor),
                    MarkerDirectoryGuard.inspect(library, File(databases, leaf)),
                )
            }

            databases.mkdirs()
            leaves.forEach { leaf ->
                val dir = File(databases, leaf)
                val child = File(dir, "item.txt")
                assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), MarkerDirectoryGuard.inspect(library, dir))
                assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), MarkerDirectoryGuard.inspect(library, child))
                dir.mkdirs()
                assertEquals(protected(MarkerDirectoryGuard.Reason.EntryInside), MarkerDirectoryGuard.inspect(library, child))
                child.writeText("secret")
                assertEquals(protected(MarkerDirectoryGuard.Reason.EntryInside), MarkerDirectoryGuard.inspect(library, child))
                assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), MarkerDirectoryGuard.inspect(library, dir))
            }

            val extra = File(databases, "categorize-pending-extra/ok.txt")
            extra.parentFile?.mkdirs()
            extra.writeText("ok")
            val index = File(databases, "document_index.db")
            index.writeText("db")

            assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), MarkerDirectoryGuard.inspect(library, extra))
            assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), MarkerDirectoryGuard.inspect(library, index))
            assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = false), MarkerDirectoryGuard.inspect(library, note))
            assertEquals(MarkerDirectoryGuard.Inspection.Clear(absent = true), MarkerDirectoryGuard.inspect(library, missing))
            assertNull(MarkerDirectoryGuard.refusal(library, File(missing, "nested")))
            assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, MarkerDirectoryGuard.refusal(library, File(databases, "categorize-staging")))
            assertNull(MarkerDirectoryGuard.refusal(library, note))
            assertEquals(
                MarkerDirectoryGuard.UNRESOLVED_MESSAGE,
                MarkerDirectoryGuard.refusal(library, File(note, "nested")),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun twoIntermediateSymlinksLeaveFollowedIntermediateTrue() {
        val fs = libraryFs()
        val mid = fs.mkdir(fs.documents, "mid")
        val leaf = fs.mkdir(fs.documents, "leaf")
        fs.file(leaf, "file.txt")
        fs.symlink(fs.documents, "a", "/library/documents/mid")
        fs.symlink(mid, "b", "/library/documents/leaf")

        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(
                absent = false,
                directory = false,
                link = false,
                followedIntermediate = true,
            ),
            inspect(fs, "documents/a/b/file.txt"),
        )
        assertEquals(MarkerDirectoryGuard.UNRESOLVED_MESSAGE, refusal(fs, "documents/a/b/file.txt"))
    }

    @Test
    fun finalSymlinkSetsLinkAndARealDirectorySetsDirectory() {
        val fs = libraryFs()
        fs.symlink(fs.documents, "alias", "/library/documents/note.txt")
        fs.symlink(fs.documents, "hop", "/library/documents/note.txt")
        fs.symlink(fs.documents, "final", "/library/documents/hop")
        val real = fs.mkdir(fs.documents, "real")
        fs.file(real, "file.txt")
        fs.symlink(fs.documents, "inner", "/library/documents/real")
        fs.symlink(fs.documents, "outer", "/library/documents/inner")

        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(absent = false, directory = false, link = true),
            inspect(fs, "documents/alias"),
        )
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(
                absent = false,
                directory = false,
                link = true,
                followedIntermediate = false,
            ),
            inspect(fs, "documents/final"),
        )
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(absent = false, directory = true, link = false),
            inspect(fs, "documents"),
        )
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(
                absent = false,
                directory = false,
                link = false,
                followedIntermediate = true,
            ),
            inspect(fs, "documents/outer/file.txt"),
        )
    }

    private fun refusal(fs: MemFs, relative: String): String? {
        val subject = ArrayList<String>()
        subject += "library"
        if (relative.isNotEmpty()) subject += relative.split('/')
        return when (val inspection = MarkerDirectoryGuard.inspectComponents(fs, "/", listOf("library"), subject)) {
            is MarkerDirectoryGuard.Inspection.Clear ->
                if (inspection.followedIntermediate) MarkerDirectoryGuard.UNRESOLVED_MESSAGE else null
            is MarkerDirectoryGuard.Inspection.Protected -> MarkerDirectoryGuard.PROTECTED_MESSAGE
            is MarkerDirectoryGuard.Inspection.Unresolved -> MarkerDirectoryGuard.UNRESOLVED_MESSAGE
        }
    }

    private fun libraryFs(): MemFs {
        val fs = MemFs()
        val library = fs.mkdir(fs.root, "library")
        val databases = fs.mkdir(library, "databases")
        fs.library = library
        fs.databases = databases
        fs.pending = fs.mkdir(databases, "categorize-pending")
        fs.mkdir(databases, "categorize-held")
        fs.mkdir(databases, "categorize-invalid")
        fs.mkdir(databases, "categorize-staging")
        fs.documents = fs.mkdir(library, "documents")
        fs.file(fs.pending, "secret")
        fs.file(fs.documents, "note.txt")
        fs.file(databases, "document_index.db")
        val extra = fs.mkdir(databases, "categorize-pending-extra")
        fs.file(extra, "ok.txt")
        return fs
    }

    private fun inspect(fs: MemFs, relative: String): MarkerDirectoryGuard.Inspection {
        val subject = ArrayList<String>()
        subject += "library"
        if (relative.isNotEmpty()) subject += relative.split('/')
        return MarkerDirectoryGuard.inspectComponents(fs, "/", listOf("library"), subject)
    }

    private fun protected(reason: MarkerDirectoryGuard.Reason) = MarkerDirectoryGuard.Inspection.Protected(reason)

    private fun unresolved(reason: MarkerDirectoryGuard.Reason) = MarkerDirectoryGuard.Inspection.Unresolved(reason)

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "ark-marker-${System.nanoTime()}").apply { mkdirs() }
}

private class MemFs : MarkerFs {
    private var nextId = 1L
    private val byId = HashMap<Long, MemNode>()
    val root = node(NodeKind.DIR, null)
    val readlinkNames = ArrayList<String>()
    lateinit var library: MemNode
    lateinit var databases: MemNode
    lateinit var pending: MemNode
    lateinit var documents: MemNode

    fun mkdir(parent: MemNode, name: String): MemNode = add(parent, name, NodeKind.DIR)

    fun file(parent: MemNode, name: String): MemNode = add(parent, name, NodeKind.REG)

    fun symlink(parent: MemNode, name: String, text: String): MemNode {
        val created = add(parent, name, NodeKind.LNK)
        created.link = text
        return created
    }

    override fun openRoot(rootKey: String): OpenDir {
        if (rootKey != "/") return OpenDir(FsErrno.EINVAL, null)
        return OpenDir(FsErrno.OK, DirHandle(root))
    }

    override fun openAbsolute(path: String): OpenDir {
        if (!path.startsWith("/") || path.contains("//") || path.contains('\\') || path.contains('\u0000')) {
            return OpenDir(FsErrno.EINVAL, null)
        }
        val parts = path.split('/').drop(1).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return openRoot("/")
        var dir = root
        for (index in 0 until parts.lastIndex) {
            val child = dir.children[parts[index]] ?: return OpenDir(FsErrno.ENOENT, null)
            if (child.kind == NodeKind.LNK) return OpenDir(FsErrno.ELOOP, null)
            if (child.kind != NodeKind.DIR) return OpenDir(FsErrno.ENOTDIR, null)
            dir = child
        }
        val name = parts.last()
        dir.denied[name]?.let { return OpenDir(it, null) }
        val child = dir.children[name] ?: return OpenDir(FsErrno.ENOENT, null)
        if (child.kind == NodeKind.LNK) return OpenDir(FsErrno.ELOOP, null)
        if (child.kind != NodeKind.DIR) return OpenDir(FsErrno.ENOTDIR, null)
        return OpenDir(FsErrno.OK, DirHandle(child))
    }

    override fun close(dir: DirHandle) = Unit

    override fun fstat(dir: DirHandle): FsStat = when (val token = dir.token) {
        is MemNode -> token.stat()
        is MemRead -> token.node.stat()
        else -> FsStat(FsErrno.EBADF, NodeKind.NONE, 0, 0)
    }

    override fun fstatat(dir: DirHandle, name: String, follow: Boolean): FsStat {
        val node = dir.token as MemNode
        node.denied[name]?.let { return FsStat(it, NodeKind.NONE, 0, 0) }
        val child = node.children[name] ?: return FsStat(FsErrno.ENOENT, NodeKind.NONE, 0, 0)
        if (!follow || child.kind != NodeKind.LNK) return child.stat()
        child.followStat?.let { return it }
        return followLink(node, child, 0)
    }

    override fun openDirectory(dir: DirHandle, name: String): OpenDir {
        val stat = fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK) return OpenDir(stat.errno, null)
        if (stat.kind != NodeKind.DIR) return OpenDir(FsErrno.ENOTDIR, null)
        val child = (dir.token as MemNode).children[name] ?: return OpenDir(FsErrno.ENOENT, null)
        return OpenDir(FsErrno.OK, DirHandle(child))
    }

    override fun openParent(dir: DirHandle): OpenDir {
        val node = dir.token as MemNode
        return OpenDir(FsErrno.OK, DirHandle(node.parent ?: node))
    }

    override fun duplicate(dir: DirHandle): OpenDir = OpenDir(FsErrno.OK, DirHandle(dir.token))

    override fun readlinkat(dir: DirHandle, name: String): LinkText {
        val stat = fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK) return LinkText(stat.errno, null)
        if (stat.kind != NodeKind.LNK) return LinkText(FsErrno.EINVAL, null)
        readlinkNames += name
        return LinkText(FsErrno.OK, (dir.token as MemNode).children.getValue(name).link)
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
        val node = dir.token as? MemNode ?: return NameList(FsErrno.EBADF, null)
        val before = node.stat()
        if (before.kind != NodeKind.DIR || before.dev != dev || before.ino != ino) {
            return NameList(FsErrno.EIO, null)
        }
        val names = ArrayList<ByteArray>()
        for (name in node.children.keys) {
            if (name == "." || name == "..") continue
            val bytes = name.toByteArray(Charsets.UTF_8)
            if (decodeUtf8Name(bytes) != name) return NameList(FsErrno.EIO, null)
            names += bytes
        }
        val after = node.stat()
        if (after.id != before.id || after.kind != NodeKind.DIR) return NameList(FsErrno.EIO, null)
        return NameList(FsErrno.OK, names)
    }

    override fun openRegular(dir: DirHandle, name: ByteArray): OpenDir {
        val stat = fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK) return OpenDir(stat.errno, null)
        if (stat.kind == NodeKind.LNK) return OpenDir(FsErrno.ELOOP, null)
        if (stat.kind != NodeKind.REG) return OpenDir(FsErrno.ENOTDIR, null)
        val text = decodeUtf8Name(name) ?: return OpenDir(FsErrno.EINVAL, null)
        val child = (dir.token as MemNode).children[text] ?: return OpenDir(FsErrno.ENOENT, null)
        if (child.id != stat.ino || child.kind != NodeKind.REG) return OpenDir(FsErrno.EIO, null)
        return OpenDir(FsErrno.OK, DirHandle(MemRead(child)))
    }

    override fun read(dir: DirHandle, max: Int): ByteRead {
        val opened = dir.token as? MemRead ?: return ByteRead(FsErrno.EBADF, null)
        if (opened.done) return ByteRead(FsErrno.OK, ByteArray(0))
        opened.done = true
        val bytes = opened.node.bytes
        if (bytes.size <= max) return ByteRead(FsErrno.OK, bytes)
        return ByteRead(FsErrno.OK, bytes.copyOf(max))
    }

    private fun add(parent: MemNode, name: String, kind: NodeKind): MemNode {
        val created = node(kind, parent)
        parent.children[name] = created
        return created
    }

    private fun node(kind: NodeKind, parent: MemNode?): MemNode {
        val created = MemNode(nextId++, kind, parent)
        byId[created.id] = created
        return created
    }

    private fun followLink(parent: MemNode, link: MemNode, depth: Int): FsStat {
        if (depth > 64) return FsStat(FsErrno.ELOOP, NodeKind.NONE, 0, 0)
        val text = link.link ?: return FsStat(FsErrno.EINVAL, NodeKind.NONE, 0, 0)
        var dir = if (text.startsWith("/")) root else parent
        val parts = text.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return FsStat(FsErrno.ENOENT, NodeKind.NONE, 0, 0)
        for ((index, part) in parts.withIndex()) {
            val last = index == parts.lastIndex
            if (part == "." || part == "..") {
                if (part == "..") dir = dir.parent ?: dir
                if (last) return dir.stat()
                continue
            }
            dir.denied[part]?.let { return FsStat(it, NodeKind.NONE, 0, 0) }
            val child = dir.children[part] ?: return FsStat(FsErrno.ENOENT, NodeKind.NONE, 0, 0)
            if (child.kind == NodeKind.LNK) {
                val followed = followLink(dir, child, depth + 1)
                if (!last) {
                    if (followed.errno != FsErrno.OK || followed.kind != NodeKind.DIR) {
                        return if (followed.errno == FsErrno.OK) FsStat(FsErrno.ENOTDIR, NodeKind.NONE, 0, 0) else followed
                    }
                    dir = byId[followed.ino] ?: return FsStat(FsErrno.EIO, NodeKind.NONE, 0, 0)
                    continue
                }
                return followed
            }
            if (!last) {
                if (child.kind != NodeKind.DIR) return FsStat(FsErrno.ENOTDIR, NodeKind.NONE, 0, 0)
                dir = child
                continue
            }
            return child.stat()
        }
        return FsStat(FsErrno.ENOENT, NodeKind.NONE, 0, 0)
    }
}

private class MemNode(
    val id: Long,
    val kind: NodeKind,
    val parent: MemNode?,
) {
    val children = LinkedHashMap<String, MemNode>()
    val denied = HashMap<String, Int>()
    var link: String? = null
    var followStat: FsStat? = null
    var bytes: ByteArray = ByteArray(0)

    fun stat(): FsStat = FsStat(FsErrno.OK, kind, 1L, id)
}

private class MemRead(val node: MemNode) {
    var done = false
}
