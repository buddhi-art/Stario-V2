package com.stario.launcher.controlpanel.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

internal object ControlPanelConfigSerializer : Serializer<ControlPanelConfig> {
    override val defaultValue: ControlPanelConfig = ControlPanelConfig()

    override suspend fun readFrom(input: InputStream): ControlPanelConfig {
        return try {
            val raw = input.readBytes().toString(StandardCharsets.UTF_8)
            if (raw.isBlank()) {
                return defaultValue
            }
            val json = JsonParser.parseString(raw).asJsonObject
            val active = parseTileList(json.getAsJsonArray("activeTiles"))
                .ifEmpty { QuickTileId.defaultActiveTiles }
            val activeSet = active.toSet()
            val available = parseTileList(json.getAsJsonArray("availableTiles"))
                .filterNot { it in activeSet }
                .ifEmpty { QuickTileId.entries.filterNot { it in activeSet } }

            ControlPanelConfig(
                schemaVersion = json.optInt("schemaVersion", 1),
                overlayEnabled = json.optBoolean("overlayEnabled", true),
                pullDownStyle = PanelPullDownStyle.fromKey(json.optString("pullDownStyle", "separate")),
                triggerSide = TriggerSide.fromKey(json.optString("triggerSide", "right")),
                triggerWidthFraction = json.optFloat("triggerWidthFraction", 0.48f).coerceIn(0.2f, 1.0f),
                triggerHeightDp = json.optInt("triggerHeightDp", 28).coerceIn(14, 56),
                extraDimIntensity = json.optInt("extraDimIntensity", 55).coerceIn(10, 95),
                redactLockscreenNotificationsWithPrivacy =
                    json.optBoolean("redactLockscreenNotificationsWithPrivacy", true),
                activeTiles = active,
                availableTiles = available,
                onboardingCompleted = json.optBoolean("onboardingCompleted", false)
            )
        } catch (t: Throwable) {
            throw CorruptionException("Cannot deserialize ControlPanelConfig", t)
        }
    }

    override suspend fun writeTo(t: ControlPanelConfig, output: OutputStream) {
        val json = JsonObject().apply {
            addProperty("schemaVersion", t.schemaVersion)
            addProperty("overlayEnabled", t.overlayEnabled)
            addProperty("pullDownStyle", t.pullDownStyle.key)
            addProperty("triggerSide", t.triggerSide.key)
            addProperty("triggerWidthFraction", t.triggerWidthFraction)
            addProperty("triggerHeightDp", t.triggerHeightDp)
            addProperty("extraDimIntensity", t.extraDimIntensity)
            addProperty("redactLockscreenNotificationsWithPrivacy", t.redactLockscreenNotificationsWithPrivacy)
            add("activeTiles", JsonArray().apply { t.activeTiles.forEach { add(it.key) } })
            add("availableTiles", JsonArray().apply { t.availableTiles.forEach { add(it.key) } })
            addProperty("onboardingCompleted", t.onboardingCompleted)
        }
        output.write(json.toString().toByteArray(StandardCharsets.UTF_8))
    }

    private fun parseTileList(array: JsonArray?): List<QuickTileId> {
        if (array == null) return emptyList()
        val seen = LinkedHashSet<QuickTileId>()
        for (element in array) {
            if (element != null && element.isJsonPrimitive) {
                val id = QuickTileId.fromKey(element.asString)
                if (id != null) {
                    seen.add(id)
                }
            }
        }
        return seen.toList()
    }

    private fun JsonObject.optInt(key: String, default: Int): Int {
        val el = get(key)
        return if (el != null && el.isJsonPrimitive) el.asInt else default
    }

    private fun JsonObject.optFloat(key: String, default: Float): Float {
        val el = get(key)
        return if (el != null && el.isJsonPrimitive) el.asFloat else default
    }

    private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean {
        val el = get(key)
        return if (el != null && el.isJsonPrimitive) el.asBoolean else default
    }

    private fun JsonObject.optString(key: String, default: String): String {
        val el = get(key)
        return if (el != null && el.isJsonPrimitive) el.asString else default
    }
}

class ControlPanelDataStore private constructor(context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedConfig: ControlPanelConfig = ControlPanelConfig()

    val currentConfig: ControlPanelConfig
        get() = cachedConfig

    private val store: DataStore<ControlPanelConfig> = DataStoreFactory.create(
        serializer = ControlPanelConfigSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { ControlPanelConfig() },
        scope = scope,
        produceFile = { File(context.filesDir, "datastore/control_panel_config.json") }
    )

    val configFlow: Flow<ControlPanelConfig> = store.data
        .catch { exception ->
            if (exception is IOException) {
                emit(ControlPanelConfig())
            } else {
                throw exception
            }
        }
        .onEach { cfg -> cachedConfig = cfg }

    init {
        scope.launch {
            configFlow.collect { cachedConfig = it }
        }
    }

    suspend fun update(transform: (ControlPanelConfig) -> ControlPanelConfig) {
        val updated = store.updateData(transform)
        cachedConfig = updated
    }

    suspend fun setTileOrder(active: List<QuickTileId>, available: List<QuickTileId>) {
        store.updateData { current ->
            current.copy(
                activeTiles = active.distinct(),
                availableTiles = available.distinct().filterNot { it in active }
            )
        }
    }

    suspend fun setPullDownStyle(style: PanelPullDownStyle) {
        store.updateData { it.copy(pullDownStyle = style) }
    }

    suspend fun setOverlayEnabled(enabled: Boolean) {
        store.updateData { it.copy(overlayEnabled = enabled) }
    }

    suspend fun setExtraDimIntensity(intensity: Int) {
        store.updateData { it.copy(extraDimIntensity = intensity.coerceIn(10, 95)) }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        store.updateData { it.copy(onboardingCompleted = completed) }
    }

    companion object {
        @Volatile
        private var instance: ControlPanelDataStore? = null

        fun getInstance(context: Context): ControlPanelDataStore {
            return instance ?: synchronized(this) {
                instance ?: ControlPanelDataStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
