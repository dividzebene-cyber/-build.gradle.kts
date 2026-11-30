
package com.zenderx.app

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.p2p.*
import android.os.*
import android.provider.MediaStore
import android.view.View
import android.widget.*
import java.io.*
import java.net.*
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var btnSend: Button
    private lateinit var btnReceive: Button
    private lateinit var lvPeers: ListView
    private lateinit var progressBar: ProgressBar

    private var wifiManager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var receiverRegistered = false

    private val executor = Executors.newCachedThreadPool()
    private val handler = Handler(Looper.getMainLooper())

    private val peers = mutableListOf<WifiP2pDevice>()
    private lateinit var adapter: ArrayAdapter<String>

    private var connectedInfo: WifiP2pInfo? = null
    private var selectedFile: Uri? = null

    private val port = 8988
    private var serverSocket: ServerSocket? = null
    private var isReceiving = false

    private val filePicker =
        registerForActivityResult(
            android.app.ActivityResultContracts
                .StartActivityForResult()
        ) { result ->

            if (result.resultCode == RESULT_OK) {
                selectedFile = result.data?.data

                if (selectedFile != null) {
                    status("ፋይሉ ተመርጧል።")
                    sendFile()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            setContentView(R.layout.activity_main)

            initializeViews()
            initializeWiFiDirect()
            setupButtons()
            setupPeerList()

            status("ZenderX ዝግጁ ነው።")

            checkPermissions()

        } catch (e: Exception) {
            android.util.Log.e(
                "ZenderX",
                "Startup error",
                e
            )

            Toast.makeText(
                this,
                "App Error: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun initializeViews() {
        tvStatus = findViewById(R.id.tvStatus)
        btnSend = findViewById(R.id.btnSend)
        btnReceive = findViewById(R.id.btnReceive)
        lvPeers = findViewById(R.id.lvPeers)
        progressBar = findViewById(R.id.progressBar)

        progressBar.visibility = View.GONE

        adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            mutableListOf()
        )

        lvPeers.adapter = adapter
    }

    private fun initializeWiFiDirect() {

        wifiManager =
            getSystemService(Context.WIFI_P2P_SERVICE)
                    as? WifiP2pManager
                ?: throw IllegalStateException(
                    "WiFi Direct not supported"
                )

        channel = wifiManager?.initialize(
            this,
            mainLooper,
            null
        )

        if (channel == null) {
            throw IllegalStateException(
                "WiFi Direct initialization failed"
            )
        }

        createReceiver()
    }

    private fun createReceiver() {

        receiver = object : BroadcastReceiver() {

            override fun onReceive(
                context: Context?,
                intent: Intent?
            ) {

                try {
                    when (intent?.action) {

                        WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {

                            val state = intent.getIntExtra(
                                WifiP2pManager.EXTRA_WIFI_STATE,
                                -1
                            )

                            if (state ==
                                WifiP2pManager.WIFI_P2P_STATE_ENABLED
                            ) {
                                status("WiFi Direct በርቷል።")
                            } else {
                                status("WiFi Direct ጠፍቷል።")
                            }
                        }

                        WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                            discoverPeers()
                        }

                        WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                            requestConnectionInfo()
                        }

                        WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                            status("Device information updated")
                        }
                    }

                } catch (e: Exception) {
                    android.util.Log.e(
                        "ZenderX",
                        "Receiver error",
                        e
                    )
                }
            }
        }
    }

    private fun registerSafeReceiver() {

        if (receiverRegistered || receiver == null) return

        val filter = IntentFilter().apply {
            addAction(
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION
            )
            addAction(
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION
            )
            addAction(
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION
            )
            addAction(
                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION
            )
        }

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(
                receiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED
            )
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }

        receiverRegistered = true
    }

    private fun checkPermissions() {

        val permissions = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= 33) {

            permissions.add(
                Manifest.permission.NEARBY_WIFI_DEVICES
            )

        } else {

            permissions.add(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        val missing = permissions.filter {
            checkSelfPermission(it) !=
                    PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {

            requestPermissions(
                missing.toTypedArray(),
                100
            )

        } else {

            registerSafeReceiver()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == 100) {

            if (grantResults.isNotEmpty() &&
                grantResults.all {
                    it == PackageManager.PERMISSION_GRANTED
                }
            ) {

                registerSafeReceiver()
                status("Permissions granted")

            } else {

                status("Permission አልተፈቀደም።")
            }
        }
    }

    private fun setupButtons() {

        btnReceive.setOnClickListener {

            if (!hasWifiPermission()) {
                checkPermissions()
                return@setOnClickListener
            }

            discoverPeers()
        }

        btnSend.setOnClickListener {

            if (!hasWifiPermission()) {
                checkPermissions()
                return@setOnClickListener
            }

            if (connectedInfo == null) {
                status("መጀመሪያ ከሌላ ስልክ ጋር ተገናኝ።")
                return@setOnClickListener
            }

            openFilePicker()
        }
    }

    private fun hasWifiPermission(): Boolean {

        val permission =
            if (Build.VERSION.SDK_INT >= 33) {
                Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                Manifest.permission.ACCESS_FINE_LOCATION
            }

        return checkSelfPermission(permission) ==
                PackageManager.PERMISSION_GRANTED
    }

    private fun setupPeerList() {

        lvPeers.setOnItemClickListener { _, _, position, _ ->

            try {

                val device = peers.getOrNull(position)
                    ?: return@setOnItemClickListener

                connectPeer(device)

            } catch (e: Exception) {
                status("Connection error: ${e.message}")
            }
        }
    }

    private fun discoverPeers() {

        if (!hasWifiPermission()) return

        try {

            wifiManager?.discoverPeers(
                channel,
                object : WifiP2pManager.ActionListener {

                    override fun onSuccess() {
                        status("Nearby devices እየፈለግን ነው...")
                    }

                    override fun onFailure(reason: Int) {
                        status("Discovery failed: $reason")
                    }
                }
            )

        } catch (e: SecurityException) {
            status("WiFi permission missing")
        }
    }

    private fun requestPeers() {

        if (!hasWifiPermission()) return

        try {

            wifiManager?.requestPeers(channel) { deviceList ->

                peers.clear()
                peers.addAll(deviceList.deviceList)

                adapter.clear()

                peers.forEach {
                    adapter.add(
                        "${it.deviceName}\n${it.deviceAddress}"
                    )
                }

                adapter.notifyDataSetChanged()

                status("${peers.size} devices found")
            }

        } catch (e: Exception) {
            status("Peer error: ${e.message}")
        }
    }

    private fun connectPeer(device: WifiP2pDevice) {

        if (!hasWifiPermission()) return

        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
        }

        try {

            wifiManager?.connect(
                channel,
                config,
                object : WifiP2pManager.ActionListener {

                    override fun onSuccess() {
                        status("Connecting to ${device.deviceName}")
                    }

                    override fun onFailure(reason: Int) {
                        status("Connection failed: $reason")
                    }
                }
            )

        } catch (e: Exception) {
            status("Connect error: ${e.message}")
        }
    }

    private fun requestConnectionInfo() {

        if (!hasWifiPermission()) return

        try {

            wifiManager?.requestConnectionInfo(
                channel
            ) { info ->

                connectedInfo = info

                if (info.groupFormed) {

                    status("Device connected successfully")

                    if (info.isGroupOwner) {
                        startServer()
                    } else {
                        status("Connected. Ready to send.")
                    }

                } else {

                    connectedInfo = null
                    status("Waiting for connection...")
                }
            }

        } catch (e: Exception) {
            status("Connection information error")
        }
    }

    // SERVER: Group Owner receives files

    private fun startServer() {

        if (isReceiving) return

        isReceiving = true

        executor.execute {

            try {

                serverSocket = ServerSocket(port)

                while (!Thread.currentThread().isInterrupted) {

                    val socket = serverSocket!!.accept()

                    executor.execute {
                        receiveFile(socket)
                    }
                }

            } catch (e: Exception) {

                android.util.Log.e(
                    "ZenderX",
                    "Server error",
                    e
                )

            } finally {
                isReceiving = false
            }
        }
    }

    // CLIENT: Sends file to Group Owner

    private fun sendFile() {

        val uri = selectedFile ?: return
        val info = connectedInfo ?: return

        if (info.isGroupOwner) {
            status("የGroup Owner ስልክ በዚህ ሁኔታ መላኪያ አይደለም።")
            return
        }

        progress(true)

        executor.execute {

            try {

                val address = info.groupOwnerAddress
                    ?: throw IOException("Server address missing")

                val name = getFileName(uri)
                val size = contentResolver
                    .openAssetFileDescriptor(uri, "r")
                    ?.use { it.length }
                    ?: -1L

                if (size < 0) {
                    throw IOException("Cannot read file size")
                }

                Socket().use { socket ->

                    socket.connect(
                        InetSocketAddress(address, port),
                        15000
                    )

                    socket.soTimeout = 30000

                    DataOutputStream(
                        BufferedOutputStream(socket.getOutputStream())
                    ).use { output ->

                        output.writeUTF(name)
                        output.writeLong(size)

                        contentResolver.openInputStream(uri).use { input ->

                            if (input == null) {
                                throw IOException("Cannot open file")
                            }

                            val buffer = ByteArray(64 * 1024)
                            var count: Int
                            var sent = 0L

                            while (input.read(buffer).also {
                                    count = it
                                } != -1) {

                                output.write(buffer, 0, count)
                                sent += count

                                val percent =
                                    (sent * 100 / size).toInt()

                                handler.post {
                                    progressBar.progress = percent
                                }
                            }

                            output.flush()
                        }
                    }
                }

                status("ፋይሉ በተሳካ ሁኔታ ተልኳል።")

            } catch (e: Exception) {

                status("Send failed: ${e.message}")

                android.util.Log.e(
                    "ZenderX",
                    "Send error",
                    e
                )

            } finally {
                progress(false)
            }
        }
    }

    // RECEIVER: Saves file into Downloads

    private fun receiveFile(socket: Socket) {

        try {

            socket.use {

                val input = DataInputStream(
                    BufferedInputStream(it.getInputStream())
                )

                val name = input.readUTF()
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .take(120)

                val size = input.readLong()

                if (size < 0 || size > 2L * 1024 * 1024 * 1024) {
                    throw IOException("Invalid file size")
                }

                val values = ContentValues().apply {

                    put(
                        MediaStore.Downloads.DISPLAY_NAME,
                        name.ifBlank { "received_file" }
                    )

                    put(
                        MediaStore.Downloads.MIME_TYPE,
                        "application/octet-stream"
                    )

                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/ZenderX"
                    )

                    put(
                        MediaStore.Downloads.IS_PENDING,
                        1
                    )
                }

                val resolver = contentResolver

                val collection =
                    MediaStore.Downloads.getContentUri(
                        MediaStore.VOLUME_EXTERNAL_PRIMARY
                    )

                val uri = resolver.insert(
                    collection,
                    values
                ) ?: throw IOException("Cannot create download")

                try {

                    resolver.openOutputStream(uri, "w").use { output ->

                        if (output == null) {
                            throw IOException("Cannot open output")
                        }

                        val buffer = ByteArray(64 * 1024)
                        var remaining = size

                        while (remaining > 0) {

                            val count = input.read(
                                buffer,
                                0,
                                minOf(buffer.size.toLong(), remaining).toInt()
                            )

                            if (count == -1) {
                                throw EOFException("Incomplete file")
                            }

                            output.write(buffer, 0, count)
                            remaining -= count
                        }

                        output.flush()
                    }

                    values.clear()

                    values.put(
                        MediaStore.Downloads.IS_PENDING,
                        0
                    )

                    resolver.update(uri, values, null, null)

                    status("ፋይሉ Downloads/ZenderX ውስጥ ተቀምጧል።")

                } catch (e: Exception) {

                    resolver.delete(uri, null, null)
                    throw e
                }
            }

        } catch (e: Exception) {

            status("Receive failed: ${e.message}")

            android.util.Log.e(
                "ZenderX",
                "Receive error",
                e
            )
        }
    }

    private fun getFileName(uri: Uri): String {

        var name = "file_${System.currentTimeMillis()}"

        contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->

            if (cursor.moveToFirst()) {
                name = cursor.getString(0) ?: name
            }
        }

        return name
    }

    private fun openFilePicker() {

        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }

        filePicker.launch(intent)
    }

    private fun status(message: String) {

        if (Looper.myLooper() == Looper.getMainLooper()) {

            if (::tvStatus.isInitialized) {
                tvStatus.text = message
            }

        } else {

            handler.post {
                if (::tvStatus.isInitialized) {
                    tvStatus.text = message
                }
            }
        }
    }

    private fun progress(show: Boolean) {

        handler.post {

            if (::progressBar.isInitialized) {

                progressBar.visibility =
                    if (show) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onResume() {
        super.onResume()

        try {
            if (hasWifiPermission()) {
                registerSafeReceiver()
            }
        } catch (e: Exception) {
            android.util.Log.e("ZenderX", "Resume error", e)
        }
    }

    override fun onPause() {
        super.onPause()

        try {
            if (receiverRegistered) {
                unregisterReceiver(receiver)
                receiverRegistered = false
            }
        } catch (e: Exception) {
            android.util.Log.e("ZenderX", "Unregister error", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()

        try {
            serverSocket?.close()
            executor.shutdownNow()

            if (receiverRegistered) {
                unregisterReceiver(receiver)
                receiverRegistered = false
            }

        } catch (e: Exception) {
            android.util.Log.e("ZenderX", "Destroy error", e)
        }
    }
}
