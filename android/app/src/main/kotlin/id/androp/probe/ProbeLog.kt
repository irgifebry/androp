package id.androp.probe

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Persistent probe log.
 *
 * Each event is written as a JSON line to logcat (tag [TAG]) and appended to
 * `cache/probe-log.jsonl`, then forwarded to the Flutter event channel via
 * [emit] so the UI can show the same events live. The file write stays on the
 * caller thread; the emit is posted to the main thread because the Flutter
 * `EventSink` must be called there, while probe callbacks (for example BLE
 * scan/advertise callbacks) arrive on binder threads.
 */
class ProbeLog private constructor(
    context: Context?,
    private val emit: ((name: String, fields: Map<String, String>) -> Unit)?,
    private val enabled: Boolean,
) {
    constructor(
        context: Context,
        emit: (name: String, fields: Map<String, String>) -> Unit,
    ) : this(context, emit, true)

    private val logFile: File? =
        if (enabled && context != null) File(context.cacheDir, "probe-log.jsonl") else null
    private val lock = Any()
    private val mainHandler: Handler? =
        if (enabled) Handler(Looper.getMainLooper()) else null

    fun event(name: String, fields: Map<String, String> = emptyMap()) {
        if (!enabled) return
        val record = JSONObject()
        record.put("ts", System.currentTimeMillis())
        record.put("name", name)
        record.put("fields", JSONObject(fields))
        val line = record.toString()

        Log.d(TAG, line)
        synchronized(lock) {
            try {
                logFile?.appendText(line + "\n")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to append to probe log file", e)
            }
        }
        mainHandler?.post { emit?.invoke(name, fields) }
    }

    fun exportFile(): File = logFile ?: File("noop-probe-log.jsonl")

    companion object {
        const val TAG = "AndropProbe"

        /** Test-only logger that touches neither the file nor the channel. */
        fun noop(): ProbeLog = ProbeLog(null, null, false)
    }
}
