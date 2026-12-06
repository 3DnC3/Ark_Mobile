package com.example.arkmobile.importing

import java.io.File
import kotlinx.coroutines.CancellationException

/**
 * Point-in-time check for a legacy storage path.
 *
 * Clear means this walk did not see a protected directory, a dangling symlink,
 * or a resolution failure. It is not an atomic claim. A later [File.delete],
 * rename, or mkdir still uses the path string, and a same-UID writer that
 * ignores directory locks can change that path after Clear returns.
 *
 * Directory listing uses getdents64 on an already-open O_NOFOLLOW descriptor.
 * That read is not a snapshot: another writer can add, remove, or replace
 * names while it runs, and a name added during the read can be missed. The
 * [File] built for a listed name is a separate path lookup from that descriptor.
 *
 * On Android the walk uses native openat, fstatat(AT_SYMLINK_NOFOLLOW), and
 * readlinkat. If that library cannot be loaded, the result is Unresolved.
 * [File.canonicalFile] is not used.
 */
object MarkerDirectoryGuard {
    const val PROTECTED_MESSAGE = "That item is protected and was left unchanged."
    const val UNRESOLVED_MESSAGE = "That item could not be checked and was left unchanged."

    fun inspect(libraryRoot: File, original: File): Inspection {
        val library = parsePath(libraryRoot) ?: return Inspection.Unresolved(Reason.BadComponent)
        val subject = parsePath(original) ?: return Inspection.Unresolved(Reason.BadComponent)
        if (library.rootKey != subject.rootKey) {
            return Inspection.Unresolved(Reason.ResolutionFailure)
        }
        val fs = selectFs() ?: return Inspection.Unresolved(Reason.ResolutionFailure)
        return inspectComponents(fs, library.rootKey, library.components, subject.components)
    }

    fun refusal(libraryRoot: File, file: File): String? = refusalOf(inspect(libraryRoot, file))

    /**
     * No-follow plan of [file] and, when it is a real directory, its descendants.
     *
     * The session stays open so a later copy can read through the same directory
     * descriptors. [close][TreePlan.close] releases them. Listing or identity
     * failure returns [UNRESOLVED_MESSAGE] and an empty entry list.
     */
    fun openPlan(libraryRoot: File, file: File): TreePlan {
        val library = parsePath(libraryRoot) ?: return emptyPlan()
        val subject = parsePath(file) ?: return emptyPlan()
        if (library.rootKey != subject.rootKey) return emptyPlan()
        if (library.components.isEmpty() || subject.components.isEmpty()) return emptyPlan()
        if (library.components.any { !validComponent(it) } || subject.components.any { !validComponent(it) }) {
            return emptyPlan()
        }
        val fs = selectFs() ?: return emptyPlan()
        val session = FsSession(fs)
        try {
            val anchor = openWalkAnchor(session, library.rootKey, library.components, subject.components)
                ?: return closePlan(session)
            val openedLibrary = openStrict(session, anchor.libraryDir, anchor.librarySuffix)
                ?: return closePlan(session)
            val libraryStat = session.fstat(openedLibrary)
            if (libraryStat.errno != FsErrno.OK || libraryStat.kind != NodeKind.DIR) return closePlan(session)
            val protectedSet = loadProtected(session, openedLibrary, libraryStat.id) ?: return closePlan(session)
            val sink = PlanSink()
            WalkCursor(session, protectedSet, anchor.internalFilesDir, anchor.internalPrefix)
                .plan(anchor.subjectDir, file, anchor.subjectSuffix, sink)
            return TreePlan(
                refusal = sink.refusal,
                entries = sink.entries.toList(),
                rootDirectory = sink.rootDirectory,
                rootLink = sink.rootLink,
                containsLink = sink.containsLink,
                session = session,
            )
        } catch (e: PlanAbort) {
            return TreePlan(UNRESOLVED_MESSAGE, emptyList(), false, false, false, session)
        } catch (e: CancellationException) {
            session.close()
            throw e
        } catch (e: Exception) {
            session.close()
            return emptyPlan()
        }
    }

    /**
     * Unlinks a failed copy only when a fresh plan of [dest] is clean.
     * A symlink, protected descendant, unresolved entry, or intermediate symlink
     * leaves the partial tree in place. A second plan does not close the race
     * between that plan and the later path-based [File.delete].
     */
    fun cleanupFailedCopy(libraryRoot: File, dest: File): String? {
        val plan = openPlan(libraryRoot, dest)
        try {
            if (plan.refusal != null || plan.rootLink || plan.containsLink) {
                return plan.refusal ?: UNRESOLVED_MESSAGE
            }
            return plan.deleteLexical()
        } finally {
            plan.close()
        }
    }

