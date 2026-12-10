package com.perekamlayar.app

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var btnRecord: MaterialButton
    private lateinit var btnPause: MaterialButton
    private lateinit var txtTimer: TextView
    private lateinit var txtStatus: TextView
    private lateinit var groupQuality: MaterialButtonToggleGroup
    private lateinit var groupFps: MaterialButtonToggleGroup
    private lateinit var switchMic: MaterialSwitch
    private lateinit var switchCountdown: MaterialSwitch
    private lateinit var txtEmpty: TextView
    private lateinit var adapter: RecordingsAdapter

    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var moveToBackWhenStarted = false
    private var lastStatus = RecorderState.status
    private var pendingDelete: Recording? = null

    private val ticker = object : Runnable {
        override fun run() {
            updateTimer()
            ui.postDelayed(this, 500)
        }
    }

    private val stateListener: () -> Unit = { onStateChanged() }

    // Hasil dialog sistem "Mulai merekam / mentransmisikan?"
    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, RecorderService::class.java)
                    .setAction(RecorderService.ACTION_START)
                    .putExtra(RecorderService.EXTRA_RESULT_CODE, result.resultCode)
                    .putExtra(RecorderService.EXTRA_DATA, data)
                moveToBackWhenStarted = true
                ContextCompat.startForegroundService(this, intent)
            } else {
                toast(R.string.msg_capture_denied)
            }
        }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.RECORD_AUDIO] == false) {
                switchMic.isChecked = false
                toast(R.string.msg_mic_denied)
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                result[Manifest.permission.WRITE_EXTERNAL_STORAGE] == false
            ) {
                toast(R.string.msg_storage_denied)
                return@registerForActivityResult
            }
            launchCapture()
        }

    private val deleteLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val target = pendingDelete
            pendingDelete = null
            if (result.resultCode == RESULT_OK) {
                // Android 10: setelah diberi izin, hapus ulang. Android 11+: sistem sudah menghapus.
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && target != null) {
                    try {
                        contentResolver.delete(target.uri, null, null)
                    } catch (_: Exception) {
                    }
                }
                toast(R.string.msg_deleted)
                loadRecordings()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        prefs = Prefs(this)
        btnRecord = findViewById(R.id.btnRecord)
        btnPause = findViewById(R.id.btnPause)
        txtTimer = findViewById(R.id.txtTimer)
        txtStatus = findViewById(R.id.txtStatus)
        groupQuality = findViewById(R.id.groupQuality)
        groupFps = findViewById(R.id.groupFps)
        switchMic = findViewById(R.id.switchMic)
        switchCountdown = findViewById(R.id.switchCountdown)
        txtEmpty = findViewById(R.id.txtEmpty)

        groupQuality.check(
            when (prefs.quality) {
                0 -> R.id.btnQ720
                2 -> R.id.btnQNative
                else -> R.id.btnQ1080
            }
        )
        groupQuality.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.quality = when (id) {
                R.id.btnQ720 -> 0
                R.id.btnQNative -> 2
                else -> 1
            }
        }

        groupFps.check(if (prefs.fps == 60) R.id.btnFps60 else R.id.btnFps30)
        groupFps.addOnButtonCheckedListener { _, id, checked ->
            if (checked) prefs.fps = if (id == R.id.btnFps60) 60 else 30
        }

        switchMic.isChecked = prefs.mic
        switchMic.setOnCheckedChangeListener { _, checked -> prefs.mic = checked }
        switchCountdown.isChecked = prefs.countdown
        switchCountdown.setOnCheckedChangeListener { _, checked -> prefs.countdown = checked }

        btnRecord.setOnClickListener {
            if (RecorderState.status == RecorderState.Status.IDLE) startFlow()
            else sendToService(RecorderService.ACTION_STOP)
        }
        btnPause.setOnClickListener {
            sendToService(
                if (RecorderState.status == RecorderState.Status.PAUSED) RecorderService.ACTION_RESUME
                else RecorderService.ACTION_PAUSE
            )
        }

        adapter = RecordingsAdapter(
            onOpen = ::openRecording,
            onShare = ::shareRecording,
            onDelete = ::confirmDelete,
        )
        findViewById<RecyclerView>(R.id.listRecordings).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            isNestedScrollingEnabled = false
        }
    }

    override fun onStart() {
        super.onStart()
        RecorderState.addListener(stateListener)
        lastStatus = RecorderState.status
        render()
        loadRecordings()
        ui.post(ticker)
    }

    override fun onStop() {
        RecorderState.removeListener(stateListener)
        ui.removeCallbacks(ticker)
        super.onStop()
    }

    // ---------------------------------------------------------------- rekam

    private fun startFlow() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !granted(Manifest.permission.POST_NOTIFICATIONS)
        ) needed += Manifest.permission.POST_NOTIFICATIONS
        if (prefs.mic && !granted(Manifest.permission.RECORD_AUDIO)) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            !granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        ) needed += Manifest.permission.WRITE_EXTERNAL_STORAGE

        if (needed.isEmpty()) launchCapture() else permissionLauncher.launch(needed.toTypedArray())
    }

    private fun launchCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        try {
            captureLauncher.launch(manager.createScreenCaptureIntent())
        } catch (e: ActivityNotFoundException) {
            toast(R.string.msg_not_supported)
        }
    }

    private fun sendToService(action: String) {
        try {
            startService(Intent(this, RecorderService::class.java).setAction(action))
        } catch (e: Exception) {
            toast(R.string.msg_action_failed)
        }
    }

    private fun onStateChanged() {
        val s = RecorderState.status
        if (s != RecorderState.Status.IDLE && moveToBackWhenStarted) {
            // Kembali ke layar utama HP agar pengguna bisa membuka aplikasi yang ingin direkam
            moveToBackWhenStarted = false
            moveTaskToBack(true)
        }
        if (s == RecorderState.Status.IDLE) {
            moveToBackWhenStarted = false
            if (lastStatus != RecorderState.Status.IDLE) ui.postDelayed({ loadRecordings() }, 700)
        }
        lastStatus = s
        render()
    }

    private fun render() {
        val s = RecorderState.status
        val idle = s == RecorderState.Status.IDLE
        btnRecord.text = getString(if (idle) R.string.btn_record else R.string.btn_stop)
        btnRecord.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (idle) R.color.record_red else R.color.stop_dark)
        )
        val active = s == RecorderState.Status.RECORDING || s == RecorderState.Status.PAUSED
        btnPause.visibility = if (active) View.VISIBLE else View.GONE
        btnPause.text = getString(
            if (s == RecorderState.Status.PAUSED) R.string.btn_resume else R.string.btn_pause
        )
        txtStatus.text = getString(
            when (s) {
                RecorderState.Status.IDLE -> R.string.status_idle
                RecorderState.Status.COUNTDOWN -> R.string.status_countdown
                RecorderState.Status.RECORDING -> R.string.status_recording
                RecorderState.Status.PAUSED -> R.string.status_paused
            }
        )
        setEnabledDeep(groupQuality, idle)
        setEnabledDeep(groupFps, idle)
        switchMic.isEnabled = idle
        switchCountdown.isEnabled = idle
        updateTimer()
    }

    private fun updateTimer() {
        txtTimer.text = formatDuration(RecorderState.elapsedMs())
    }

    private fun setEnabledDeep(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setEnabledDeep(view.getChildAt(i), enabled)
        }
    }

    // ---------------------------------------------------------------- daftar rekaman

    private fun loadRecordings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            !granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        ) {
            showRecordings(emptyList())
            return
        }
        val appContext = applicationContext
        io.execute {
            val items = try {
                RecordingsRepo.load(appContext)
            } catch (e: Exception) {
                emptyList()
            }
            ui.post { if (!isDestroyed) showRecordings(items) }
        }
    }

    private fun showRecordings(items: List<Recording>) {
        adapter.submit(items)
        txtEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openRecording(r: Recording) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(r.uri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast(R.string.msg_no_player)
        }
    }

    private fun shareRecording(r: Recording) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("video/mp4")
            .putExtra(Intent.EXTRA_STREAM, r.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, getString(R.string.share_title)))
    }

    private fun confirmDelete(r: Recording) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dlg_delete_title)
            .setMessage(getString(R.string.dlg_delete_msg, r.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteRecording(r) }
            .show()
    }

    private fun deleteRecording(r: Recording) {
        try {
            contentResolver.delete(r.uri, null, null)
            toast(R.string.msg_deleted)
            loadRecordings()
        } catch (e: SecurityException) {
            // File bukan milik aplikasi ini (mis. setelah instal ulang) -> minta izin ke sistem
            val sender = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    MediaStore.createDeleteRequest(contentResolver, listOf(r.uri)).intentSender
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException ->
                    e.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender != null) {
                pendingDelete = r
                deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
            } else {
                toast(R.string.msg_delete_failed)
            }
        }
    }

    // ---------------------------------------------------------------- util

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun toast(resId: Int) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()
    }
}
