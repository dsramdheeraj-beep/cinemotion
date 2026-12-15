package com.cinemotion.tester

import android.app.Activity
import android.os.*
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.widget.*
import android.view.WindowManager
import android.view.WindowInsets
import java.io.File

class MainActivity : Activity() {
    private lateinit var output: TextView
    private lateinit var run: Button
    private lateinit var camera: Spinner
    private lateinit var duration: Spinner
    private lateinit var save: Button
    private val manager by lazy { getSystemService(CameraManager::class.java)!! }
    private val report by lazy { File(filesDir, "latest.txt") }
    @Volatile private var stop = false
    private var busy = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20*resources.displayMetrics.density).toInt()
            setPadding(p,p,p,p)
            setBackgroundColor(0xff101720.toInt())
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(p+b.left,p+b.top,p+b.right,p+b.bottom)
                i
            }
        }
        fun label(value: String, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(0xffb6efdf.toInt())
        }
        box.addView(label("CineMotion  /  Camera Tester", 21f))
        box.addView(label("Choose a camera and time per mode. Keep the phone cool and aim at a well-lit moving scene. Test clips are deleted.", 14f))
        camera = Spinner(this)
        duration = Spinner(this).apply {
            adapter = ArrayAdapter(context,android.R.layout.simple_spinner_dropdown_item,
                listOf("10 seconds × 18","30 seconds × 18","60 seconds × 18"))
        }
        box.addView(camera)
        box.addView(duration)
        run = Button(this).apply {
            text = "Run 18 tests"
            setOnClickListener {
                if (busy) { stop = true; text = "Stopping…" }
                else startTests()
            }
        }
        box.addView(run)
        save = Button(this).apply {
            text = "Export report"
            isEnabled = report.exists()
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "text/plain"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_TITLE,"CineMotion-${System.currentTimeMillis()}.txt")
                },2)
            }
        }
        box.addView(save)
        output = label(if (report.exists()) report.readText() else "",14f).apply { setTextIsSelectable(true) }
        box.addView(ScrollView(this).apply { addView(output) },LinearLayout.LayoutParams(-1,0,1f))
        setContentView(box)
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != 0)
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA),1)
        else scan()
    }

    override fun onRequestPermissionsResult(code:Int, permissions:Array<out String>, results:IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if (results.firstOrNull() == 0) scan()
        else { output.text = "Enable camera permission in Settings and reopen."; run.isEnabled = false }
    }

    private fun scan() {
        try {
            val ids = manager.cameraIdList
            camera.adapter = ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,
                ids.map { "Camera $it • ${facing(manager.getCameraCharacteristics(it))}" })
            run.isEnabled = ids.isNotEmpty()
            if (!report.exists()) output.text = inventory(manager)
        } catch (e: Exception) { output.text = e.toString() }
    }

    private fun startTests() {
        val id = camera.selectedItem?.toString()?.split(" ")?.get(1) ?: return
        val seconds = listOf(10,30,60)[duration.selectedItemPosition]
        busy = true
        stop = false
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        save.isEnabled = false
        camera.isEnabled = false
        duration.isEnabled = false
        run.text = "Stop"
        output.text = ""
        Thread {
            fun log(line: String) {
                report.appendText(line+"\n\n")
                runOnUiThread { output.text = line+"\n\n"+output.text }
            }
            try {
                report.writeText("")
                log("CineMotion • ${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}\n${java.util.Date()} • camera $id • $seconds s per test\n"+inventory(manager))
                Tester(manager,id,cacheDir,seconds,{ stop }).runAll(::log)
                log(if (stop) "Stopped • partial report" else "Finished • export your results")
            } catch (e: Exception) {
                runOnUiThread { output.text = "Interrupted: $e\n"+output.text }
            } finally {
                runOnUiThread {
                    busy = false
                    run.text = "Run 18 tests"
                    save.isEnabled = report.exists()
                    camera.isEnabled = true
                    duration.isEnabled = true
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }.start()
    }

    override fun onStop() { stop = true; super.onStop() }
    override fun onActivityResult(code:Int,result:Int,data:Intent?) {
        super.onActivityResult(code,result,data)
        if (code == 2 && result == RESULT_OK) runCatching {
            requireNotNull(contentResolver.openOutputStream(requireNotNull(data?.data))).use {
                it.write(report.readBytes())
            }
        }.onFailure { Toast.makeText(this,it.toString(),Toast.LENGTH_LONG).show() }
    }
}