    internal fun inspectComponents(
        fs: MarkerFs,
        rootKey: String,
        libraryComponents: List<String>,
        subjectComponents: List<String>,
    ): Inspection {
        if (libraryComponents.isEmpty() || subjectComponents.isEmpty()) {
            return Inspection.Unresolved(Reason.BadComponent)
        }
        if (libraryComponents.any { !validComponent(it) } || subjectComponents.any { !validComponent(it) }) {
            return Inspection.Unresolved(Reason.BadComponent)
        }
        val session = FsSession(fs)
        try {
            val anchor = openWalkAnchor(session, rootKey, libraryComponents, subjectComponents)
                ?: return sessionFailure(session)
            val library = openStrict(session, anchor.libraryDir, anchor.librarySuffix)
                ?: return sessionFailure(session)
            val libraryStat = session.fstat(library)
            if (libraryStat.errno != FsErrno.OK || libraryStat.kind != NodeKind.DIR) {
                return fromErrno(libraryStat.errno)
            }
            val protected = loadProtected(session, library, libraryStat.id) ?: return sessionFailure(session)
            return walkSubject(
                session,
                anchor.subjectDir,
                protected,
                anchor.subjectSuffix,
                anchor.internalFilesDir,
                anchor.internalPrefix,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Inspection.Unresolved(Reason.ResolutionFailure)
        } finally {
            session.close()
        }
    }

    private fun selectFs(): MarkerFs? {
        val vm = System.getProperty("java.vm.name").orEmpty()
        if (vm.contains("Dalvik") || vm.contains("ART")) {
            return if (NativeMarkerFs.load()) NativeMarkerFs else null
        }
        return HostMarkerFs()
    }

    sealed class Inspection {
        data class Clear(
            val absent: Boolean,
            val directory: Boolean = false,
            val link: Boolean = false,
            val followedIntermediate: Boolean = false,
        ) : Inspection()
        data class Protected(val reason: Reason) : Inspection()
        data class Unresolved(val reason: Reason) : Inspection()
    }

    enum class Reason {
        BadComponent,
        Dangling,
        Inaccessible,
        ResolutionFailure,
        EntryInside,
        EntryEquals,
        EntryAncestor,
        TargetInside,
        TargetEquals,
        TargetAncestor,
        Absent,
        Present,
    }

    private fun refusalOf(inspection: Inspection): String? = when (inspection) {
        is Inspection.Clear -> if (inspection.followedIntermediate) UNRESOLVED_MESSAGE else null
        is Inspection.Protected -> PROTECTED_MESSAGE
        is Inspection.Unresolved -> UNRESOLVED_MESSAGE
    }

    private fun emptyPlan(): TreePlan {
        return TreePlan(UNRESOLVED_MESSAGE, emptyList(), false, false, false, null)
    }

    private fun closePlan(session: FsSession): TreePlan {
        val message = sessionFailure(session)
        val text = when (message) {
            is Inspection.Protected -> PROTECTED_MESSAGE
            is Inspection.Unresolved -> UNRESOLVED_MESSAGE
            is Inspection.Clear -> if (message.followedIntermediate) UNRESOLVED_MESSAGE else UNRESOLVED_MESSAGE
        }
        session.close()
        return TreePlan(text, emptyList(), false, false, false, null)
    }
}

private data class ParsedPath(val rootKey: String, val components: List<String>)

private data class ProtectedSet(
    val libraryId: Pair<Long, Long>,
    val databasesId: Pair<Long, Long>?,
    val leafIds: Set<Pair<Long, Long>>,
)

private val PROTECTED_PATHS = listOf(
    "categorize-pending",
    "categorize-held",
    "categorize-invalid",
    "categorize-staging",
).map { listOf("databases", it) }

private const val MAX_SYMLINK_HOPS = 40
private const val MAX_PARENT_STEPS = 64

private class WalkFailure(val inspection: MarkerDirectoryGuard.Inspection) : RuntimeException()

private class WalkCursor(
    val session: FsSession,
    val protectedSet: ProtectedSet,
    val internalFilesDir: DirHandle? = null,
    val internalPrefix: List<String> = emptyList(),
) {
    var hops = 0
    var followedIntermediate = false

    fun walk(root: DirHandle, components: List<String>): MarkerDirectoryGuard.Inspection {
        var dir = root
        var relative: List<String>? = null
        for (index in 0 until components.lastIndex) {
            val next = stepDirectory(dir, components[index], relative, inLink = false)
            dir = next.dir
            relative = next.relative
        }
        return classifyFinal(dir, components.last(), relative, inLink = false)
    }

    private fun stepDirectory(
        dir: DirHandle,
        name: String,
        relative: List<String>?,
        inLink: Boolean,
    ): Position {
        val stat = session.fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK || stat.kind != NodeKind.DIR) {
            if (stat.kind == NodeKind.LNK && stat.errno == FsErrno.OK) {
                refuseSymlinkParent(dir, relative)
                followedIntermediate = true
                val resolved = resolveLink(dir, name, relative)
                val opened = resolved.directory
                    ?: throw WalkFailure(MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure))
                return Position(opened, resolved.relative)
            }
            throw WalkFailure(missingOrError(stat, dir, relative, name, inLink))
        }
        val opened = confirmedDirectory(dir, name, stat)
        return Position(opened, nextRelative(relative, stat.id, name))
    }

    private fun classifyFinal(
        dir: DirHandle,
        name: String,
        relative: List<String>?,
        inLink: Boolean,
    ): MarkerDirectoryGuard.Inspection {
        val stat = session.fstatat(dir, name, follow = false)
        return classifyStat(dir, name, relative, stat, inLink)
    }

    private fun classifyStat(
        dir: DirHandle,
        name: String,
        relative: List<String>?,
        stat: FsStat,
        inLink: Boolean,
    ): MarkerDirectoryGuard.Inspection {
        if (stat.errno != FsErrno.OK) {
            return missingOrError(stat, dir, relative, name, inLink)
        }
        if (stat.kind == NodeKind.LNK) {
            refuseSymlinkParent(dir, relative)
            val resolved = resolveLink(dir, name, relative)
            return targetFence(resolved) ?: seen(absent = false, directory = false, link = true)
        }
        return selfFence(stat, dir, relative, name, target = false)
            ?: seen(absent = false, directory = stat.kind == NodeKind.DIR, link = false)
    }

    private fun seen(
        absent: Boolean,
        directory: Boolean = false,
        link: Boolean = false,
    ): MarkerDirectoryGuard.Inspection.Clear {
        return MarkerDirectoryGuard.Inspection.Clear(
            absent = absent,
            directory = directory,
            link = link,
            followedIntermediate = followedIntermediate,
        )
    }

    /**
     * Suffix below the retained internal files directory, or null when [names]
     * is not that exact five-component prefix. `.` and `..` are not removed.
     * An empty list means the link names the files directory itself.
     */
    private fun internalAbsoluteSuffix(names: List<String>): List<String>? {
        if (internalFilesDir == null || internalPrefix.size != 5 || names.size < 5) return null
        if (names.subList(0, 5) != internalPrefix) return null
        return names.subList(5, names.size)
    }

    private fun resolveLink(
        parent: DirHandle,
        name: String,
        parentRelative: List<String>?,
    ): Found {
        hops += 1
        if (hops > MAX_SYMLINK_HOPS) {
            throw WalkFailure(MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure))
        }
        val link = session.readlinkat(parent, name)
        if (link.errno != FsErrno.OK) throw WalkFailure(fromErrno(link.errno))
        val text = link.text ?: throw WalkFailure(unresolved())
        if (text.isEmpty() || text.indexOf('\u0000') >= 0 || text.indexOf('\\') >= 0) throw WalkFailure(unresolved())
        val absolute = text.startsWith("/")
        val parts = text.split('/')
        if (absolute && parts.first().isNotEmpty()) throw WalkFailure(unresolved())
        val names = (if (absolute) parts.drop(1) else parts).filter { it.isNotEmpty() }
        val anchoredSuffix = if (absolute) internalAbsoluteSuffix(names) else null
        if (anchoredSuffix == null && names.isEmpty()) throw WalkFailure(unresolved())
        val start = when {
            anchoredSuffix != null -> {
                val anchor = internalFilesDir ?: throw WalkFailure(unresolved())
                session.duplicate(anchor)
            }
            absolute -> session.duplicate(filesystemRoot(parent))
            else -> session.duplicate(parent)
        }
        val started = start.dir ?: throw WalkFailure(fromErrno(start.errno))
        if (start.errno != FsErrno.OK) throw WalkFailure(fromErrno(start.errno))
        var dir = started
        var relative = if (absolute) null else parentRelative
        val walkNames = anchoredSuffix ?: names
        var found: Found? = null
        if (walkNames.isEmpty()) {
            found = foundDirectory(dir, relative)
        }
        for ((index, part) in walkNames.withIndex()) {
            val last = index == walkNames.lastIndex
            if (part == "." || part == "..") {
                if (part == "..") {
                    val up = session.openParent(dir)
                    val ascended = up.dir ?: throw WalkFailure(fromErrno(up.errno))
                    if (up.errno != FsErrno.OK) throw WalkFailure(fromErrno(up.errno))
                    val upStat = session.fstat(ascended)
                    if (upStat.errno != FsErrno.OK) throw WalkFailure(fromErrno(upStat.errno))
                    relative = if (upStat.id == protectedSet.libraryId) emptyList() else null
                    dir = ascended
                }
                if (last) found = foundDirectory(dir, relative)
                continue
            }
            if (!validComponent(part) && part != "." && part != "..") throw WalkFailure(unresolved())
            val stat = session.fstatat(dir, part, follow = false)
            if (stat.errno != FsErrno.OK) {
                val followed = session.fstatat(parent, name, follow = true)
                val missing = missingOrError(stat, dir, relative, part, inLink = true)
                if (
                    missing is MarkerDirectoryGuard.Inspection.Unresolved &&
                    missing.reason == MarkerDirectoryGuard.Reason.Dangling &&
                    followed.errno != FsErrno.ENOENT
                ) {
                    throw WalkFailure(unresolved())
                }
                throw WalkFailure(missing)
            }
            if (stat.kind == NodeKind.LNK) {
                refuseSymlinkParent(dir, relative)
                val nested = resolveLink(dir, part, relative)
                if (!last && nested.directory == null) throw WalkFailure(unresolved())
                if (last) {
                    found = nested
                    break
                }
                dir = nested.directory ?: throw WalkFailure(unresolved())
                relative = nested.relative
                continue
            }
            if (stat.kind == NodeKind.DIR) {
                val opened = confirmedDirectory(dir, part, stat)
                val childRelative = nextRelative(relative, stat.id, part)
                if (last) {
                    found = Found(opened, childRelative, stat)
                    break
                }
                dir = opened
                relative = childRelative
                continue
            }
            if (!last) throw WalkFailure(unresolved())
            found = Found(directory = null, relative = nextRelative(relative, stat.id, part), stat = stat, parent = dir, entryName = part)
            break
        }
        val walked = found ?: throw WalkFailure(unresolved())
        val followed = session.fstatat(parent, name, follow = true)
        if (followed.errno != FsErrno.OK || followed.id != walked.stat.id || followed.kind != walked.stat.kind) {
            throw WalkFailure(unresolved())
        }
        return walked
    }

    private fun foundDirectory(dir: DirHandle, relative: List<String>?): Found {
        val stat = session.fstat(dir)
        if (stat.errno != FsErrno.OK || stat.kind != NodeKind.DIR) throw WalkFailure(fromErrno(stat.errno))
        return Found(dir, relative, stat)
    }

    private fun confirmedDirectory(parent: DirHandle, name: String, expected: FsStat): DirHandle {
        val opened = session.openDirectory(parent, name)
        if (opened.errno != FsErrno.OK || opened.dir == null) throw WalkFailure(fromErrno(opened.errno))
        val confirmed = session.fstat(opened.dir)
        if (confirmed.errno != FsErrno.OK || confirmed.id != expected.id || confirmed.kind != NodeKind.DIR) {
            throw WalkFailure(unresolved())
        }
        return opened.dir
    }

    private fun refuseSymlinkParent(parent: DirHandle, relative: List<String>?) {
        val hit = symlinkParentFence(parent, relative) ?: return
        throw WalkFailure(hit)
    }

    private fun symlinkParentFence(
        parent: DirHandle,
        relative: List<String>?,
    ): MarkerDirectoryGuard.Inspection? {
        insideLeaf(parent, relative)?.let { return it }
        val self = session.fstat(parent)
        if (self.errno != FsErrno.OK) return fromErrno(self.errno)
        if (self.id == protectedSet.libraryId || self.id == protectedSet.databasesId) {
            return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryAncestor)
        }
        if (relative != null && PROTECTED_PATHS.any { isStrictPrefix(relative, it) }) {
            return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryAncestor)
        }
        return null
    }

    private fun selfFence(
        stat: FsStat,
        parent: DirHandle,
        parentRelative: List<String>?,
        name: String,
        target: Boolean,
    ): MarkerDirectoryGuard.Inspection? {
        val path = if (parentRelative != null) parentRelative + name else null
        if (stat.id in protectedSet.leafIds || (path != null && PROTECTED_PATHS.any { it == path })) {
            return protected(equal = true, inside = false, ancestor = false, target = target)
        }
        if (
            stat.id == protectedSet.libraryId ||
            stat.id == protectedSet.databasesId ||
            (path != null && PROTECTED_PATHS.any { isStrictPrefix(path, it) })
        ) {
            return protected(equal = false, inside = false, ancestor = true, target = target)
        }
        insideLeaf(parent, parentRelative)?.let { hit ->
            return retarget(hit, target)
        }
        if (path != null && PROTECTED_PATHS.any { isInsidePath(path, it) }) {
            return protected(equal = false, inside = true, ancestor = false, target = target)
        }
        return null
    }

    private fun targetFence(found: Found): MarkerDirectoryGuard.Inspection? {
        val parent = found.parent
        val name = found.entryName
        if (parent == null || name == null) {
            return when {
                found.stat.id in protectedSet.leafIds ->
                    protected(equal = true, inside = false, ancestor = false, target = true)
                found.stat.id == protectedSet.libraryId || found.stat.id == protectedSet.databasesId ->
                    protected(equal = false, inside = false, ancestor = true, target = true)
                found.relative != null && PROTECTED_PATHS.any { it == found.relative } ->
                    protected(equal = true, inside = false, ancestor = false, target = true)
                found.relative != null && PROTECTED_PATHS.any { isInsidePath(found.relative, it) } ->
                    protected(equal = false, inside = true, ancestor = false, target = true)
                else -> directoryParentFence(found)
            }
        }
        return selfFence(found.stat, parent, parentRelativeOf(found), name, target = true)
    }

    private fun directoryParentFence(found: Found): MarkerDirectoryGuard.Inspection? {
        val dir = found.directory ?: return null
        if (found.stat.id in protectedSet.leafIds) {
            return protected(equal = true, inside = false, ancestor = false, target = true)
        }
        return insideLeaf(dir, found.relative)?.let { retarget(it, target = true) }
    }

    private fun insideLeaf(
        dir: DirHandle,
        relative: List<String>?,
    ): MarkerDirectoryGuard.Inspection? {
        val self = session.fstat(dir)
        if (self.errno != FsErrno.OK) return fromErrno(self.errno)
        if (self.id in protectedSet.leafIds) {
            return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryInside)
        }
        if (relative != null && PROTECTED_PATHS.any { it == relative || isInsidePath(relative, it) }) {
            return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryInside)
        }
        return chainHitsLeaf(dir)
    }

    private fun chainHitsLeaf(dir: DirHandle): MarkerDirectoryGuard.Inspection? {
        var current = dir
        val seen = HashSet<Pair<Long, Long>>()
        repeat(MAX_PARENT_STEPS) {
            val stat = session.fstat(current)
            if (stat.errno != FsErrno.OK) return fromErrno(stat.errno)
            if (!seen.add(stat.id)) return null
            if (stat.id in protectedSet.leafIds) {
                return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryInside)
            }
            if (stat.id == protectedSet.libraryId) return null
            val parent = session.openParent(current)
            if (parent.errno != FsErrno.OK || parent.dir == null) return fromErrno(parent.errno)
            val parentStat = session.fstat(parent.dir)
            if (parentStat.errno != FsErrno.OK) return fromErrno(parentStat.errno)
            if (parentStat.id == stat.id) return null
            current = parent.dir
        }
        return unresolved()
    }

    private fun missingOrError(
        stat: FsStat,
        dir: DirHandle,
        relative: List<String>?,
        name: String,
        inLink: Boolean,
    ): MarkerDirectoryGuard.Inspection {
        if (stat.errno == FsErrno.ENOENT) {
            if (inLink) return MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.Dangling)
            val path = if (relative != null) relative + name else null
            if (path != null && PROTECTED_PATHS.any { it == path }) {
                return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryEquals)
            }
            if (path != null && PROTECTED_PATHS.any { isStrictPrefix(path, it) }) {
                return MarkerDirectoryGuard.Inspection.Protected(MarkerDirectoryGuard.Reason.EntryAncestor)
            }
            insideLeaf(dir, relative)?.let { return it }
            return seen(absent = true)
        }
        return fromErrno(stat.errno)
    }

    private fun nextRelative(parentRelative: List<String>?, childId: Pair<Long, Long>, childName: String): List<String>? {
        if (childId == protectedSet.libraryId) return emptyList()
        if (parentRelative == null) return null
        return parentRelative + childName
    }

    private fun parentRelativeOf(found: Found): List<String>? {
        val relative = found.relative ?: return null
        val name = found.entryName ?: return null
        if (relative.isNotEmpty() && relative.last() == name) return relative.dropLast(1)
        return null
    }

    private fun filesystemRoot(dir: DirHandle): DirHandle {
        var current = dir
        val seen = HashSet<Pair<Long, Long>>()
        repeat(MAX_PARENT_STEPS) {
            val stat = session.fstat(current)
            if (stat.errno != FsErrno.OK) throw WalkFailure(fromErrno(stat.errno))
            if (!seen.add(stat.id)) return current
            val parent = session.openParent(current)
            if (parent.errno != FsErrno.OK || parent.dir == null) throw WalkFailure(fromErrno(parent.errno))
            val parentStat = session.fstat(parent.dir)
            if (parentStat.errno != FsErrno.OK) throw WalkFailure(fromErrno(parentStat.errno))
            if (parentStat.id == stat.id) return current
            current = parent.dir
        }
        throw WalkFailure(unresolved())
    }

    fun plan(start: DirHandle, file: File, components: List<String>, sink: PlanSink) {
        for (component in components) {
            val bytes = component.toByteArray(Charsets.UTF_8)
            if (decodeUtf8Name(bytes) != component) throw PlanAbort()
        }
        var dir = start
        var relative: List<String>? = null
        try {
            for (index in 0 until components.lastIndex) {
                val next = stepDirectory(dir, components[index], relative, inLink = false)
                dir = next.dir
                relative = next.relative
            }
        } catch (e: WalkFailure) {
            sink.note(e.inspection)
            if (e.inspection is MarkerDirectoryGuard.Inspection.Clear && e.inspection.absent) {
                sink.add(absentNode(file))
            }
            inspectMissingPartial(start, file, components, sink)
            return
        }
        if (followedIntermediate) {
            sink.note(
                MarkerDirectoryGuard.Inspection.Clear(
                    absent = false,
                    followedIntermediate = true,
                ),
            )
            return
        }
        val name = components.last()
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        addNode(dir, file.parentFile, relative, file, name, nameBytes, sink, descend = true, isRoot = true)
    }

    private fun inspectMissingPartial(
        start: DirHandle,
        file: File,
        components: List<String>,
        sink: PlanSink,
    ) {
        val parent = file.parentFile
        val relative = if (parent == null) null else relativePartialComponents(file, parent, components)
        if (parent == null || relative == null) {
            sink.force(MarkerDirectoryGuard.UNRESOLVED_MESSAGE)
            return
        }
        val partial = File(parent, relative.last())
        val inspection = try {
            WalkCursor(session, protectedSet, internalFilesDir, internalPrefix)
                .walk(start, relative)
        } catch (e: WalkFailure) {
            e.inspection
        }
        sink.note(inspection)
        val clear = inspection as? MarkerDirectoryGuard.Inspection.Clear
        if (clear != null) {
            sink.add(
                PlannedNode(
                    file = partial,
                    directory = clear.directory,
                    link = clear.link,
                    absent = clear.absent,
                    regular = false,
                    dev = 0,
                    ino = 0,
                    parent = null,
                    nameBytes = null,
                ),
            )
        }
    }

    /**
     * Component list of [file]'s `.partial` sibling, counted from the same
     * descriptor as [components]. Returns null when that tail cannot be proved.
     */
    private fun relativePartialComponents(
        file: File,
        parent: File,
        components: List<String>,
    ): List<String>? {
        if (components.isEmpty()) return null
        val leaf = components.last()
        if (leaf != file.name || !validComponent(leaf)) return null
        val partialName = leaf + ".partial"
        if (!validComponent(partialName)) return null
        val subject = parsePath(file) ?: return null
        val parsed = parsePath(File(parent, partialName)) ?: return null
        if (subject.rootKey != parsed.rootKey) return null
        if (subject.components.size < components.size) return null
        if (subject.components.takeLast(components.size) != components) return null
        val expected = subject.components.dropLast(1) + partialName
        if (parsed.components != expected) return null
        return components.dropLast(1) + partialName
    }

    private fun addNode(
        parent: DirHandle,
        parentFile: File?,
        relative: List<String>?,
        file: File,
        name: String,
        nameBytes: ByteArray,
        sink: PlanSink,
        descend: Boolean,
        isRoot: Boolean,
    ) {
        val stat = session.fstatat(parent, nameBytes, follow = false)
        val inspection = try {
            if (stat.errno != FsErrno.OK) {
                missingOrError(stat, parent, relative, name, inLink = false)
            } else {
                classifyStat(parent, name, relative, stat, inLink = false)
            }
        } catch (e: WalkFailure) {
            e.inspection
        }
        sink.note(inspection)
        val clear = inspection as? MarkerDirectoryGuard.Inspection.Clear
        val directory = clear?.directory == true && stat.kind == NodeKind.DIR
        val link = stat.errno == FsErrno.OK && stat.kind == NodeKind.LNK
        val absent = clear?.absent == true
        val regular = clear != null && stat.errno == FsErrno.OK && stat.kind == NodeKind.REG && !link && !directory
        if (isRoot) {
            sink.rootDirectory = directory
            sink.rootLink = link
        }
        if (link) sink.containsLink = true
        sink.add(
            PlannedNode(
                file = file,
                directory = directory,
                link = link,
                absent = absent,
                regular = regular,
                dev = stat.dev,
                ino = stat.ino,
                parent = parent,
                nameBytes = nameBytes,
            ),
        )
        if (stat.errno == FsErrno.OK && stat.kind == NodeKind.DIR) {
            if (directory && descend) {
                val opened = openConfirmed(parent, nameBytes, stat)
                listInto(opened, file, nextRelative(relative, stat.id, name), stat, sink)
            }
            return
        }
        if (descend) {
            addPartial(parent, parentFile, relative, name, nameBytes, sink)
        }
    }

    private fun addPartial(
        parent: DirHandle,
        parentFile: File?,
        relative: List<String>?,
        name: String,
        nameBytes: ByteArray,
        sink: PlanSink,
    ) {
        if (parentFile == null) {
            sink.force(MarkerDirectoryGuard.UNRESOLVED_MESSAGE)
            return
        }
        val partialName = name + ".partial"
        val partialBytes = nameBytes + ".partial".toByteArray(Charsets.UTF_8)
        if (decodeUtf8Name(partialBytes) != partialName) throw PlanAbort()
        addNode(
            parent,
            parentFile,
            relative,
            File(parentFile, partialName),
            partialName,
            partialBytes,
            sink,
            descend = false,
            isRoot = false,
        )
    }

    private fun listInto(
        dir: DirHandle,
        directory: File,
        relative: List<String>?,
        expected: FsStat,
        sink: PlanSink,
    ) {
        val again = session.fstat(dir)
        if (again.errno != FsErrno.OK || again.kind != NodeKind.DIR || again.id != expected.id) {
            throw PlanAbort()
        }
        val listed = session.list(dir, again.dev, again.ino)
        if (listed.errno != FsErrno.OK || listed.names == null) throw PlanAbort()
        for (nameBytes in listed.names) {
            if (isDot(nameBytes)) continue
            val name = decodeUtf8Name(nameBytes) ?: throw PlanAbort()
            addNode(
                dir,
                directory,
                relative,
                File(directory, name),
                name,
                nameBytes,
                sink,
                descend = true,
                isRoot = false,
            )
        }
    }

    private fun openConfirmed(parent: DirHandle, nameBytes: ByteArray, expected: FsStat): DirHandle {
        val opened = session.openDirectory(parent, nameBytes)
        if (opened.errno != FsErrno.OK || opened.dir == null) throw PlanAbort()
        val confirmed = session.fstat(opened.dir)
        if (confirmed.errno != FsErrno.OK || confirmed.id != expected.id || confirmed.kind != NodeKind.DIR) {
            throw PlanAbort()
        }
        return opened.dir
    }
}

