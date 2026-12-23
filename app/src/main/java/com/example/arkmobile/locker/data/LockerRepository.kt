package com.example.arkmobile.locker.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LockerRepository @Inject constructor(private val db: LockerDatabase) {
    val items = db.itemDao().observeAll()
    val categories = db.categoryDao().observeAll()
    val settings = db.settingsDao().observe()
    val plans = db.planDao().observeAll()

    suspend fun seedIfNeeded() = db.withTransaction {
        if (db.categoryDao().count() == 0) {
            SeedData.categories.forEachIndexed { i, name ->
                db.categoryDao().insert(CategoryEntity(name = name, sortOrder = i))
            }
            insertSeedItems()
        }
        db.settingsDao().insertIfMissing(SettingsEntity())
        // Existing inventories were seeded as "Other (OTHER)". The target stays 200.
        for (item in db.itemDao().allItems()) {
            if (item.name == "Solar panels" && item.unit.contains("OTHER", ignoreCase = true)) {
                db.itemDao().upsert(item.copy(unit = "Watts (W)"))
            }
        }
    }

    private suspend fun insertSeedItems() {
        val ids = db.categoryDao().all().associateBy({ it.name }) { it.id }
        db.itemDao().insertAll(SeedData.items.mapNotNull { s -> ids[s.category]?.let { s.toEntity(it) } })
    }

    suspend fun saveItem(item: ItemEntity) = db.itemDao().upsert(item)
    suspend fun deleteItem(item: ItemEntity) = db.itemDao().delete(item)
    suspend fun adjust(id: Long, delta: Double) = db.itemDao().adjust(id, delta)
    suspend fun saveSettings(s: SettingsEntity) = db.settingsDao().upsert(s)
    suspend fun addCategory(name: String): Long =
        db.categoryDao().insert(CategoryEntity(name = name, isCustom = true, sortOrder = 1000))
    suspend fun savePlan(p: PlanEntity) = db.planDao().insert(p)
    suspend fun deletePlan(p: PlanEntity) = db.planDao().delete(p)
    suspend fun exportEncrypted(password: String): ByteArray {
        val json = LockerExportJson.build(
            categories = db.categoryDao().all(),
            items = db.itemDao().allItems(),
            settings = db.settingsDao().get() ?: SettingsEntity(),
            plans = db.planDao().all(),
        )
        return LockerCrypto.encrypt(json, password)
    }

    /** Replaces all locker data with the decrypted snapshot. Returns false on bad password/file. */
    suspend fun importEncrypted(bytes: ByteArray, password: String): Boolean {
        val snapshot = try {
            LockerExportJson.parse(LockerCrypto.decrypt(bytes, password))
        } catch (_: Exception) {
            return false
        }
        db.withTransaction {
            db.itemDao().deleteAll()
            db.categoryDao().deleteAll()
            db.planDao().deleteAll()
            snapshot.categories.forEach { db.categoryDao().insert(it) }
            db.itemDao().insertAll(snapshot.items)
            snapshot.plans.forEach { db.planDao().insert(it) }
            db.settingsDao().upsert(snapshot.settings)
        }
        return true
    }
}

@Module
@InstallIn(SingletonComponent::class)
object LockerModule {
    @Provides @Singleton
    fun db(@ApplicationContext ctx: Context): LockerDatabase =
        Room.databaseBuilder(ctx, LockerDatabase::class.java, "locker.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
}
