package com.example.arkmobile.locker.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class RuleType {
    PER_PERSON_PER_DAY, PER_PET_PER_DAY, PER_INFANT_PER_DAY,
    PER_PERSON, PER_PET, PER_HOUSEHOLD, PER_DEVICE,
    PER_HOUSEHOLD_PER_DAY,
    PER_PERSON_PER_PERIOD,   // rate x people x ceil(days / periodDays)
    PLAN_DAYS_MIN,           // target = max(rate, planDays), unit is "days"
    PET_PLAN_DAYS_MIN,       // same, but 0 when household has no pets
    FIXED                    // target = rate
}
enum class WaterRole { NONE, STORED, TREATMENT }
enum class Basis { OFFICIAL, RULE_OF_THUMB, CUSTOM }
enum class Scenario { BUGOUT, BUG_IN, BOTH }
enum class PlanPreset(val days: Int?) { H72(3), D30(30), M3(90), M6(180), Y1(365), CUSTOM(null) }

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val isCustom: Boolean = false,
    val sortOrder: Int = 0,
)

@Entity(tableName = "items", indices = [Index("categoryId")])
data class ItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val name: String,
    val unit: String,
    val onHand: Double = 0.0,
    val ruleType: RuleType = RuleType.FIXED,
    val rate: Double = 1.0,
    val periodDays: Int = 7,
    val childFactor: Double = 1.0,
    val infantFactor: Double = 0.0,
    val waterRole: WaterRole = WaterRole.NONE,
    val manualTarget: Double? = null,      // non-null = target locked by user
    val excluded: Boolean = false,         // ignored in score and shopping list
    val hidden: Boolean = false,
    val isCustom: Boolean = false,
    val basis: Basis = Basis.CUSTOM,
    val scenario: Scenario = Scenario.BOTH,
    val location: String? = null,
    val expirationDate: Long? = null,      // epoch millis
    val weightGrams: Double? = null,
    val notes: String? = null,
    val photoUri: String? = null,
    val barcode: String? = null,
)

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val adults: Int = 2,
    val children: Int = 0,
    val infants: Int = 0,
    val devices: Int = 3,
    val planPreset: PlanPreset = PlanPreset.H72,
    val customPlanDays: Int = 14,
    val storedWaterDays: Int = 14,
)

@Entity(tableName = "pets")
data class PetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String = "dog"
)

/** A named snapshot of plan duration + household + stored-water days. */
@Entity(tableName = "plans")
data class PlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val planPreset: PlanPreset,
    val customPlanDays: Int,
    val storedWaterDays: Int,
    val adults: Int,
    val children: Int,
    val infants: Int,
    val devices: Int
)

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder, name")
    fun observeAll(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories") suspend fun all(): List<CategoryEntity>
    @Query("SELECT COUNT(*) FROM categories") suspend fun count(): Int
    @Insert suspend fun insert(c: CategoryEntity): Long
    @Query("DELETE FROM categories") suspend fun deleteAll()
}

@Dao
interface ItemDao {
    @Query("SELECT * FROM items WHERE hidden = 0 ORDER BY name")
    fun observeAll(): Flow<List<ItemEntity>>
    @Upsert suspend fun upsert(item: ItemEntity): Long
    @Insert suspend fun insertAll(items: List<ItemEntity>)
    @Delete suspend fun delete(item: ItemEntity)
    @Query("UPDATE items SET onHand = MAX(0, onHand + :delta) WHERE id = :id")
    suspend fun adjust(id: Long, delta: Double)
    @Query("DELETE FROM items WHERE isCustom = 0") suspend fun deleteSeeded()
    @Query("SELECT * FROM items WHERE hidden = 0") suspend fun allItems(): List<ItemEntity>
    @Query("SELECT * FROM items") suspend fun allItemsIncludingHidden(): List<ItemEntity>
    @Query("DELETE FROM items") suspend fun deleteAll()
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE id = 1") fun observe(): Flow<SettingsEntity?>
    @Query("SELECT * FROM settings WHERE id = 1") suspend fun get(): SettingsEntity?
    @Upsert suspend fun upsert(s: SettingsEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIfMissing(s: SettingsEntity)
}

@Dao
interface PetDao {
    @Query("SELECT * FROM pets") fun observeAll(): Flow<List<PetEntity>>
    @Query("SELECT * FROM pets") suspend fun all(): List<PetEntity>
    @Insert suspend fun insert(p: PetEntity): Long
    @Delete suspend fun delete(p: PetEntity)
    @Query("DELETE FROM pets") suspend fun deleteAll()
}

@Dao
interface PlanDao {
    @Query("SELECT * FROM plans ORDER BY name") fun observeAll(): Flow<List<PlanEntity>>
    @Query("SELECT * FROM plans") suspend fun all(): List<PlanEntity>
    @Insert suspend fun insert(p: PlanEntity): Long
    @Delete suspend fun delete(p: PlanEntity)
    @Query("DELETE FROM plans") suspend fun deleteAll()
}

@Database(
    entities = [CategoryEntity::class, ItemEntity::class, SettingsEntity::class, PetEntity::class, PlanEntity::class],
    version = 2, exportSchema = true
)
abstract class LockerDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun itemDao(): ItemDao
    abstract fun settingsDao(): SettingsDao
    abstract fun petDao(): PetDao
    abstract fun planDao(): PlanDao
}