private data class Position(val dir: DirHandle, val relative: List<String>?)

private class Found(
    val directory: DirHandle?,
    val relative: List<String>?,
    val stat: FsStat,
    val parent: DirHandle? = null,
    val entryName: String? = null,
)

private class WalkAnchor(
    val libraryDir: DirHandle,
    val librarySuffix: List<String>,
    val subjectDir: DirHandle,
    val subjectSuffix: List<String>,
    val internalFilesDir: DirHandle? = null,
    val internalPrefix: List<String> = emptyList(),
)

/**
 * Opens `/storage/emulated/<user>/Android/data/<package>/files` once.
 * `O_NOFOLLOW` applies to that final `files` component. Every name below it
 * is walked from the retained descriptor. A subject outside that directory,
 * including `/data/adb`, still starts at `/`.
 */
private fun openWalkAnchor(
    session: FsSession,
    rootKey: String,
    libraryComponents: List<String>,
    subjectComponents: List<String>,
): WalkAnchor? {
    val prefix = externalFilesPrefix(rootKey, libraryComponents)
    if (prefix == null) {
        val internal = internalFilesPrefix(rootKey, libraryComponents)
        if (internal != null) {
            return openInternalFilesAnchor(
                session,
                rootKey,
                libraryComponents,
                subjectComponents,
                internal,
            )
        }
        val root = session.openRoot(rootKey)
        if (root.errno != FsErrno.OK || root.dir == null) {
            session.note(fromErrno(root.errno))
            return null
        }
        val subjectRoot = session.duplicate(root.dir)
        if (subjectRoot.errno != FsErrno.OK || subjectRoot.dir == null) {
            session.note(fromErrno(subjectRoot.errno))
            return null
        }
        return WalkAnchor(root.dir, libraryComponents, subjectRoot.dir, subjectComponents)
    }
    val opened = session.openAbsolute(absolutePrefix(rootKey, libraryComponents, prefix))
    if (opened.errno != FsErrno.OK || opened.dir == null) {
        session.note(fromErrno(opened.errno))
        return null
    }
    val librarySuffix = libraryComponents.drop(prefix)
    if (sameExternalFilesPrefix(libraryComponents, subjectComponents, prefix)) {
        if (subjectComponents.size == prefix) {
            session.note(MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.BadComponent))
            return null
        }
        val subjectRoot = session.duplicate(opened.dir)
        if (subjectRoot.errno != FsErrno.OK || subjectRoot.dir == null) {
            session.note(fromErrno(subjectRoot.errno))
            return null
        }
        return WalkAnchor(opened.dir, librarySuffix, subjectRoot.dir, subjectComponents.drop(prefix))
    }
    val root = session.openRoot(rootKey)
    if (root.errno != FsErrno.OK || root.dir == null) {
        session.note(fromErrno(root.errno))
        return null
    }
    val subjectRoot = session.duplicate(root.dir)
    if (subjectRoot.errno != FsErrno.OK || subjectRoot.dir == null) {
        session.note(fromErrno(subjectRoot.errno))
        return null
    }
    return WalkAnchor(opened.dir, librarySuffix, subjectRoot.dir, subjectComponents)
}

