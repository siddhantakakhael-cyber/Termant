package com.termant.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import java.util.concurrent.atomic.AtomicBoolean

/** Persistent, no-output voice automation service backed by local Vosk/AudioRecord. */
class VoiceService : Service(), RecognitionListener {
    private var speechService: SpeechService? = null
    private var model: Model? = null
    @Volatile private var listening = false
    private var modelReady = false
    @Volatile private var modelDownloadInFlight = false
    private var notificationText: String? = null
    private val destroyed = AtomicBoolean(false)
    private lateinit var dispatcher: CommandDispatcher

    override fun onCreate() {
        super.onCreate()
        activeService = this
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification())
        dispatcher = CommandDispatcher(
            apiKey = { configuredApiKey() },
            onActionExecuted = {
                Capsule.voiceAction("Done")
                runOnUi { subtleHaptic() }
            },
            onStopListening = { runOnUi { setListening(false) } },
            onProblem = { message ->
                android.util.Log.w(TAG, message)
                runOnUi {
                    Capsule.voiceListening(getString(if (message == "screen-access")
                        R.string.voice_control_screen_access_missing else R.string.voice_control_router_problem))
                }
            }
        )
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            android.util.Log.w(TAG, "Microphone permission must be granted by the app before starting voice control")
            return
        }
        loadModel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TOGGLE) toggleListening() else if (intent?.action == ACTION_START) setListening(true)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Synchronized
    private fun loadModel() {
        if (modelReady || modelDownloadInFlight) return
        val modelDir = File(filesDir, MODEL_DIR)
        if (File(modelDir, "am").exists() && File(modelDir, "conf").exists()) {
            openModel(modelDir)
            return
        }
        modelDownloadInFlight = true
        Capsule.voiceListening(getString(R.string.voice_model_downloading))
        updateNotification(getString(R.string.voice_model_downloading))
        Thread({
            try {
                downloadAndUnpackModel(modelDir)
                runOnUi {
                    modelDownloadInFlight = false
                    if (destroyed.get()) return@runOnUi
                    updateNotification(if (listening) getString(R.string.voice_control_listening) else getString(R.string.voice_control_paused))
                    openModel(modelDir)
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Hindi Vosk model download/install failed", e)
                runOnUi {
                    modelDownloadInFlight = false
                    listening = false
                    Capsule.voicePaused(getString(R.string.voice_model_download_failed))
                    updateNotification(getString(R.string.voice_model_download_failed))
                }
            }
        }, "vosk-model-download").start()
    }

    /** One-time, size-limited download; after extraction, recognition is fully offline. */
    private fun downloadAndUnpackModel(modelDir: File) {
        val archive = File(cacheDir, "$MODEL_DIR.zip.part")
        val staging = File(cacheDir, "$MODEL_DIR-unpack")
        archive.delete()
        staging.deleteRecursively()
        staging.mkdirs()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            useCaches = false
        }
        try {
            val declared = connection.contentLengthLong
            if (declared > MAX_MODEL_DOWNLOAD_BYTES) throw IllegalStateException("Vosk model archive is too large")
            BufferedInputStream(connection.getInputStream()).use { input ->
                BufferedOutputStream(FileOutputStream(archive)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_MODEL_DOWNLOAD_BYTES) throw IllegalStateException("Vosk model archive exceeded the size limit")
                        output.write(buffer, 0, count)
                    }
                }
            }
            extractModelArchive(archive, staging)
            val candidate = findModelRoot(staging) ?: throw IllegalStateException("Hindi Vosk model archive is missing am/ or conf/")
            modelDir.deleteRecursively()
            modelDir.parentFile?.mkdirs()
            if (!candidate.renameTo(modelDir)) {
                candidate.copyRecursively(modelDir, overwrite = true)
            }
            if (!File(modelDir, "am").isDirectory || !File(modelDir, "conf").isDirectory) {
                throw IllegalStateException("Hindi Vosk model extraction was incomplete")
            }
        } finally {
            archive.delete()
            staging.deleteRecursively()
            connection.disconnect()
        }
    }

    private fun extractModelArchive(archive: File, staging: File) {
        var total = 0L
        var entries = 0
        val root = staging.canonicalFile
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                if (entries > MAX_MODEL_ENTRIES) throw IllegalStateException("Vosk model has too many archive entries")
                val name = entry.name.replace('\\', '/')
                if (name.startsWith('/') || name.split('/').any { it == ".." }) {
                    throw IllegalStateException("Unsafe path in Vosk model archive")
                }
                val target = File(staging, name).canonicalFile
                if (!target.path.startsWith(root.path + File.separator)) throw IllegalStateException("Unsafe Vosk model path")
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_MODEL_UNPACKED_BYTES) throw IllegalStateException("Vosk model expanded beyond the size limit")
                            output.write(buffer, 0, count)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private fun findModelRoot(directory: File): File? {
        if (File(directory, "am").isDirectory && File(directory, "conf").isDirectory) return directory
        val children = directory.listFiles() ?: return null
        for (child in children) {
            if (child.isDirectory) findModelRoot(child)?.let { return it }
        }
        return null
    }

    private fun openModel(loaded: Model) {
        model = loaded
        modelReady = true
        if (listening) beginRecognition()
    }

    private fun openModel(directory: File) {
        try { openModel(Model(directory.absolutePath)) }
        catch (e: Exception) { android.util.Log.e(TAG, "Vosk model could not be opened", e) }
    }

    private fun toggleListening() = setListening(!listening)

    private fun setListening(enabled: Boolean) {
        if (destroyed.get() || listening == enabled) return
        if (enabled && (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)) {
            android.util.Log.w(TAG, "Voice control needs microphone permission")
            Capsule.voicePaused("Microphone permission needed")
            return
        }
        listening = enabled
        if (enabled) {
            Capsule.voiceListening("Listening…")
            updateNotification()
            if (modelReady) beginRecognition() else loadModel()
        } else {
            speechService?.stop()
            speechService = null
            Capsule.voicePaused("Paused")
            updateNotification()
        }
    }

    private fun beginRecognition() {
        if (!listening || !modelReady || speechService != null) return
        try {
            val recognizer = Recognizer(model, SAMPLE_RATE)
            // Vosk reads AudioRecord directly; unlike platform SpeechRecognizer this emits no start/stop tones.
            speechService = SpeechService(recognizer, SAMPLE_RATE).also { it.startListening(this) }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Could not start Vosk AudioRecord", e)
            setListening(false)
        }
    }

    override fun onPartialResult(hypothesis: String?) {
        extractPhrase(hypothesis, partial = true)?.let { phrase ->
            Capsule.voiceListening(phrase)
            dispatcher.onPartial(phrase)
        }
    }

    override fun onResult(hypothesis: String?) {
        extractPhrase(hypothesis, partial = false)?.let { phrase ->
            Capsule.voiceListening(phrase)
            dispatcher.onFinal(phrase)
        }
    }

    override fun onFinalResult(hypothesis: String?) {
        extractPhrase(hypothesis, partial = false)?.let { phrase ->
            Capsule.voiceListening(phrase)
            dispatcher.onFinal(phrase)
        }
    }

    override fun onError(exception: Exception?) {
        android.util.Log.e(TAG, "Vosk recognition error", exception)
        if (listening && !destroyed.get()) {
            speechService = null
            android.os.Handler(mainLooper).postDelayed({ if (listening) beginRecognition() }, RESTART_DELAY_MS)
        }
    }

    override fun onTimeout() {
        // Normal silence/end-of-utterance. SpeechService continues recording.
    }

    private fun extractPhrase(json: String?, partial: Boolean): String? = try {
        val result = org.json.JSONObject(json.orEmpty())
        val value = result.optString(if (partial) "partial" else "text").trim()
        value.ifBlank { null }
    } catch (_: Exception) { null }

    private fun subtleHaptic() {
        try {
            val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createOneShot(18, 35))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(18)
            }
        } catch (_: Exception) { }
    }

    private fun configuredApiKey(): String {
        // Reuse the same Gemini key the Termant agent already reads from Ubuntu's keys.env.
        try {
            val keyFile = File(Ubuntu.rootfs(this), Config.KEYS_FILE.removePrefix("/"))
            Fast.geminiKey(keyFile).takeIf { it.isNotBlank() }?.let { return it }
        } catch (_: Exception) { }
        return try {
            val info = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            info.metaData?.getString(META_API_KEY)?.takeIf { it.isNotBlank() }
                ?: getString(R.string.gemini_api_key)
        } catch (_: Exception) { "" }
    }

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setSmallIcon(applicationInfo.icon)
            .setContentTitle(getString(R.string.voice_control_title))
            .setContentText(notificationText ?: if (listening) getString(R.string.voice_control_listening) else getString(R.string.voice_control_paused))
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification(text: String? = null) {
        notificationText = text
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, getString(R.string.voice_control_title), NotificationManager.IMPORTANCE_MIN).apply {
                setSound(null, null)
                enableVibration(false)
                description = "Silent ongoing notification for voice control"
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun runOnUi(block: () -> Unit) {
        if (android.os.Looper.myLooper() == mainLooper) block() else android.os.Handler(mainLooper).post(block)
    }

    override fun onDestroy() {
        destroyed.set(true)
        listening = false
        Capsule.voiceStopped()
        if (activeService === this) activeService = null
        speechService?.stop()
        speechService = null
        model?.close()
        model = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var activeService: VoiceService? = null
        const val ACTION_START = "com.termant.app.voice.START"
        const val ACTION_TOGGLE = "com.termant.app.voice.TOGGLE"
        private const val TAG = "TermantVoice"
        private const val CHANNEL_ID = "voice_automation"
        private const val NOTIFICATION_ID = 6042
        private const val SAMPLE_RATE = 16_000.0f
        private const val MODEL_DIR = "vosk-model-small-hi-0.22"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip"
        private const val MAX_MODEL_DOWNLOAD_BYTES = 100L * 1024L * 1024L
        private const val MAX_MODEL_UNPACKED_BYTES = 250L * 1024L * 1024L
        private const val MAX_MODEL_ENTRIES = 20_000
        private const val RESTART_DELAY_MS = 500L
        private const val META_API_KEY = "com.termant.app.GEMINI_API_KEY"

        @JvmStatic fun overlayContext(): Context? = activeService?.applicationContext

        @JvmStatic fun toggleFromCapsule(context: Context) {
            try {
                val intent = Intent(context, VoiceService::class.java).setAction(ACTION_TOGGLE)
                if (Build.VERSION.SDK_INT >= 26 && activeService == null) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Could not toggle voice control from capsule", e)
            }
        }

        /** Caller must request RECORD_AUDIO and SYSTEM_ALERT_WINDOW first. */
        @JvmStatic fun start(context: Context) {
            val intent = Intent(context, VoiceService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}
