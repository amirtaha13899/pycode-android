package com.pycode.ide

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicReference

class PythonService : Service() {

    private val callbackRef = AtomicReference<IPythonCallback?>(null)
    private val runThread = AtomicReference<Thread?>(null)
    private val inputQueue = AtomicReference<BlockingQueue<String>?>(null)
    private var workspace: File? = null

    override fun onCreate() {
        super.onCreate()
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(this))
        }
        workspace = File(filesDir, "workspace").apply { mkdirs() }
    }

    override fun onBind(intent: Intent): IBinder = binder

    private val binder = object : IPythonService.Stub() {
        override fun setCallback(callback: IPythonCallback?) {
            callbackRef.set(callback)
        }

        override fun run(code: String, filename: String, workspacePath: String) {
            stopInternal()
            val ws = File(workspacePath).apply { mkdirs() }
            workspace = ws
            val queue: BlockingQueue<String> = LinkedBlockingQueue()
            inputQueue.set(queue)
            val cb = callbackRef.get()
            val thread = Thread {
                try {
                    val py = Python.getInstance()
                    val module = py.getModule("runner")
                    module.callAttr("run", code, filename, ws.absolutePath, cb, queue)
                } catch (t: Throwable) {
                    Log.e("PythonService", "run failed", t)
                    try {
                        cb?.onEvent("""{"type":"stderr","text":${jsonString(t.toString())}}""")
                        cb?.onEvent("""{"type":"exit","code":1,"durationMs":0}""")
                    } catch (_: Throwable) {
                    }
                }
            }.apply { name = "python-runner"; isDaemon = true }
            runThread.set(thread)
            thread.start()
        }

        override fun provideInput(requestId: String, value: String) {
            inputQueue.get()?.offer(value)
        }

        override fun stop() {
            stopInternal()
            // Hard stop: terminate the :python process so a runaway loop cannot survive.
            Process.killProcess(Process.myPid())
        }
    }

    private fun stopInternal() {
        runThread.get()?.interrupt()
        inputQueue.get()?.offer("")
        runThread.set(null)
    }

    override fun onDestroy() {
        stopInternal()
        super.onDestroy()
    }

    private fun jsonString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.append("\"").toString()
    }
}
