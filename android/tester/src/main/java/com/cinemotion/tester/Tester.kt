package com.cinemotion.tester

import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as C
import android.media.*
import android.os.*
import android.util.Size
import android.view.Surface
import java.io.File
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

fun facing(c: C) = when(c[C.LENS_FACING]) {
    C.LENS_FACING_BACK -> "Rear"
    C.LENS_FACING_FRONT -> "Front"
    else -> "External"
}

fun inventory(manager: CameraManager) = buildString {
    appendLine("Camera2 video outputs • theoretical maximum FPS from minimum frame duration. AE ranges apply to the camera overall.")
    for (id in manager.cameraIdList) {
        val c = manager.getCameraCharacteristics(id)
        val map = c[C.SCALER_STREAM_CONFIGURATION_MAP] ?: continue
        val manual = c[C.REQUEST_AVAILABLE_CAPABILITIES]?.contains(C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true
        val focus = c[C.LENS_INFO_MINIMUM_FOCUS_DISTANCE] ?: 0f
        appendLine("\nCamera $id • ${facing(c)} • active pixels ${c[C.SENSOR_INFO_ACTIVE_ARRAY_SIZE]}")
        appendLine("Manual focus: ${focus > 0 && c[C.CONTROL_AF_AVAILABLE_MODES]?.contains(CaptureRequest.CONTROL_AF_MODE_OFF)==true} (0–$focus D)")
        appendLine("Manual sensor: $manual • ISO ${c[C.SENSOR_INFO_SENSITIVITY_RANGE]} • exposure ns ${c[C.SENSOR_INFO_EXPOSURE_TIME_RANGE]}")
        appendLine("AE fps: ${c[C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]?.joinToString()}")
        for (s in map.getOutputSizes(MediaCodec::class.java).orEmpty()) {
            val ns = map.getOutputMinFrameDuration(MediaCodec::class.java,s)
            appendLine("$s • "+if (ns>0) "%.2f fps".format(1e9/ns) else "limit unknown")
        }
        for (s in map.highSpeedVideoSizes)
            appendLine("High speed $s: ${map.getHighSpeedVideoFpsRangesFor(s).joinToString()}")
    }
}

class Tester(private val manager: CameraManager, private val id:String, private val dir:File,
             private val seconds:Int, private val stopped:()->Boolean) {
    private val c = manager.getCameraCharacteristics(id)
    private val map = requireNotNull(c[C.SCALER_STREAM_CONFIGURATION_MAP])
    private val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
        it.isEncoder && it.isHardwareAccelerated && !it.isAlias
    }

    fun runAll(log:(String)->Unit) {
        val thread = HandlerThread("Capture").apply { start() }
        val handler = Handler(thread.looper)
        var n = 0
        try {
            for (size in listOf(Size(1920,1080),Size(2560,1440),Size(3840,2160)))
                for (fps in listOf(24,30,60))
                    for (mime in listOf("video/avc","video/hevc")) {
                        if (stopped()) return
                        val title = "${++n}/18 • $size @ $fps • "+if(mime=="video/avc") "H.264" else "H.265"
                        log(title)
                        val result = try { test(size,fps,mime,handler) }
                            catch (e:Exception) { "FAIL • $e" }
                        log("$result\n$title")
                    }
        } finally { thread.quitSafely() }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun test(s:Size,fps:Int,mime:String,h:Handler):String {
        if (s !in map.getOutputSizes(MediaCodec::class.java).orEmpty())
            return "UNSUPPORTED • no matching Camera2 encoder output"
        val ns = map.getOutputMinFrameDuration(MediaCodec::class.java,s)
        if (ns * fps > 1.01e9) return "UNSUPPORTED • minimum frame duration $ns ns"
        val range = c[C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty()
            .filter { it.upper == fps }.maxByOrNull { it.lower }
            ?: return "UNSUPPORTED • no regular AE range targeting $fps"
        val encoder = codecs.firstOrNull {
            mime in it.supportedTypes && it.getCapabilitiesForType(mime).let { caps ->
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in caps.colorFormats &&
                    caps.videoCapabilities?.areSizeAndRateSupported(s.width,s.height,fps.toDouble()) == true
            }
        } ?: return "UNSUPPORTED • no hardware surface encoder for this mode"
        val rate = encoder.getCapabilitiesForType(mime).videoCapabilities!!.bitrateRange
            .clamp((s.width*s.height*fps*.10).toInt())
        val format = MediaFormat.createVideoFormat(mime,s.width,s.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_FRAME_RATE,fps)
            setInteger(MediaFormat.KEY_BIT_RATE,rate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES,0)
        }
        val file = File.createTempFile("test",".mp4",dir)
        val codec = MediaCodec.createByCodecName(encoder.name)
        var surface:Surface? = null
        var device:CameraDevice? = null
        var session:CameraCaptureSession? = null
        var muxer:MediaMuxer? = null
        val done = CountDownLatch(1)
        val fault = AtomicReference<String>()
        val sensor = Metrics(fps)
        val encoded = Metrics(fps)
        var bytes = 0L
        var peak = 0L
        val details = "${encoder.name} • AE $range • requested $rate bps"
        try {
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = codec.createInputSurface()
            surface = input
            codec.start()
            val writer = MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = writer
            val opened = CompletableFuture<CameraDevice>()
            manager.openCamera(id,object: CameraDevice.StateCallback() {
                override fun onOpened(d:CameraDevice) { if (!opened.complete(d)) d.close() }
                override fun onDisconnected(d:CameraDevice) = onError(d,-1)
                override fun onError(d:CameraDevice,code:Int) {
                    fault.set("camera error $code")
                    opened.completeExceptionally(IllegalStateException(fault.get()))
                    d.close()
                }
                override fun onClosed(d:CameraDevice) { done.countDown() }
            },h)
            val cam = try { opened.get(6,TimeUnit.SECONDS) }
                catch(e:Exception) { if(!opened.cancel(false)) opened.thenAccept { it.close() }; throw e }
            device = cam
            val configured = CompletableFuture<CameraCaptureSession>()
            cam.createCaptureSession(listOf(input),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(cs:CameraCaptureSession) { configured.complete(cs) }
                override fun onConfigureFailed(cs:CameraCaptureSession) {
                    configured.completeExceptionally(IllegalStateException("session rejected"))
                }
            },h)
            val cs = configured.get(6,TimeUnit.SECONDS)
            session = cs
            val request = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(input)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,range)
            }.build()
            val finished = CountDownLatch(1)
            cs.setRepeatingRequest(request,object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureCompleted(session:CameraCaptureSession,request:CaptureRequest,result:TotalCaptureResult) {
                    result[CaptureResult.SENSOR_TIMESTAMP]?.let { synchronized(sensor) { sensor.add(it/1000) } }
                }
                override fun onCaptureFailed(session:CameraCaptureSession,request:CaptureRequest,failure:CaptureFailure) {
                    fault.set("capture failure ${failure.reason}")
                }
                override fun onCaptureSequenceCompleted(session:CameraCaptureSession,sequenceId:Int,frameNumber:Long) {
                    finished.countDown()
                }
            },h)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var nextSample = 0L
            var ending = 0L
            var signalled = false
            val start = SystemClock.elapsedRealtime()
            while (true) {
                val now = SystemClock.elapsedRealtime()
                check(!stopped()) { "cancelled" }
                fault.get()?.let { error(it) }
                if (now >= nextSample) {
                    peak = maxOf(peak,Debug.getPss())
                    nextSample = now + 500
                }
                if (ending == 0L && encoded.seconds >= seconds) {
                    cs.stopRepeating()
                    ending = now
                }
                if (ending != 0L && finished.count == 0L && !signalled) {
                    codec.signalEndOfInputStream()
                    signalled = true
                }
                check(now-start < seconds*1000L+10000 && (ending==0L || now-ending<5000)) { "stream timed out" }
                val index = codec.dequeueOutputBuffer(info,20000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    check(f.getInteger(MediaFormat.KEY_WIDTH)==s.width && f.getInteger(MediaFormat.KEY_HEIGHT)==s.height)
                    track = writer.addTrack(f)
                    writer.start()
                } else if (index >= 0) {
                    try {
                        if (info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            writer.writeSampleData(track,requireNotNull(codec.getOutputBuffer(index)),info)
                            bytes += info.size
                            encoded.add(info.presentationTimeUs)
                        }
                    } finally { codec.releaseOutputBuffer(index,false) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            writer.stop()
            check(file.length() >= bytes && bytes > 0)
            check(fault.get()==null && sensor.stable(seconds) && encoded.stable(seconds) &&
                abs(sensor.count-encoded.count) <= sensor.count*.01) { fault.get() ?: "timing or frame loss outside limits" }
            return "PASS • $details\n"+summary(sensor,encoded,bytes,peak)
        } catch (e:Exception) {
            return "FAIL • $e • $details\n"+summary(sensor,encoded,bytes,peak)
        } finally {
            runCatching { session?.close() }
            device?.close()
            if (device!=null) done.await(2,TimeUnit.SECONDS)
            runCatching { codec.stop() }
            codec.release()
            surface?.release()
            runCatching { muxer?.release() }
            file.delete()
        }
    }

    private fun summary(a:Metrics,b:Metrics,bytes:Long,kb:Long) = synchronized(a) {
        "Sensor: $a\nEncoded: $b\n"+("%.2f Mbps • peak app PSS %.1f MiB".format(
            if(b.seconds>0) bytes*8/b.seconds/1e6 else 0.0,kb/1024.0))
    }
}