/**
 * Opens `/data/user/<user>/<package>/files` once. The final `files` component
 * is not followed. Names below it are walked from that descriptor. A subject
 * outside this exact prefix, including `/data/adb`, still starts at `/`.
 */
private fun openInternalFilesAnchor(
    session: FsSession,
    rootKey: String,
    libraryComponents: List<String>,
    subjectComponents: List<String>,
    prefix: Int,
): WalkAnchor? {
    val opened = session.openAbsolute(absolutePrefix(rootKey, libraryComponents, prefix))
    if (opened.errno != FsErrno.OK || opened.dir == null) {
        session.note(fromErrno(opened.errno))
        return null
    }
    val filesDir = opened.dir
    val filesPrefix = libraryComponents.subList(0, prefix).toList()
    val librarySuffix = libraryComponents.drop(prefix)
    if (sameInternalFilesPrefix(libraryComponents, subjectComponents, prefix)) {
        if (subjectComponents.size == prefix) {
            session.note(MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.BadComponent))
            return null
        }
        val subjectRoot = session.duplicate(filesDir)
        if (subjectRoot.errno != FsErrno.OK || subjectRoot.dir == null) {
            session.note(fromErrno(subjectRoot.errno))
            return null
        }
        return WalkAnchor(
            filesDir,
            librarySuffix,
            subjectRoot.dir,
            subjectComponents.drop(prefix),
            filesDir,
            filesPrefix,
        )
    }
    val root = session.openRoot(rootKey)
    if (root.errno != FsErrno.OK || root.dir == null) {
        session.note(fromErrno(root.errno))
        return null
    }
    val subjectRoot = session.duplicate(root.dir)
    if (subjectRoot.errno != FsErrno.OK || subjectRoot.dir == null) {
        session.note(fromErrno(subjectRoot.errno))
        return null
    }
    return WalkAnchor(filesDir, librarySuffix, subjectRoot.dir, subjectComponents, filesDir, filesPrefix)
}

