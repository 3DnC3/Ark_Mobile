package com.example.arkmobile.shared.offline

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.arkmobile.shared.onUi
import com.juul.kable.Peripheral
import com.juul.kable.Scanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.meshtastic.proto.Channel
import org.meshtastic.proto.NodeInfo
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ChannelIndex
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.NodeChange
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.storage.sqldelight.AndroidContextHolder
import org.meshtastic.sdk.storage.sqldelight.SqlDelightStorageProvider
import org.meshtastic.sdk.transport.ble.BleConstants
import org.meshtastic.sdk.transport.ble.BleTransport

private class AndroidRadio(
    private val appContext: Context,
    private val model: CommsModel,
) : CommsBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ads = LinkedHashMap<String, com.juul.kable.Advertisement>()
    private var scanJob: Job? = null
    private var sessionJob: Job? = null
    private var client: RadioClient? = null
    private var selfNode = 0

    override fun start() {
        if (!bluetoothGranted()) {
            onUi { model.detail = "Bluetooth permission is required." }
            return
        }
        if (scanJob?.isActive == true || sessionJob?.isActive == true) return
        onUi {
            model.detail = "Scanning for radios."
            model.connected = false
        }
        scanJob = scope.launch {
            try {
                val scanner = Scanner {
                    filters { match { services = listOf(BleConstants.MESH_SERVICE_UUID) } }
                }
                scanner.advertisements.collect { advertisement ->
                    val address = advertisement.identifier
                    ads[address] = advertisement
                    val name = advertisement.name?.takeIf { it.isNotBlank() } ?: "Meshtastic"
                    onUi {
                        model.radios.removeAll { it.address == address }
                        model.radios.add(RadioRow(address, name))
                    }
                }
            } catch (error: Exception) {
                onUi { model.detail = error.message ?: "Bluetooth scan failed" }
            }
        }
    }

    override fun stop() {
        scanJob?.cancel()
        scanJob = null
        scope.launch {
            sessionJob?.cancelAndJoin()
            runCatching { client?.disconnect() }
            client = null
            onUi { model.connected = false; model.detail = "Disconnected" }
        }
    }

    override fun connect(address: String) {
        val advertisement = ads[address] ?: return
        scanJob?.cancel()
        scanJob = null
        val name = advertisement.name?.takeIf { it.isNotBlank() } ?: "Meshtastic"
        onUi { model.detail = "Connecting to $name" }
        sessionJob = scope.launch {
            AndroidContextHolder.context = appContext
            val peripheral = Peripheral(advertisement) {}
            val transport = BleTransport(peripheral, address)
            val radio = RadioClient.Builder()
                .transport(transport)
                .storage(SqlDelightStorageProvider(baseDir = java.io.File(appContext.filesDir, "mesh-sdk").absolutePath))
                .build()
            client = radio
            launch { radio.connection.collect { state -> onConnection(state, name) } }
            launch { radio.nodes.collect { change -> onNodes(change) } }
            launch { radio.ownNode.collect { info -> onOwn(info) } }
            launch { radio.channels.collect { } }
            try {
                radio.connect()
                kotlinx.coroutines.awaitCancellation()
            } catch (error: Exception) {
                onUi { model.detail = error.message ?: "Connection failed"; model.connected = false }
            } finally {
                if (client === radio) client = null
                runCatching { radio.disconnect() }
                runCatching { peripheral.close() }
            }
        }
    }

    override fun disconnect() {
        stop()
    }

    override fun saveNames(longName: String, shortName: String): String? = runBlocking(Dispatchers.IO) {
        val long = longName.trim()
        val short = shortName.trim()
        if (long.isEmpty()) return@runBlocking "Enter a long name."
        if (long.length > 24) return@runBlocking "Long name must be 24 characters or fewer."
        if (short.isEmpty()) return@runBlocking "Enter a short name."
        if (short.length > 4) return@runBlocking "Short name must be 4 characters or fewer."
        val radio = client ?: return@runBlocking "Connect a radio before changing its name."
        val existing = radio.ownNode.value?.user ?: return@runBlocking "The radio has not reported its user record yet."
        val updated = existing.newBuilder().apply {
            long_name = long
            short_name = short
        }.build()
        when (radio.admin.setOwner(updated)) {
            is AdminResult.Success -> {
                onUi { model.longName = long; model.shortName = short }
                null
            }
            else -> "The radio rejected the name."
        }
    }

    override fun send(node: Int?, text: String): String? = runBlocking(Dispatchers.IO) {
        val body = text.trim()
        if (body.isEmpty()) return@runBlocking null
        if (body.encodeToByteArray().size > 233) return@runBlocking "That message is longer than 233 bytes."
        val radio = client ?: return@runBlocking "The radio is not connected."
        val destination = node ?: return@runBlocking "Choose a person to message."
        return@runBlocking try {
            radio.sendText(body, NodeId(destination), ChannelIndex(0), 0)
            onUi { model.lines.add(body) }
            null
        } catch (error: Exception) {
            error.message ?: "The message was not sent."
        }
    }

    private fun onConnection(state: ConnectionState, name: String) {
        onUi {
            model.connected = state == ConnectionState.Connected
            model.detail = when (state) {
                ConnectionState.Connected -> "Connected to $name"
                is ConnectionState.Connecting -> "Connecting to $name"
                is ConnectionState.Configuring -> "Reading the radio configuration"
                is ConnectionState.Reconnecting -> "Reconnecting to $name"
                ConnectionState.Disconnected -> "Disconnected from $name"
            }
        }
    }

    private fun onNodes(change: NodeChange) {
        val rows = when (change) {
            is NodeChange.Snapshot -> change.nodes.values.map { it.toRow() }
            is NodeChange.Added -> listOf(change.node.toRow())
            is NodeChange.Updated -> listOf(change.node.toRow())
            else -> emptyList()
        }
        if (rows.isEmpty() && change !is NodeChange.Snapshot) return
        onUi {
            if (change is NodeChange.Snapshot) model.nodes.clear()
            rows.forEach { row ->
                model.nodes.removeAll { it.id == row.id }
                if (row.id != selfNode) model.nodes.add(row)
            }
        }
    }

    private fun onOwn(info: NodeInfo?) {
        if (info == null) return
        selfNode = info.num
        onUi {
            model.longName = info.user?.long_name.orEmpty()
            model.shortName = info.user?.short_name.orEmpty()
        }
    }

    private fun NodeInfo.toRow(): MeshNodeRow {
        val long = user?.long_name?.takeIf { it.isNotBlank() } ?: "!%08x".format(num.toLong() and 0xFFFFFFFFL)
        val short = user?.short_name?.takeIf { it.isNotBlank() }
        return MeshNodeRow(num, if (short == null) long else "$long ($short)")
    }

    private fun bluetoothGranted(): Boolean {
        val needed = if (Build.VERSION.SDK_INT >= 31) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            listOf(Manifest.permission.BLUETOOTH, Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return needed.all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}

private fun missingBluetooth(context: Context): Array<String> {
    val needed = if (Build.VERSION.SDK_INT >= 31) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.BLUETOOTH, Manifest.permission.ACCESS_FINE_LOCATION)
    }
    return needed.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }.toTypedArray()
}

@Composable
actual fun rememberComms(): CommsModel {
    val context = LocalContext.current
    val model = remember(context) { CommsModel() }
    val radio = remember(context) { AndroidRadio(context.applicationContext, model) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) radio.start() else model.detail = "Bluetooth permission is required."
    }
    SideEffect {
        model.bridge = radio
        model.requestPermission = {
            val missing = missingBluetooth(context)
            if (missing.isEmpty()) radio.start() else launcher.launch(missing)
        }
    }
    return model
}
