package com.example.arkmobile.locker.data

import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** JSON snapshot of the whole locker database (for encrypted export/import). */
object LockerExportJson {

    fun build(
        categories: List<CategoryEntity>,
        items: List<ItemEntity>,
        settings: SettingsEntity,
        pets: List<PetEntity>,
        plans: List<PlanEntity>,
    ): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put(
            "categories",
            JSONArray().apply {
                categories.forEach { c ->
                    put(
                        JSONObject().apply {
                            put("id", c.id); put("name", c.name); put("isCustom", c.isCustom); put("sortOrder", c.sortOrder)
                        },
                    )
                }
            },
        )
        root.put("items", JSONArray().apply {
            items.forEach { i ->
                put(JSONObject().apply {
                    put("id", i.id); put("categoryId", i.categoryId); put("name", i.name); put("unit", i.unit)
                    put("onHand", i.onHand); put("ruleType", i.ruleType.name); put("rate", i.rate)
                    put("periodDays", i.periodDays); put("childFactor", i.childFactor); put("infantFactor", i.infantFactor)
                    put("waterRole", i.waterRole.name)
                    put("manualTarget", i.manualTarget ?: JSONObject.NULL)
                    put("excluded", i.excluded); put("hidden", i.hidden); put("isCustom", i.isCustom)
                    put("basis", i.basis.name); put("scenario", i.scenario.name)
                    put("location", i.location ?: JSONObject.NULL)
                    put("expirationDate", i.expirationDate ?: JSONObject.NULL)
                    put("weightGrams", i.weightGrams ?: JSONObject.NULL)
                    put("notes", i.notes ?: JSONObject.NULL)
                    put("photoUri", i.photoUri ?: JSONObject.NULL)
                    put("barcode", i.barcode ?: JSONObject.NULL)
                })
            }
        })
        root.put("settings", JSONObject().apply {
            put("adults", settings.adults); put("children", settings.children); put("infants", settings.infants)
            put("devices", settings.devices); put("planPreset", settings.planPreset.name)
            put("customPlanDays", settings.customPlanDays); put("storedWaterDays", settings.storedWaterDays)
        })
        root.put("pets", JSONArray().apply {
            pets.forEach { p -> put(JSONObject().apply { put("id", p.id); put("name", p.name); put("type", p.type) }) }
        })
        root.put("plans", JSONArray().apply {
            plans.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id); put("name", p.name); put("planPreset", p.planPreset.name)
                    put("customPlanDays", p.customPlanDays); put("storedWaterDays", p.storedWaterDays)
                    put("adults", p.adults); put("children", p.children); put("infants", p.infants); put("devices", p.devices)
                })
            }
        })
        return root.toString()
    }

    data class Snapshot(
        val categories: List<CategoryEntity>,
        val items: List<ItemEntity>,
        val settings: SettingsEntity,
        val pets: List<PetEntity>,
        val plans: List<PlanEntity>,
    )

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (isNull(key)) null else optDouble(key)

    fun parse(json: String): Snapshot {
        val root = JSONObject(json)
        val cats = mutableListOf<CategoryEntity>()
        val ca = root.getJSONArray("categories")
        for (i in 0 until ca.length()) {
            val o = ca.getJSONObject(i)
            cats += CategoryEntity(o.optLong("id"), o.getString("name"), o.optBoolean("isCustom"), o.optInt("sortOrder"))
        }
        val items = mutableListOf<ItemEntity>()
        val ia = root.getJSONArray("items")
        for (i in 0 until ia.length()) {
            val o = ia.getJSONObject(i)
            items += ItemEntity(
                id = o.optLong("id"),
                categoryId = o.getLong("categoryId"),
                name = o.getString("name"),
                unit = o.optString("unit", "each"),
                onHand = o.optDouble("onHand", 0.0),
                ruleType = runCatching { RuleType.valueOf(o.optString("ruleType", "FIXED")) }.getOrDefault(RuleType.FIXED),
                rate = o.optDouble("rate", 1.0),
                periodDays = o.optInt("periodDays", 7),
                childFactor = o.optDouble("childFactor", 1.0),
                infantFactor = o.optDouble("infantFactor", 0.0),
                waterRole = runCatching { WaterRole.valueOf(o.optString("waterRole", "NONE")) }.getOrDefault(WaterRole.NONE),
                manualTarget = o.optNullableDouble("manualTarget"),
                excluded = o.optBoolean("excluded"),
                hidden = o.optBoolean("hidden"),
                isCustom = o.optBoolean("isCustom"),
                basis = runCatching { Basis.valueOf(o.optString("basis", "CUSTOM")) }.getOrDefault(Basis.CUSTOM),
                scenario = runCatching { Scenario.valueOf(o.optString("scenario", "BOTH")) }.getOrDefault(Scenario.BOTH),
                location = if (o.isNull("location")) null else o.optString("location").takeIf { it.isNotEmpty() },
                expirationDate = if (o.isNull("expirationDate")) null else o.optLong("expirationDate"),
                weightGrams = o.optNullableDouble("weightGrams"),
                notes = if (o.isNull("notes")) null else o.optString("notes").takeIf { it.isNotEmpty() },
                photoUri = if (o.isNull("photoUri")) null else o.optString("photoUri").takeIf { it.isNotEmpty() },
                barcode = if (o.isNull("barcode")) null else o.optString("barcode").takeIf { it.isNotEmpty() },
            )
        }
        val so = root.getJSONObject("settings")
        val settings = SettingsEntity(
            adults = so.optInt("adults", 2), children = so.optInt("children", 0), infants = so.optInt("infants", 0),
            devices = so.optInt("devices", 3),
            planPreset = runCatching { PlanPreset.valueOf(so.optString("planPreset", "H72")) }.getOrDefault(PlanPreset.H72),
            customPlanDays = so.optInt("customPlanDays", 14), storedWaterDays = so.optInt("storedWaterDays", 14),
        )
        val pets = mutableListOf<PetEntity>()
        val pa = root.optJSONArray("pets") ?: JSONArray()
        for (i in 0 until pa.length()) {
            val o = pa.getJSONObject(i)
            pets += PetEntity(o.optLong("id"), o.getString("name"), o.optString("type", "dog"))
        }
        val plans = mutableListOf<PlanEntity>()
        val pla = root.optJSONArray("plans") ?: JSONArray()
        for (i in 0 until pla.length()) {
            val o = pla.getJSONObject(i)
            plans += PlanEntity(
                id = o.optLong("id"), name = o.optString("name", "Plan"),
                planPreset = runCatching { PlanPreset.valueOf(o.optString("planPreset", "H72")) }.getOrDefault(PlanPreset.H72),
                customPlanDays = o.optInt("customPlanDays", 14), storedWaterDays = o.optInt("storedWaterDays", 14),
                adults = o.optInt("adults", 2), children = o.optInt("children", 0),
                infants = o.optInt("infants", 0), devices = o.optInt("devices", 3),
            )
        }
        return Snapshot(cats, items, settings, pets, plans)
    }
}

/** AES-256-GCM with PBKDF2 password key. File format: magic(4) + salt(16) + iv(12) + ciphertext. */
object LockerCrypto {
    private val MAGIC = byteArrayOf('L'.code.toByte(), 'R'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val ITERATIONS = 120_000

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    fun encrypt(plain: String, password: String): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        return MAGIC + salt + iv + cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
    }

    fun decrypt(bytes: ByteArray, password: String): String {
        require((bytes.size > (MAGIC.size + SALT_LEN + IV_LEN)) && bytes.copyOfRange(0, 4).contentEquals(MAGIC)) {
            "Not a Locker export file"
        }
        val salt = bytes.copyOfRange(4, 4 + SALT_LEN)
        val iv = bytes.copyOfRange(4 + SALT_LEN, 4 + SALT_LEN + IV_LEN)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        return cipher.doFinal(bytes, 4 + SALT_LEN + IV_LEN, bytes.size - 4 - SALT_LEN - IV_LEN)
            .toString(StandardCharsets.UTF_8)
    }
}
