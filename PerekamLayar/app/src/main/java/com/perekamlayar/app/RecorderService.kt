package com.perekamlayar.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Foreground service yang merekam layar memakai MediaProjection + MediaRecorder.
 * Hasil disimpan sebagai MP4 (H.264, suara AAC opsional) di Movies/PerekamLayar.
 */
class RecorderService : Service() {

    companion object {
        private const val TAG = "RecorderService"
        const val ACTION_START = "com.perekamlayar.app.START"
        const val ACTION_STOP = "com.perekamlayar.app.STOP"
        const val ACTION_PAUSE = "com.perekamlayar.app.PAUSE"
        const val ACTION_RESUME = "com.perekamlayar.app.RESUME"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"

        private const val CHANNEL_ID = "recording"
        private const val NOTIF_ID = 1001
        private const val COUNTDOWN_SECONDS = 3
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private var outputFile: File? = null
    private var micEnabled = false

    private val handler = Handler(Looper.getMainLooper())
    private var countdownRunnable: Runnable? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        // Dipanggil bila pengguna menghentikan berbagi layar dari sistem (mis. chip status bar Android 14+)
        override fun onStop() {
            handler.post { stopRecording() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> stopRecording()
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            else -> if (projection == null) finishService()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (recorder != null || projection != null) stopRecording()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- start

    private fun handleStart(intent: Intent) {
        if (projection != null) return

        val prefs = Prefs(this)
        micEnabled = prefs.mic && ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        createChannel()
        val notification = buildNotification(getString(R.string.notif_preparing), recordingActions = false)

        // Wajib memanggil startForeground SEBELUM getMediaProjection (Android 14+)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                if (micEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(NOTIF_ID, notification, type)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground gagal", e)
            toast(getString(R.string.msg_start_failed, e.message ?: "-"))
            finishService()
            return
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        val manager = getSystemService(MediaProjectionManager::class.java)
        val mp = try {
            if (data != null) manager.getMediaProjection(resultCode, data) else null
        } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection gagal", e)
            null
        }
        if (mp == null) {
            toast(getString(R.string.msg_start_failed, "MediaProjection"))
            finishService()
            return
        }
        mp.registerCallback(projectionCallback, handler)
        projection = mp

        if (prefs.countdown) startCountdown() else beginCapture()
    }

    private fun startCountdown() {
        RecorderState.onCountdown()
        var remaining = COUNTDOWN_SECONDS
        val runnable = object : Runnable {
            override fun run() {
                if (projection == null) return
                if (remaining <= 0) {
                    countdownRunnable = null
                    beginCapture()
                    return
                }
                notifyText(getString(R.string.notif_countdown, remaining))
                remaining--
                handler.postDelayed(this, 1000)
            }
        }
        countdownRunnable = runnable
        handler.post(runnable)
    }

    private fun beginCapture() {
        val mp = projection ?: return
        try {
            val prefs = Prefs(this)
            val (width, height, dpi) = computeVideoSize(prefs.quality)
            val fps = prefs.fps
            val bitrate = (width.toLong() * height * fps / 10)
                .coerceIn(2_000_000L, 24_000_000L).toInt()
            val name = "Rekaman_" +
                SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"

            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION") MediaRecorder()
            }
            recorder = rec

            if (micEnabled) rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            openOutput(rec, name)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (micEnabled) {
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioEncodingBitRate(128_000)
                rec.setAudioSamplingRate(44_100)
            }
            rec.setVideoSize(width, height)
            rec.setVideoFrameRate(fps)
            rec.setVideoEncodingBitRate(bitrate)
            rec.prepare()

            virtualDisplay = mp.createVirtualDisplay(
                "PerekamLayar", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                rec.surface, null, null
            )
            rec.start()

            Log.i(TAG, "Merekam ${width}x$height @${fps}fps, ${bitrate / 1000} kbps, mic=$micEnabled")
            RecorderState.onStarted()
            updateRecordingNotification()
        } catch (e: Exception) {
            Log.e(TAG, "Gagal mulai merekam", e)
            toast(getString(R.string.msg_start_failed, e.message ?: e.javaClass.simpleName))
            releaseAll(deleteOutput = true)
            finishService()
        }
    }

    private fun openOutput(rec: MediaRecorder, name: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/" + RecordingsRepo.FOLDER
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Tidak bisa membuat file video")
            outputUri = uri
            val fd = contentResolver.openFileDescriptor(uri, "rw")
                ?: throw IOException("Tidak bisa membuka file video")
            pfd = fd
            rec.setOutputFile(fd.fileDescriptor)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                RecordingsRepo.FOLDER
            )
            if (!dir.exists() && !dir.mkdirs()) throw IOException("Tidak bisa membuat folder")
            val file = File(dir, name)
            outputFile = file
            rec.setOutputFile(file.absolutePath)
        }
    }

    /** Menghitung ukuran video sesuai kualitas dan kemampuan encoder perangkat. */
    private fun computeVideoSize(quality: Int): Triple<Int, Int, Int> {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val dpi = metrics.densityDpi

        val shortSide = min(screenW, screenH)
        val target = when (quality) {
            0 -> 720
            2 -> shortSide
            else -> 1080
        }
        val scale = min(1.0, target.toDouble() / shortSide)
        var w = align16((screenW * scale).toInt())
        var h = align16((screenH * scale).toInt())

        // Turunkan resolusi bila encoder H.264 perangkat tidak mendukung ukuran tersebut
        val caps = avcCapabilities()
        if (caps.isNotEmpty()) {
            var tries = 0
            while (tries < 25 && caps.none { it.isSizeSupported(w, h) }) {
                w = align16((w * 0.9).toInt())
                h = align16((h * 0.9).toInt())
                tries++
            }
        }
        return Triple(w, h, dpi)
    }

    private fun align16(value: Int): Int = max(16, value / 16 * 16)

    private fun avcCapabilities(): List<MediaCodecInfo.VideoCapabilities> = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals("video/avc", ignoreCase = true) }
            }
            .mapNotNull { info ->
                try {
                    info.getCapabilitiesForType("video/avc").videoCapabilities
                } catch (e: Exception) {
                    null
                }
            }
    } catch (e: Exception) {
        emptyList()
    }

    // ---------------------------------------------------------------- pause / resume / stop

    private fun pauseRecording() {
        val rec = recorder ?: return
        if (RecorderState.status != RecorderState.Status.RECORDING) return
        try {
            rec.pause()
            RecorderState.onPaused()
            updateRecordingNotification()
        } catch (e: Exception) {
            Log.e(TAG, "pause gagal", e)
        }
    }

    private fun resumeRecording() {
        val rec = recorder ?: return
        if (RecorderState.status != RecorderState.Status.PAUSED) return
        try {
            rec.resume()
            RecorderState.onResumed()
            updateRecordingNotification()
        } catch (e: Exception) {
            Log.e(TAG, "resume gagal", e)
        }
    }

    private fun stopRecording() {
        countdownRunnable?.let { handler.removeCallbacks(it) }
        countdownRunnable = null

        val rec = recorder
        var saved = false
        if (rec != null) {
            try {
                if (RecorderState.status == RecorderState.Status.PAUSED) rec.resume()
                rec.stop()
                saved = true
            } catch (e: RuntimeException) {
                // Terjadi bila rekaman terlalu singkat / belum ada frame
                Log.e(TAG, "stop gagal", e)
                toast(getString(R.string.msg_record_failed))
            }
        }
        releaseAll(deleteOutput = !saved)
        if (saved) toast(getString(R.string.msg_saved))
        finishService()
    }

    private fun releaseAll(deleteOutput: Boolean) {
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null

        virtualDisplay?.release()
        virtualDisplay = null

        projection?.let {
            it.unregisterCallback(projectionCallback)
            try {
                it.stop()
            } catch (_: Exception) {
            }
        }
        projection = null

        try {
            pfd?.close()
        } catch (_: Exception) {
        }
        pfd = null

        outputUri?.let { uri ->
            try {
                if (deleteOutput) {
                    contentResolver.delete(uri, null, null)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    contentResolver.update(uri, values, null, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Gagal memfinalisasi file", e)
            }
        }
        outputUri = null

        outputFile?.let { file ->
            if (deleteOutput) {
                file.delete()
            } else {
                MediaScannerConnection.scanFile(
                    applicationContext, arrayOf(file.absolutePath), arrayOf("video/mp4"), null
                )
            }
        }
        outputFile = null
    }

    private fun finishService() {
        RecorderState.onIdle()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------------------------------------------------------------- notification

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, RecorderService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun buildNotification(text: String, recordingActions: Boolean): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (recordingActions) {
            val paused = RecorderState.status == RecorderState.Status.PAUSED
            if (paused) {
                builder.addAction(0, getString(R.string.btn_resume), servicePendingIntent(ACTION_RESUME, 3))
            } else {
                builder.addAction(0, getString(R.string.btn_pause), servicePendingIntent(ACTION_PAUSE, 2))
                builder.setUsesChronometer(true)
                builder.setShowWhen(true)
                builder.setWhen(System.currentTimeMillis() - RecorderState.elapsedMs())
            }
        }
        builder.addAction(0, getString(R.string.btn_stop_notif), servicePendingIntent(ACTION_STOP, 1))
        return builder.build()
    }

    private fun notifyText(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(text, recordingActions = false))
    }

    private fun updateRecordingNotification() {
        val text = getString(
            if (RecorderState.status == RecorderState.Status.PAUSED) R.string.notif_paused
            else R.string.notif_recording
        )
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, buildNotification(text, recordingActions = true))
    }

    private fun toast(message: String) {
        handler.post { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
    }
}
