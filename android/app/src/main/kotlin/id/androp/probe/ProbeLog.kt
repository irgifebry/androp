package id.androp.probe

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Persistent probe log.
 *
 * Each event is written as a JSON line to logcat (tag [TAG]) and appended to
 * `cache/probe-log.jsonl`, then forwarded to the Flutter event channel via
 * [emit] so the UI can show the same events live.
 */
class ProbeLog(
    context: Context,
    private val emit: (name: String, fields: Map<String, String>) -> Unit,
) {
    private val logFile: File = File(context.cacheDir, "probe-log.jsonl")
    private val lock = Any()

    fun event(name: String, fields: Map<String, String> = emptyMap()) {
        val record = JSONObject()
        record.put("ts", System.currentTimeMillis())
        record.put("name", name)
        record.put("fields", JSONObject(fields))
        val line = record.toString()

        Log.d(TAG, line)
        synchronized(lock) {
            try {
                logFile.appendText(line + "\n")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to append to probe log file", e)
            }
        }
        emit(name, fields)
    }

    fun exportFile(): File = logFile

    companion object {
        const val TAG = "AndropProbe"
    }
}
