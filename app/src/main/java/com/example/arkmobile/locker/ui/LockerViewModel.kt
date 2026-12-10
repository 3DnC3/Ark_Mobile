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

data class CategoryUi(
    val category: CategoryEntity,
    val items: List<ItemState>,
    val progress: Double,
    val hiddenItems: List<ItemState> = emptyList(),
)

data class LockerUiState(
    val settings: SettingsEntity,
    val planDays: Int,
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

    // Everything recalculates here whenever plan, household, items or filter change.
    private val combinedState: StateFlow<LockerUiState?> = combine(
        repo.items, repo.categories, repo.settings, scenarioFilter,
    ) { items, cats, settingsOrNull, filter ->
        val s = settingsOrNull ?: SettingsEntity()
        val days = TargetEngine.planDays(s)
        val ctx = PlanContext(
            days,
            s.storedWaterGallons,
            Household(s.adults, s.children, s.infants, s.pets),
            Weights(s.adultWeight, s.childWeight, s.infantWeight, s.petWeight),
        )
        val hasDependents = (s.adults + s.children + s.infants + s.pets) > 0
        val visible = items.filter { item ->
            val scenarioOk = (filter == null) || (item.scenario == Scenario.BOTH) || (item.scenario == filter)
            val dependentOk = hasDependents ||
                (item.waterRole == WaterRole.NONE &&
                    item.ruleType != RuleType.PER_ADULT_CHILD_PET &&
                    item.name != "Water Treatment System" &&
                    item.name != "Water treatment replacement cartridges")
            scenarioOk && dependentOk
        }
        val states = visible.map { TargetEngine.evaluate(it, ctx) }
        val byCat = states.groupBy { it.item.categoryId }
        LockerUiState(
            settings = s, planDays = days,
            categories = cats.map { c ->
                val list = byCat[c.id].orEmpty()
                CategoryUi(c, list, TargetEngine.readiness(list), list.filter { it.item.hidden })
            },
            readiness = TargetEngine.readiness(states),
            shoppingList = states.asSequence().filter { (!it.item.excluded) && (!it.item.hidden) && (it.shortfall > 0.0) }.sortedBy { it.ratio }.toList(),
            expiring = items.asSequence().filter { (!it.hidden) && it.expirationDate != null }.sortedBy { it.expirationDate }.toList(),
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
    fun setStoredWaterGallons(gallons: Double) = viewModelScope.launch {
        repo.saveSettings(settings().copy(storedWaterGallons = gallons.coerceAtLeast(0.0)))
    }
    fun setHousehold(adults: Int, children: Int, infants: Int, pets: Int) = viewModelScope.launch {
        repo.saveSettings(settings().copy(adults = adults, children = children, infants = infants, pets = pets))
    }
    fun setWeights(adult: Double, child: Double, infant: Double, pet: Double) = viewModelScope.launch {
        repo.saveSettings(
            settings().copy(
                adultWeight = adult.coerceIn(0.0, 10.0),
                childWeight = child.coerceIn(0.0, 10.0),
                infantWeight = infant.coerceIn(0.0, 10.0),
                petWeight = pet.coerceIn(0.0, 10.0),
            ),
        )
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
                adults = s.adults, children = s.children, infants = s.infants, pets = s.pets,
                adultWeight = s.adultWeight, childWeight = s.childWeight,
                infantWeight = s.infantWeight, petWeight = s.petWeight,
            )
        )
    }

    /** Apply a saved plan by writing it back through settings (single source of truth). */
    fun applyPlan(plan: PlanEntity) = viewModelScope.launch {
        repo.saveSettings(
            settings().copy(
                planPreset = plan.planPreset,
                customPlanDays = plan.customPlanDays,
                adults = plan.adults, children = plan.children,
                infants = plan.infants, pets = plan.pets,
                adultWeight = plan.adultWeight, childWeight = plan.childWeight,
                infantWeight = plan.infantWeight, petWeight = plan.petWeight,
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
    fun unhideItem(item: ItemEntity) = viewModelScope.launch { repo.saveItem(item.copy(hidden = false)) }

    /** Add a supply that is not on the preloaded list; optionally creates a new category. */
    fun addCustomItem(item: ItemEntity, newCategoryName: String?) = viewModelScope.launch {
        val catId = if (!newCategoryName.isNullOrBlank()) repo.addCategory(newCategoryName.trim()) else item.categoryId
        repo.saveItem(item.copy(categoryId = catId, isCustom = true, basis = Basis.CUSTOM))
    }
}