private fun externalFilesPrefix(rootKey: String, components: List<String>): Int? {
    if (rootKey != "/") return null
    if (components.size < 7) return null
    if (components[0] != "storage" || components[1] != "emulated") return null
    if (components[2].isEmpty() || components[2].any { it !in '0'..'9' }) return null
    if (components[3] != "Android" || components[4] != "data" || components[6] != "files") return null
    return 7
}

private fun sameExternalFilesPrefix(
    library: List<String>,
    subject: List<String>,
    prefix: Int,
): Boolean {
    val subjectPrefix = externalFilesPrefix("/", subject) ?: return false
    return subjectPrefix == prefix && library.subList(0, prefix) == subject.subList(0, prefix)
}

private fun internalFilesPrefix(rootKey: String, components: List<String>): Int? {
    if (rootKey != "/") return null
    if (components.size < 5) return null
    if (components[0] != "data" || components[1] != "user") return null
    val user = components[2]
    if (user.isEmpty() || user.any { it !in '0'..'9' }) return null
    val packageName = components[3]
    if (packageName.isEmpty() || packageName == "." || packageName == "..") return null
    if (components[4] != "files") return null
    return 5
}

private fun sameInternalFilesPrefix(
    library: List<String>,
    subject: List<String>,
    prefix: Int,
): Boolean {
    val subjectPrefix = internalFilesPrefix("/", subject) ?: return false
    return subjectPrefix == prefix && library.subList(0, prefix) == subject.subList(0, prefix)
}

