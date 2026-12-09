package com.example.arkmobile.locker.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.arkmobile.locker.data.*
import com.example.arkmobile.locker.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class CategoryUi(val category: CategoryEntity, val items: List<ItemState>, val progress: Double)

data class LockerUiState(
    val settings: SettingsEntity,
    val planDays: Int,
    val pets: List<PetEntity>,
    val categories: List<CategoryUi>,
    val readiness: Double,
    val shoppingList: List<ItemState>,
    val expiring: List<ItemEntity>,
    val waterCoverage: WaterCoverage?,
    val scenarioFilter: Scenario?,
    val plans: List<PlanEntity> = emptyList(),
)

@HiltViewModel
class LockerViewModel @Inject constructor(private val repo: LockerRepository) : ViewModel() {

    private val scenarioFilter = MutableStateFlow<Scenario?>(null)

    init { viewModelScope.launch { repo.seedIfNeeded() } }

    // Everything recalculates here whenever plan, household, pets, items or filter change.
    private val combinedState: StateFlow<LockerUiState?> = combine(
        repo.items, repo.categories, repo.settings, repo.pets, scenarioFilter,
    ) { items, cats, settingsOrNull, pets, filter ->
        val s = settingsOrNull ?: SettingsEntity()
        val days = TargetEngine.planDays(s)
        val ctx = PlanContext(days, s.storedWaterDays, Household(s.adults, s.children, s.infants, pets.size, s.devices))
        val visible = items.filter { ((filter == null) || (it.scenario == Scenario.BOTH) || (it.scenario == filter)) }
        val states = visible.map { TargetEngine.evaluate(it, ctx) }
        val byCat = states.groupBy { it.item.categoryId }
        LockerUiState(
            settings = s, planDays = days, pets = pets,
            categories = cats.map { c ->
                val list = byCat[c.id].orEmpty()
                CategoryUi(c, list, TargetEngine.readiness(list))
            },
            readiness = TargetEngine.readiness(states),
            shoppingList = states.asSequence().filter { (!it.item.excluded) && (it.shortfall > 0.0) }.sortedBy { it.ratio }.toList(),
            expiring = items.asSequence().filter { it.expirationDate != null }.sortedBy { it.expirationDate }.toList(),
            waterCoverage = TargetEngine.waterCoverage(states),
            scenarioFilter = filter,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val state: StateFlow<LockerUiState?> = combine(combinedState, repo.plans) { s, plans ->
        s?.copy(plans = plans)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private fun settings() = state.value?.settings ?: SettingsEntity()

    fun selectPlan(p: PlanPreset) = viewModelScope.launch { repo.saveSettings(settings().copy(planPreset = p)) }
    fun setCustomDays(d: Int) = viewModelScope.launch {
        repo.saveSettings(settings().copy(planPreset = PlanPreset.CUSTOM, customPlanDays = d.coerceAtLeast(1)))
    }
    fun setStoredWaterDays(d: Int) = viewModelScope.launch { repo.saveSettings(settings().copy(storedWaterDays = d.coerceAtLeast(0))) }
    fun setHousehold(adults: Int, children: Int, infants: Int, devices: Int) = viewModelScope.launch {
        repo.saveSettings(settings().copy(adults = adults, children = children, infants = infants, devices = devices))
    }
    fun setScenarioFilter(s: Scenario?) { scenarioFilter.value = s }

    /** Snapshot the current duration/household/stored-water settings as a named plan. */
    fun saveCurrentPlan(name: String) = viewModelScope.launch {
        val s = settings()
        repo.savePlan(
            PlanEntity(
                name = name.trim(),
                planPreset = s.planPreset,
                customPlanDays = s.customPlanDays,
                storedWaterDays = s.storedWaterDays,
                adults = s.adults, children = s.children, infants = s.infants, devices = s.devices,
            )
        )
    }

    /** Apply a saved plan by writing it back through settings (single source of truth). */
    fun applyPlan(plan: PlanEntity) = viewModelScope.launch {
        repo.saveSettings(
            settings().copy(
                planPreset = plan.planPreset,
                customPlanDays = plan.customPlanDays,
                storedWaterDays = plan.storedWaterDays,
                adults = plan.adults, children = plan.children,
                infants = plan.infants, devices = plan.devices,
            )
        )
    }

    fun deletePlan(plan: PlanEntity) = viewModelScope.launch { repo.deletePlan(plan) }

    suspend fun buildExport(password: String): ByteArray =
        withContext(Dispatchers.IO) { repo.exportEncrypted(password) }

    fun importEncrypted(bytes: ByteArray, password: String, onResult: (Boolean) -> Unit) =
        viewModelScope.launch(Dispatchers.IO) {
            val ok = repo.importEncrypted(bytes, password)
            withContext(Dispatchers.Main) { onResult(ok) }
        }
    fun adjust(id: Long, delta: Double) = viewModelScope.launch { repo.adjust(id, delta) }
    fun saveItem(item: ItemEntity) = viewModelScope.launch { repo.saveItem(item) }
    fun deleteItem(item: ItemEntity) = viewModelScope.launch { repo.deleteItem(item) }
    fun resetToDefaults() = viewModelScope.launch { repo.resetToDefaults() }
    fun addPet(name: String, type: String) = viewModelScope.launch { repo.addPet(PetEntity(name = name, type = type)) }
    fun removePet(p: PetEntity) = viewModelScope.launch { repo.removePet(p) }

    /** Add a supply that is not on the preloaded list; optionally creates a new category. */
    fun addCustomItem(item: ItemEntity, newCategoryName: String?) = viewModelScope.launch {
        val catId = if (!newCategoryName.isNullOrBlank()) repo.addCategory(newCategoryName.trim()) else item.categoryId
        repo.saveItem(item.copy(categoryId = catId, isCustom = true, basis = Basis.CUSTOM))
    }
}
