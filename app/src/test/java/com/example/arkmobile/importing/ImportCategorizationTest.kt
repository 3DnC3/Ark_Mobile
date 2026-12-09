package com.example.arkmobile.importing

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class ImportCategorizationTest {
    private val libraries = mutableListOf<File>()

    @After
    fun restoreVolume() {
        ImportCategorization.volume = LinuxCategoryVolume
        ImportCategorization.log = {}
        libraries.forEach { it.deleteRecursively() }
    }

    @Test
    fun medicalContentIsFiledAndTheIndexFollowsTheFile() {
        val fixture = newDocument("Dentist - Part 01.pdf", "dental-bytes".toByteArray())
        val filing = categorize(fixture, medicalText())
        assertTrue(filing.filed)
        assertEquals("02_Medical_Health", filing.categoryId)
        assertEquals("02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertFalse(fixture.source.exists())
        assertEquals("dental-bytes", filing.file.readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isEmpty())
    }

    @Test
    fun preparednessContentIsFiledFromTheDocumentText() {
        val bytes = preparednessText().toByteArray()
        val fixture = newDocument("US Army Survival Manual (FM 21-76).pdf", bytes)
        val filing = categorize(fixture, preparednessText())
        assertTrue(filing.filed)
        assertEquals("01_Preparedness_Survival", filing.categoryId)
        assertEquals(
            "02_DOCUMENTS/01_Preparedness_Survival/US Army Survival Manual (FM 21-76).pdf",
            fixture.index.rows.getValue(fixture.id).relativePath,
        )
        assertFalse(fixture.source.exists())
        assertTrue(filing.file.readBytes().contentEquals(bytes))
    }

    @Test
    fun fileNameAloneLeavesTheImportUncategorized() {
        val fixture = newDocument("Dentist.pdf", filler(40).toByteArray())
        val filing = categorize(fixture, filler(40))
        assertFalse(filing.filed)
        assertNull(filing.categoryId)
        assertTrue(fixture.source.exists())
        assertEquals("documents/Dentist.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertFalse(File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist.pdf").exists())
    }

    @Test
    fun explicitCategoryWinsAndDoesNotMoveTheFile() {
        val fixture = newDocument("Dentist - Part 01.pdf", medicalText().toByteArray())
        val filing = runBlocking {
            ImportCategorization.categorizeImported(
                fixture.library, fixture.id, fixture.source, "pdf", medicalText(), "03_Food_Cooking", fixture.index,
            )
        }
        assertFalse(filing.filed)
        assertEquals("03_Food_Cooking", filing.categoryId)
        assertEquals(fixture.source.canonicalFile, filing.file.canonicalFile)
        assertTrue(fixture.source.exists())
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertFalse(File(fixture.library, "02_DOCUMENTS/02_Medical_Health").exists())
    }

    @Test
    fun ambiguousContentStaysUncategorized() {
        val text = medicalText() + " " + preparednessText()
        val fixture = newDocument("dentist survival.pdf", text.toByteArray())
        val filing = categorize(fixture, text)
        assertFalse(filing.filed)
        assertNull(filing.note)
        assertTrue(fixture.source.exists())
        assertEquals("documents/dentist survival.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
    }

    @Test
    fun anExistingDestinationIsNeverOverwritten() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.xattrSupported = false
        val occupied = File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf")
        occupied.parentFile?.mkdirs()
        occupied.writeBytes("KEEP".toByteArray())
        val filing = categorize(fixture, medicalText())
        assertTrue(filing.filed)
        assertEquals("KEEP", occupied.readBytes().decodeToString())
        assertEquals("Dentist - Part 01 (1).pdf", filing.file.name)
        assertEquals("dental-bytes", filing.file.readBytes().decodeToString())
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01 (1).pdf",
            fixture.index.rows.getValue(fixture.id).relativePath,
        )
        assertFalse(fixture.source.exists())
        assertEquals(0, fixture.volume.extendedAttributeCalls)
    }

    @Test
    fun publicationAndRecoveryWorkWhenExtendedAttributesReturnErrno95() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.xattrSupported = false
        assertEquals(95, unsupportedAttributeErrno(fixture.volume, fixture.library))
        val filing = categorize(fixture, medicalText())
        assertTrue(filing.filed)
        assertEquals("", ImportCategorization.probeDetail)
        assertEquals(0, fixture.volume.extendedAttributeCalls)
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf",
            fixture.index.rows.getValue(fixture.id).relativePath,
        )
        assertFalse(fixture.source.exists())
        assertEquals("dental-bytes", filing.file.readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isEmpty())

        val interrupted = newDocument("Dentist - Part 02.pdf", bytes)
        interrupted.volume.xattrSupported = false
        interrupted.index.updateFailures = 1
        val paused = categorize(interrupted, medicalText())
        assertFalse(paused.filed)
        assertTrue(interrupted.source.isFile)
        assertTrue(File(interrupted.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 02.pdf").isFile)
        runBlocking { ImportCategorization.recoverPending(interrupted.library, interrupted.index) }
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 02.pdf",
            interrupted.index.rows.getValue(interrupted.id).relativePath,
        )
        assertFalse(interrupted.source.exists())
        assertEquals(0, interrupted.volume.extendedAttributeCalls)
        assertTrue(markerNames(interrupted.library).isEmpty())
    }

    @Test
    fun publicationWorksWhenCtimeDoesNotChange() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.ctimeAdvances = false
        val filing = categorize(fixture, medicalText())
        assertTrue(filing.filed)
        assertEquals("", ImportCategorization.probeDetail)
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf",
            fixture.index.rows.getValue(fixture.id).relativePath,
        )
        assertFalse(fixture.source.exists())
        assertEquals("dental-bytes", filing.file.readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isEmpty())
        val probes = File(fixture.library, "databases/categorize-capability").list()
            ?.filter { it.startsWith("probe-") }
            .orEmpty()
        assertTrue(probes.isEmpty())
    }

    @Test
    fun publicationWorksWhenRenameReturnsErrno22() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.renameSupported = false
        fixture.volume.ctimeAdvances = false
        val filing = categorize(fixture, medicalText())
        assertTrue(filing.filed)
        assertEquals("", ImportCategorization.probeDetail)
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf",
            fixture.index.rows.getValue(fixture.id).relativePath,
        )
        assertFalse(fixture.source.exists())
        assertEquals("dental-bytes", filing.file.readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isEmpty())

        val interrupted = newDocument("Dentist - Part 02.pdf", bytes)
        interrupted.volume.renameSupported = false
        interrupted.volume.ctimeAdvances = false
        interrupted.index.updateFailures = 1
        val paused = categorize(interrupted, medicalText())
        assertFalse(paused.filed)
        assertTrue(interrupted.source.isFile)
        assertEquals("dental-bytes", File(interrupted.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 02.pdf").readBytes().decodeToString())
        runBlocking { ImportCategorization.recoverPending(interrupted.library, interrupted.index) }
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 02.pdf",
            interrupted.index.rows.getValue(interrupted.id).relativePath,
        )
        assertFalse(interrupted.source.exists())
        assertTrue(markerNames(interrupted.library).isEmpty())
    }

    @Test
    fun identityMismatchDoesNotAdoptTheDestinationOrDeleteTheSource() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.xattrSupported = false
        fixture.index.updateFailures = 1
        categorize(fixture, medicalText())
        val published = File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf")
        fixture.volume.reissueInode(published)
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertEquals("dental-bytes", fixture.source.readBytes().decodeToString())
        assertEquals("dental-bytes", published.readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isNotEmpty())
    }

    @Test
    fun hashMismatchDoesNotUpdateTheIndexOrDeleteTheSource() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.xattrSupported = false
        fixture.index.updateFailures = 1
        categorize(fixture, medicalText())
        val published = File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf")
        published.writeBytes("DENTAL-BYTES".toByteArray())
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertEquals("dental-bytes", fixture.source.readBytes().decodeToString())
        assertEquals("DENTAL-BYTES", published.readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isNotEmpty())
    }

    @Test
    fun aSymlinkAtThePreferredNameIsNotReplaced() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.xattrSupported = false
        val link = File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf")
        link.parentFile?.mkdirs()
        link.writeBytes("LINK".toByteArray())
        fixture.volume.plantSymlink(link)
        val filing = categorize(fixture, medicalText())
        assertTrue(filing.filed)
        assertEquals("LINK", link.readBytes().decodeToString())
        assertEquals("Dentist - Part 01 (1).pdf", filing.file.name)
        assertEquals("dental-bytes", filing.file.readBytes().decodeToString())
        assertFalse(fixture.source.exists())
    }

    @Test
    fun recoveryDoesNotPublishOrDeleteASymlinkStagingFile() {
        val bytes = "staging-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", "dental-bytes".toByteArray())
        fixture.volume.xattrSupported = false
        val stagingDir = File(fixture.library, "databases/categorize-staging")
        val staging = File(stagingDir, "${fixture.id}.bin")
        staging.parentFile?.mkdirs()
        staging.writeBytes(bytes)
        fixture.volume.plantSymlink(staging)
        File(fixture.library, "02_DOCUMENTS/02_Medical_Health").mkdirs()
        writeMarker(fixture, stagedMarker(fixture, bytes, stagingInode = 999))
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals("staging-bytes", staging.readBytes().decodeToString())
        assertTrue(fixture.source.isFile)
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertTrue(pdfsUnder(File(fixture.library, "02_DOCUMENTS")).isEmpty())
    }

    @Test
    fun recoveryLeavesAnUnrecordedStagingFileInPlace() {
        val bytes = "orphan-staging".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", "dental-bytes".toByteArray())
        fixture.volume.xattrSupported = false
        val staging = File(fixture.library, "databases/categorize-staging/${fixture.id}.bin")
        staging.parentFile?.mkdirs()
        staging.writeBytes(bytes)
        File(fixture.library, "02_DOCUMENTS/02_Medical_Health").mkdirs()
        writeMarker(fixture, reservedMarker(fixture))
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals("orphan-staging", staging.readBytes().decodeToString())
        assertTrue(fixture.source.isFile)
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertTrue(pdfsUnder(File(fixture.library, "02_DOCUMENTS")).isEmpty())
        assertTrue(markerNames(fixture.library).isNotEmpty())
    }

    @Test
    fun recoveryDoesNotDeleteAStagingFileWithADifferentInode() {
        val bytes = "held-staging".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", "dental-bytes".toByteArray())
        fixture.volume.xattrSupported = false
        val staging = File(fixture.library, "databases/categorize-staging/${fixture.id}.bin")
        staging.parentFile?.mkdirs()
        staging.writeBytes(bytes)
        fixture.volume.reissueInode(staging)
        File(fixture.library, "02_DOCUMENTS/02_Medical_Health").mkdirs()
        writeMarker(fixture, stagedMarker(fixture, bytes, stagingInode = 999_999))
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals("held-staging", staging.readBytes().decodeToString())
        assertTrue(fixture.source.isFile)
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertTrue(pdfsUnder(File(fixture.library, "02_DOCUMENTS")).isEmpty())
    }

    @Test
    fun noReplaceRefusesAnOccupiedNameWithoutChangingIt() {
        val root = library()
        val folder = File(root, "documents").apply { mkdirs() }
        val volume = HostCategoryVolume()
        val dir = volume.openDir(folder.canonicalPath)!!
        dir.createNew("kept.pdf").file!!.use { it.writeFully("KEEP".toByteArray()) }
        dir.createNew("incoming.pdf").file!!.use { it.writeFully("NEW".toByteArray()) }
        assertEquals(ERR_EXIST, dir.renameNoReplace("incoming.pdf", dir, "kept.pdf"))
        assertEquals("KEEP", File(folder, "kept.pdf").readBytes().decodeToString())
        assertEquals("NEW", File(folder, "incoming.pdf").readBytes().decodeToString())
        dir.close()
    }

    @Test
    fun aFailedPublicationKeepsTheImportAndTheIndex() {
        val bytes = medicalText().toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.volume.failCategoryWrite = true
        val filing = categorize(fixture, medicalText())
        assertFalse(filing.filed)
        assertEquals("Left uncategorized", filing.note)
        assertTrue(fixture.source.isFile)
        assertTrue(fixture.source.readBytes().contentEquals(bytes))
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertTrue(pdfsUnder(File(fixture.library, "02_DOCUMENTS")).isEmpty())
    }

    @Test
    fun anIndexUpdateFailureIsRepairedByPendingRecovery() {
        val bytes = "dental-bytes".toByteArray()
        val fixture = newDocument("Dentist - Part 01.pdf", bytes)
        fixture.index.updateFailures = 1
        val filing = categorize(fixture, medicalText())
        assertFalse(filing.filed)
        assertTrue(fixture.source.isFile)
        assertTrue(File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf").isFile)
        assertEquals("documents/Dentist - Part 01.pdf", fixture.index.rows.getValue(fixture.id).relativePath)
        assertEquals("dental-bytes", fixture.source.readBytes().decodeToString())
        assertEquals("dental-bytes", File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf").readBytes().decodeToString())
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals(
            "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf",
            fixture.index.rows.getValue(fixture.id).relativePath,
        )
        assertFalse(fixture.source.exists())
        assertEquals("dental-bytes", File(fixture.library, "02_DOCUMENTS/02_Medical_Health/Dentist - Part 01.pdf").readBytes().decodeToString())
        assertTrue(markerNames(fixture.library).isEmpty())
    }

    @Test
    fun recoveryDoesNotMoveAnExistingLibraryFileThatHasNoMarker() {
        val fixture = newDocument("Dentist - Part 01.pdf", medicalText().toByteArray())
        val other = File(fixture.library, "documents/already.pdf")
        other.writeBytes("leave-me".toByteArray())
        val filed = File(fixture.library, "02_DOCUMENTS/02_Medical_Health/already.pdf")
        filed.parentFile?.mkdirs()
        filed.writeBytes("filed-already".toByteArray())
        val pending = File(fixture.library, "databases/categorize-pending")
        pending.mkdirs()
        File(pending, "not-a-marker.txt").writeBytes("source=02_DOCUMENTS/02_Medical_Health/already.pdf\n".toByteArray())
        runBlocking { ImportCategorization.recoverPending(fixture.library, fixture.index) }
        assertEquals("leave-me", other.readBytes().decodeToString())
        assertEquals("filed-already", filed.readBytes().decodeToString())
        assertTrue(fixture.source.exists())
        assertTrue(File(pending, "not-a-marker.txt").exists())
    }

    @Test
    fun aProbeThatCannotExcludeASecondLockDoesNotCreateMarkerDirectories() {
        val fixture = newDocument("Dentist - Part 01.pdf", medicalText().toByteArray())
        fixture.volume.shareLocks = true
        val filing = categorize(fixture, medicalText())
        assertFalse(filing.filed)
        assertTrue(fixture.source.exists())
        assertFalse(File(fixture.library, "databases/categorize-pending").exists())
        assertFalse(File(fixture.library, "databases/categorize-staging").exists())
    }

    private fun categorize(fixture: Fixture, text: String): CategoryFiling = runBlocking {
        ImportCategorization.categorizeImported(
            fixture.library, fixture.id, fixture.source, "pdf", text, "", fixture.index,
        )
    }

    private fun newDocument(name: String, bytes: ByteArray): Fixture {
        val root = library()
        val source = File(root, "documents/$name")
        source.parentFile?.mkdirs()
        source.writeBytes(bytes)
        val index = MemoryCategoryIndex(root)
        val id = UUID.randomUUID().toString()
        index.rows[id] = CategorySnapshot(id, "documents/$name", "pdf", ready = true)
        val volume = HostCategoryVolume()
        ImportCategorization.volume = volume
        return Fixture(root, source, id, index, volume)
    }

    private fun library(): File {
        val root = File(System.getProperty("java.io.tmpdir"), "ark-cat-${UUID.randomUUID()}")
        File(root, "documents").mkdirs()
        File(root, "databases").mkdirs()
        libraries += root
        return root
    }

    private fun markerNames(library: File): List<String> {
        val pending = File(library, "databases/categorize-pending")
        return pending.list()?.filter { it.contains(".g") && it.endsWith(".txt") }.orEmpty()
    }

    private fun pdfsUnder(directory: File): List<File> {
        if (!directory.exists()) return emptyList()
        return directory.walkTopDown().filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }.toList()
    }

    private fun unsupportedAttributeErrno(volume: HostCategoryVolume, library: File): Int {
        val dir = volume.openDir(File(library, "databases").canonicalPath) ?: error("databases")
        val opened = dir.createNew("xattr-errno.bin")
        val file = opened.file ?: error("xattr probe")
        val errno = file.setDocumentId("probe")
        val label = file.documentId()
        file.close()
        val identity = dir.identityAt("xattr-errno.bin")
        identity?.let { dir.unlinkIfIdentity("xattr-errno.bin", it) }
        dir.close()
        check(label == null)
        volume.extendedAttributeCalls = 0
        return errno
    }

    private fun writeMarker(fixture: Fixture, marker: CategoryMarker) {
        val pending = File(fixture.library, "databases/categorize-pending")
        pending.mkdirs()
        File(pending, "${marker.id}.g${marker.generation}.txt").writeBytes(marker.encode())
    }

    private fun reservedMarker(fixture: Fixture): CategoryMarker {
        val name = fixture.source.name
        return CategoryMarker(
            id = fixture.id,
            generation = 1,
            source = "documents/$name",
            dest = "02_DOCUMENTS/02_Medical_Health/$name",
            size = fixture.source.length(),
            sha256 = "0".repeat(64),
            staging = "databases/categorize-staging/${fixture.id}.bin",
            stagingDev = 0,
            stagingIno = 0,
            sourceDev = 1,
            sourceIno = 1,
            phase = "reserved",
            category = "02_Medical_Health",
        )
    }

    private fun stagedMarker(fixture: Fixture, bytes: ByteArray, stagingInode: Long): CategoryMarker {
        val name = fixture.source.name
        return CategoryMarker(
            id = fixture.id,
            generation = 1,
            source = "documents/$name",
            dest = "02_DOCUMENTS/02_Medical_Health/$name",
            size = bytes.size.toLong(),
            sha256 = sha256(bytes),
            staging = "databases/categorize-staging/${fixture.id}.bin",
            stagingDev = 1,
            stagingIno = stagingInode,
            sourceDev = 1,
            sourceIno = 1,
            phase = "staged",
            category = "02_Medical_Health",
        )
    }

    private fun sha256(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private class Fixture(
        val library: File,
        val source: File,
        val id: String,
        val index: MemoryCategoryIndex,
        val volume: HostCategoryVolume,
    )
}

private class MemoryCategoryIndex(private val library: File) : CategoryIndex {
    val rows = LinkedHashMap<String, CategorySnapshot>()
    var updateFailures = 0

    override fun findById(documentId: String): CategorySnapshot? = rows[documentId]

    override fun findByPath(relativePath: String): CategorySnapshot? = rows.values.firstOrNull { it.relativePath == relativePath }

    override fun updatePath(documentId: String, file: File): Boolean {
        if (updateFailures > 0) {
            updateFailures -= 1
            return false
        }
        val row = rows[documentId] ?: return false
        val relative = libraryRelative(library, file) ?: return false
        rows[documentId] = row.copy(relativePath = relative)
        return true
    }
}