private fun absolutePrefix(rootKey: String, components: List<String>, length: Int): String {
    return rootKey + components.subList(0, length).joinToString("/")
}

private fun openStrict(session: FsSession, start: DirHandle, components: List<String>): DirHandle? {
    var dir = start
    for (name in components) {
        val stat = session.fstatat(dir, name, follow = false)
        if (stat.errno != FsErrno.OK || stat.kind != NodeKind.DIR) {
            session.note(fromErrno(if (stat.errno == FsErrno.OK) FsErrno.ELOOP else stat.errno))
            return null
        }
        val opened = session.openDirectory(dir, name)
        if (opened.errno != FsErrno.OK || opened.dir == null) {
            session.note(fromErrno(opened.errno))
            return null
        }
        val confirmed = session.fstat(opened.dir)
        if (confirmed.errno != FsErrno.OK || confirmed.id != stat.id || confirmed.kind != NodeKind.DIR) {
            session.note(unresolved())
            return null
        }
        dir = opened.dir
    }
    return dir
}

private fun loadProtected(
    session: FsSession,
    library: DirHandle,
    libraryId: Pair<Long, Long>,
): ProtectedSet? {
    val leaves = HashSet<Pair<Long, Long>>()
    val databases = session.fstatat(library, "databases", follow = false)
    if (databases.errno == FsErrno.ENOENT) {
        return ProtectedSet(libraryId, null, emptySet())
    }
    if (databases.errno != FsErrno.OK || databases.kind != NodeKind.DIR) {
        session.note(fromErrno(if (databases.errno == FsErrno.OK) FsErrno.ELOOP else databases.errno))
        return null
    }
    val opened = session.openDirectory(library, "databases")
    if (opened.errno != FsErrno.OK || opened.dir == null) {
        session.note(fromErrno(opened.errno))
        return null
    }
    val confirmed = session.fstat(opened.dir)
    if (confirmed.errno != FsErrno.OK || confirmed.id != databases.id || confirmed.kind != NodeKind.DIR) {
        session.note(unresolved())
        return null
    }
    for (path in PROTECTED_PATHS) {
        val leaf = session.fstatat(opened.dir, path[1], follow = false)
        if (leaf.errno == FsErrno.ENOENT) continue
        if (leaf.errno != FsErrno.OK || leaf.kind != NodeKind.DIR) {
            session.note(fromErrno(if (leaf.errno == FsErrno.OK) FsErrno.ELOOP else leaf.errno))
            return null
        }
        val leafDir = session.openDirectory(opened.dir, path[1])
        if (leafDir.errno != FsErrno.OK || leafDir.dir == null) {
            session.note(fromErrno(leafDir.errno))
            return null
        }
        val leafStat = session.fstat(leafDir.dir)
        if (leafStat.errno != FsErrno.OK || leafStat.id != leaf.id || leafStat.kind != NodeKind.DIR) {
            session.note(unresolved())
            return null
        }
        leaves += leafStat.id
    }
    return ProtectedSet(libraryId, confirmed.id, leaves)
}

