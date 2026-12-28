package com.zipgrab.app

import android.content.Context
import android.util.Log
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject

data class ZipGrabStatus(
    val busy: Boolean = false,
    val simple: String = "Paste links to start",
    val live: String = "Idle",
    val log: List<String> = emptyList(),
    val pct: Int = 0,
    val saved: Boolean = false,
    val concurrentFragments: Int = 4,
)

object ZipGrabEngine {
    private const val TAG = "ZipGrabEngine"
    private val lock = Object()

    @Volatile
    private var initializing = false

    @Volatile
    private var initialized = false

    @Volatile
    private var startupError: String? = null

    @Volatile
    private var bridge: AndroidBridge? = null

    @Volatile
    private var pyModule: PyObject? = null

    fun initAsync(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (initialized || initializing) {
                return
            }
            initializing = true
            startupError = null
            if (bridge == null) {
                bridge = AndroidBridge(appContext)
            }
        }

        Thread({
            try {
                ensureModule(appContext)
                Log.i(TAG, "ZipGrab Python engine ready")
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to initialize Python engine", e)
                startupError = e.message ?: e.toString()
            } finally {
                synchronized(lock) {
                    initializing = false
                    lock.notifyAll()
                }
            }
        }, "ZipGrab-PythonInit").apply {
            isDaemon = true
            start()
        }
    }

    private fun ensureModule(appContext: Context): PyObject {
        pyModule?.let { return it }
        synchronized(lock) {
            pyModule?.let { return it }
            if (bridge == null) {
                bridge = AndroidBridge(appContext)
            }
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(appContext))
            }
            val py = Python.getInstance()
            val mod = py.getModule("zipgrab_app")
            mod.callAttr("configure", bridge)
            pyModule = mod
            initialized = true
            return mod
        }
    }

    fun getBridge(): AndroidBridge? = bridge

    fun getStartupError(): String? = startupError

    fun isReady(): Boolean = initialized

    fun readStatus(): ZipGrabStatus {
        val mod = pyModule ?: return ZipGrabStatus()
        return try {
            val raw = mod.callAttr("get_state_json").toString()
            val obj = JSONObject(raw)
            val logArr = obj.optJSONArray("log") ?: JSONArray()
            val logs = ArrayList<String>(logArr.length())
            for (i in 0 until logArr.length()) {
                logs.add(logArr.optString(i))
            }
            ZipGrabStatus(
                busy = obj.optBoolean("busy", false),
                simple = obj.optString("simple", "Paste links to start"),
                live = obj.optString("live", "Idle"),
                log = logs,
                pct = obj.optInt("pct", 0),
                saved = obj.optBoolean("saved", false),
                concurrentFragments = obj.optInt("concurrent_fragments", 4),
            )
        } catch (e: Throwable) {
            Log.w(TAG, "Failed reading status", e)
            ZipGrabStatus()
        }
    }

    fun startDownload(
        context: Context,
        urls: List<String>,
        concurrentFragments: Int,
        onResult: (error: String?) -> Unit,
    ) {
        val appContext = context.applicationContext
        Thread({
            try {
                val mod = ensureModule(appContext)
                val urlsJson = JSONArray(urls).toString()
                val err = mod.callAttr("start_download_json", urlsJson, concurrentFragments)?.toString()
                onResult(if (err.isNullOrEmpty() || err == "None") null else err)
            } catch (e: Throwable) {
                Log.e(TAG, "Failed starting download", e)
                onResult(e.message ?: e.toString())
            }
        }, "ZipGrab-StartDownload").apply {
            isDaemon = true
            start()
        }
    }
}
