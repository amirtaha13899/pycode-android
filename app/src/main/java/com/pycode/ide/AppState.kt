package com.pycode.ide

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class EditorFile(
    val path: String,
    var content: String,
    val name: String,
)

data class ConsoleLine(val text: String, val isError: Boolean = false)

data class InputRequest(val id: String, val prompt: String)

class AppState(app: Application) : AndroidViewModel(app) {

    val context: Context = app

    // ---- settings ----
    var isDark by mutableStateOf(true)
    var languageFa by mutableStateOf(true) // true = Persian UI
    var themeName by mutableStateOf("Dark+")
    var fontSize by mutableStateOf(14f)

    // ---- files ----
    val files = mutableStateListOf<EditorFile>()
    var currentFileIndex by mutableStateOf(0)
    val currentFile: EditorFile? get() = files.getOrNull(currentFileIndex)

    val workspaceDir: File = File(app.filesDir, "workspace").apply { mkdirs() }

    // ---- console ----
    val console = mutableStateListOf<ConsoleLine>()
    var running by mutableStateOf(false)
    var lastTraceback: Triple<String, Int, Int>? = null // file, line, col
    var inputRequest by mutableStateOf<InputRequest?>(null)

    // ---- service binding ----
    private var service: IPythonService? = null
    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = IPythonService.Stub.asInterface(binder)
            service = svc
            svc.setCallback(callback)
            bound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
            // Re-bind so a killed :python process (e.g. after Stop) comes back.
            try { bindService() } catch (_: Exception) {}
        }
    }

    private val callback = object : IPythonCallback.Stub() {
        override fun onEvent(eventJson: String) {
            viewModelScope.launch(Dispatchers.Main) {
                handleEvent(eventJson)
            }
        }
    }

    init {
        bindService()
        loadFiles()
    }

    private fun bindService() {
        val intent = Intent(context, PythonService::class.java)
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private fun loadFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = workspaceDir
            val list = dir.listFiles()?.sortedBy { it.name } ?: emptyList()
            val loaded = mutableListOf<EditorFile>()
            if (list.isEmpty()) {
                val f = File(dir, "main.py")
                f.writeText("# PyCode\nprint('سلام دنیا')\n")
                loaded.add(EditorFile(f.absolutePath, f.readText(), f.name))
            } else {
                for (f in list) {
                    if (f.isFile) loaded.add(EditorFile(f.absolutePath, f.readText(), f.name))
                }
                if (loaded.isEmpty()) {
                    val f = File(dir, "main.py")
                    f.writeText("")
                    loaded.add(EditorFile(f.absolutePath, "", f.name))
                }
            }
            withContext(Dispatchers.Main) {
                files.clear()
                files.addAll(loaded)
                currentFileIndex = 0
            }
        }
    }

    private fun handleEvent(json: String) {
        try {
            val o = JSONObject(json)
            when (o.optString("type")) {
                "stdout" -> console.add(ConsoleLine(o.optString("text"), false))
                "stderr" -> console.add(ConsoleLine(o.optString("text"), true))
                "input_request" -> {
                    inputRequest = InputRequest(o.optString("id"), o.optString("prompt"))
                }
                "traceback" -> {
                    console.add(ConsoleLine(o.optString("text"), true))
                    lastTraceback = Triple(
                        o.optString("file"),
                        o.optInt("line", 1),
                        o.optInt("column", 1),
                    )
                }
                "exit" -> {
                    running = false
                    val code = o.optInt("code", 0)
                    val dur = o.optInt("durationMs", 0)
                    console.add(ConsoleLine("\n[exit $code, ${dur}ms]", code != 0))
                }
            }
        } catch (e: Exception) {
            Log.w("AppState", "bad event", e)
        }
    }

    fun runCurrent() {
        val f = currentFile ?: return
        saveCurrent()
        console.clear()
        lastTraceback = null
        running = true
        inputRequest = null
        val code = f.content
        val path = f.path
        viewModelScope.launch(Dispatchers.IO) {
            var svc = service
            if (svc == null) {
                bindService()
                var waited = 0
                while (service == null && waited < 3000) {
                    kotlinx.coroutines.delay(50)
                    waited += 50
                }
                svc = service
            }
            if (svc == null) {
                withContext(Dispatchers.Main) {
                    console.add(ConsoleLine("Service not ready", true))
                    running = false
                }
                return@launch
            }
            try {
                svc.run(code, path, workspaceDir.absolutePath)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    console.add(ConsoleLine("run failed: ${e}", true))
                    running = false
                }
            }
        }
    }

    fun stop() {
        viewModelScope.launch(Dispatchers.IO) {
            try { service?.stop() } catch (_: Exception) {}
        }
        running = false
        inputRequest = null
    }

    fun provideInput(id: String, value: String) {
        // echo question + answer into console
        val req = inputRequest
        if (req != null && req.id == id) {
            console.add(ConsoleLine("${req.prompt}${value}", false))
            inputRequest = null
        }
        viewModelScope.launch(Dispatchers.IO) {
            try { service?.provideInput(id, value) } catch (_: Exception) {}
        }
    }

    fun saveCurrent() {
        val f = currentFile ?: return
        try { File(f.path).writeText(f.content) } catch (_: Exception) {}
    }

    fun newFile(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val f = File(workspaceDir, name)
            if (!f.exists()) f.writeText("")
            val ef = EditorFile(f.absolutePath, f.readText(), f.name)
            withContext(Dispatchers.Main) {
                files.add(ef)
                currentFileIndex = files.size - 1
            }
        }
    }

    fun deleteFile(idx: Int) {
        val f = files.getOrNull(idx) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try { File(f.path).delete() } catch (_: Exception) {}
            withContext(Dispatchers.Main) {
                files.removeAt(idx)
                if (currentFileIndex >= files.size) currentFileIndex = (files.size - 1).coerceAtLeast(0)
            }
        }
    }

    fun renameFile(idx: Int, newName: String) {
        val f = files.getOrNull(idx) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val nf = File(workspaceDir, newName)
            File(f.path).renameTo(nf)
            withContext(Dispatchers.Main) {
                files[idx] = EditorFile(nf.absolutePath, files[idx].content, nf.name)
            }
        }
    }

    override fun onCleared() {
        try { context.unbindService(connection) } catch (_: Exception) {}
        super.onCleared()
    }
}