private fun walkSubject(
    session: FsSession,
    root: DirHandle,
    protectedSet: ProtectedSet,
    components: List<String>,
    internalFilesDir: DirHandle?,
    internalPrefix: List<String>,
): MarkerDirectoryGuard.Inspection {
    val cursor = WalkCursor(session, protectedSet, internalFilesDir, internalPrefix)
    return try {
        cursor.walk(root, components)
    } catch (e: WalkFailure) {
        e.inspection
    }
}

private fun parsePath(file: File): ParsedPath? {
    val raw = file.path
    if (raw.indexOf('\u0000') >= 0) return null
    if (raw.startsWith("/") && !raw.contains('\\')) {
        if (raw.contains("//")) return null
        val parts = raw.split('/')
        if (parts.first().isNotEmpty()) return null
        val components = parts.drop(1)
        if (components.isEmpty() || components.any { !validComponent(it) }) return null
        return ParsedPath("/", components)
    }
    val absolute = file.absoluteFile.path
    if (absolute.indexOf('\u0000') >= 0) return null
    if (absolute.length >= 3 && absolute[1] == ':' && (absolute[2] == '\\' || absolute[2] == '/')) {
        val root = absolute.substring(0, 2) + "\\"
        val rest = absolute.substring(3).replace('/', '\\')
        if (rest.contains("\\\\")) return null
        val components = if (rest.isEmpty()) emptyList() else rest.split('\\')
        if (components.isEmpty() || components.any { !validComponent(it) }) return null
        return ParsedPath(root, components)
    }
    return null
}

private fun validComponent(name: String): Boolean {
    return name.isNotEmpty() &&
        name != "." &&
        name != ".." &&
        !name.contains('/') &&
        !name.contains('\\') &&
        !name.contains('\u0000')
}

private fun isStrictPrefix(path: List<String>, protected: List<String>): Boolean {
    return path.size < protected.size && protected.subList(0, path.size) == path
}

private fun isInsidePath(path: List<String>, protected: List<String>): Boolean {
    return path.size > protected.size && path.subList(0, protected.size) == protected
}

private fun fromErrno(errno: Int): MarkerDirectoryGuard.Inspection {
    val reason = when (errno) {
        FsErrno.EACCES, FsErrno.EPERM -> MarkerDirectoryGuard.Reason.Inaccessible
        FsErrno.ENOENT -> MarkerDirectoryGuard.Reason.ResolutionFailure
        else -> MarkerDirectoryGuard.Reason.ResolutionFailure
    }
    return MarkerDirectoryGuard.Inspection.Unresolved(reason)
}

private fun unresolved(): MarkerDirectoryGuard.Inspection {
    return MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure)
}

private fun protected(
    equal: Boolean,
    inside: Boolean,
    ancestor: Boolean,
    target: Boolean,
): MarkerDirectoryGuard.Inspection {
    val reason = when {
        equal && target -> MarkerDirectoryGuard.Reason.TargetEquals
        inside && target -> MarkerDirectoryGuard.Reason.TargetInside
        ancestor && target -> MarkerDirectoryGuard.Reason.TargetAncestor
        equal -> MarkerDirectoryGuard.Reason.EntryEquals
        inside -> MarkerDirectoryGuard.Reason.EntryInside
        else -> MarkerDirectoryGuard.Reason.EntryAncestor
    }
    return MarkerDirectoryGuard.Inspection.Protected(reason)
}

private fun retarget(
    inspection: MarkerDirectoryGuard.Inspection,
    target: Boolean,
): MarkerDirectoryGuard.Inspection {
    if (!target || inspection !is MarkerDirectoryGuard.Inspection.Protected) return inspection
    val reason = when (inspection.reason) {
        MarkerDirectoryGuard.Reason.EntryEquals -> MarkerDirectoryGuard.Reason.TargetEquals
        MarkerDirectoryGuard.Reason.EntryInside -> MarkerDirectoryGuard.Reason.TargetInside
        MarkerDirectoryGuard.Reason.EntryAncestor -> MarkerDirectoryGuard.Reason.TargetAncestor
        else -> inspection.reason
    }
    return MarkerDirectoryGuard.Inspection.Protected(reason)
}

private fun FsSession.note(inspection: MarkerDirectoryGuard.Inspection) {
    failure = inspection
}

private fun sessionFailure(session: FsSession): MarkerDirectoryGuard.Inspection {
    return session.failure ?: MarkerDirectoryGuard.Inspection.Unresolved(MarkerDirectoryGuard.Reason.ResolutionFailure)
}

private class PlanAbort : RuntimeException()

class PlannedNode internal constructor(
    val file: File,
    val directory: Boolean,
    val link: Boolean,
    val absent: Boolean,
    val regular: Boolean,
    val dev: Long,
    val ino: Long,
    internal val parent: DirHandle?,
    internal val nameBytes: ByteArray?,
)

/**
 * Entries are parents before children. [deleteLexical] walks them in reverse.
 *
 * [File.delete], mkdir, and renameTo below are path lookups. They can act on a
 * different object if a same-UID writer changes an intermediate component after
 * this plan. getdents64 can also miss a name added during the read. Neither
 * race is closed here.
 */
class TreePlan internal constructor(
    val refusal: String?,
    val entries: List<PlannedNode>,
    val rootDirectory: Boolean,
    val rootLink: Boolean,
    val containsLink: Boolean,
    internal val session: FsSession?,
) : AutoCloseable {
    fun copyRefusal(): String? {
        if (refusal != null) return refusal
        if (rootLink || containsLink) return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
        if (entries.any { !it.absent && !it.directory && !it.regular }) {
            return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
        }
        return null
    }

    fun deleteLexical(): String? {
        if (refusal != null) return refusal
        for (node in entries.asReversed()) {
            if (node.absent) continue
            if (!node.file.delete()) return "Could not delete ${node.file.name}."
        }
        return null
    }

    fun copyInto(sourceRoot: File, destRoot: File): String? {
        val blocked = copyRefusal()
        if (blocked != null) return blocked
        val open = session ?: return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
        for (node in entries) {
            if (node.absent || node.link) continue
            val dest = destination(sourceRoot, destRoot, node.file)
            if (node.directory) {
                if (!dest.mkdir()) return "Could not create ${dest.name}."
                continue
            }
            val parent = node.parent ?: return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
            val name = node.nameBytes ?: return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
            val opened = open.openRegular(parent, name)
            if (opened.errno != FsErrno.OK || opened.dir == null) {
                return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
            }
            val stat = open.fstat(opened.dir)
            if (stat.errno != FsErrno.OK || stat.kind != NodeKind.REG || stat.dev != node.dev || stat.ino != node.ino) {
                return MarkerDirectoryGuard.UNRESOLVED_MESSAGE
            }
            try {
                dest.outputStream().use { output ->
                    while (true) {
                        val chunk = open.read(opened.dir, 8192)
                        if (chunk.errno != FsErrno.OK) return "Could not copy ${node.file.name}."
                        val bytes = chunk.bytes ?: return "Could not copy ${node.file.name}."
                        if (bytes.isEmpty()) break
                        output.write(bytes)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return "Could not copy ${node.file.name}."
            }
        }
        return null
    }

    override fun close() {
        session?.close()
    }

    private fun destination(sourceRoot: File, destRoot: File, file: File): File {
        if (file.path == sourceRoot.path) return destRoot
        val prefix = sourceRoot.path + File.separator
        if (file.path.startsWith(prefix)) return File(destRoot, file.path.removePrefix(prefix))
        // A non-directory source plans its `.partial` sibling beside it, not under it.
        val sourceParent = sourceRoot.parentFile
        val destParent = destRoot.parentFile
        if (
            sourceParent != null &&
            destParent != null &&
            file.parentFile?.path == sourceParent.path &&
            file.name == sourceRoot.name + ".partial"
        ) {
            return File(destParent, destRoot.name + ".partial")
        }
        return File(destRoot, file.name)
    }
}

private class PlanSink {
    var refusal: String? = null
    var rootDirectory = false
    var rootLink = false
    var containsLink = false
    val entries = ArrayList<PlannedNode>()
    private val paths = HashSet<String>()

    fun note(inspection: MarkerDirectoryGuard.Inspection) {
        val message = when (inspection) {
            is MarkerDirectoryGuard.Inspection.Clear ->
                if (inspection.followedIntermediate) MarkerDirectoryGuard.UNRESOLVED_MESSAGE else null
            is MarkerDirectoryGuard.Inspection.Protected -> MarkerDirectoryGuard.PROTECTED_MESSAGE
            is MarkerDirectoryGuard.Inspection.Unresolved -> MarkerDirectoryGuard.UNRESOLVED_MESSAGE
        }
        if (refusal == null && message != null) refusal = message
        if (inspection is MarkerDirectoryGuard.Inspection.Clear && inspection.link) containsLink = true
    }

    fun force(message: String) {
        if (refusal == null) refusal = message
    }

    fun add(node: PlannedNode) {
        if (!paths.add(node.file.path)) return
        if (node.link) containsLink = true
        entries += node
    }
}

private fun absentNode(file: File): PlannedNode {
    return PlannedNode(
        file = file,
        directory = false,
        link = false,
        absent = true,
        regular = false,
        dev = 0,
        ino = 0,
        parent = null,
        nameBytes = null,
    )
}

private fun isDot(bytes: ByteArray): Boolean {
    if (bytes.size == 1 && bytes[0] == '.'.code.toByte()) return true
    return bytes.size == 2 && bytes[0] == '.'.code.toByte() && bytes[1] == '.'.code.toByte()
}
