package com.smartnotes.tablet.math

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import com.smartnotes.engine.model.VectorStroke
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

enum class InkModelDownloadState {
    NOT_CHECKED,
    DOWNLOADING,
    READY,
    UNAVAILABLE,
}

/**
 * On-device, free, offline handwriting & math recognizer powered by Google ML Kit Digital Ink Recognition.
 * Automatically downloads the digital ink model on first use with observable progress state.
 */
class OnDeviceMathRecognizer(languageTag: String = "en-US") {
    private val modelIdentifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag(languageTag)
    private val model = modelIdentifier?.let { DigitalInkRecognitionModel.builder(it).build() }
    private val modelManager = RemoteModelManager.getInstance()

    private val _modelState = MutableStateFlow(InkModelDownloadState.NOT_CHECKED)
    val modelState: StateFlow<InkModelDownloadState> = _modelState.asStateFlow()

    suspend fun ensureModelReady(): Boolean {
        val m = model ?: run {
            _modelState.value = InkModelDownloadState.UNAVAILABLE
            return false
        }
        val alreadyDownloaded = suspendCancellableCoroutine { cont ->
            modelManager.isModelDownloaded(m)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resume(false) }
        }
        if (alreadyDownloaded) {
            _modelState.value = InkModelDownloadState.READY
            return true
        }
        _modelState.value = InkModelDownloadState.DOWNLOADING
        val downloaded = suspendCancellableCoroutine { cont ->
            modelManager.download(m, DownloadConditions.Builder().build())
                .addOnSuccessListener { cont.resume(true) }
                .addOnFailureListener { cont.resume(false) }
        }
        _modelState.value = if (downloaded) InkModelDownloadState.READY else InkModelDownloadState.UNAVAILABLE
        return downloaded
    }

    suspend fun recognizeStrokes(strokes: List<VectorStroke>): String? {
        if (strokes.isEmpty()) return null
        val m = model ?: return null
        if (!ensureModelReady()) return null

        val inkBuilder = Ink.builder()
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            val sb = Ink.Stroke.builder()
            for (pt in s.points) {
                sb.addPoint(Ink.Point.create(pt.x, pt.y, s.createdAt + pt.dt))
            }
            inkBuilder.addStroke(sb.build())
        }

        val recognizer = DigitalInkRecognition.getClient(
            DigitalInkRecognizerOptions.builder(m).build(),
        )
        return suspendCancellableCoroutine { cont ->
            recognizer.recognize(inkBuilder.build())
                .addOnSuccessListener { result ->
                    val raw = result.candidates.firstOrNull()?.text?.trim()
                    recognizer.close()
                    cont.resume(raw?.let(::normalizeMathOcrText))
                }
                .addOnFailureListener {
                    recognizer.close()
                    cont.resume(null)
                }
        }
    }

    private fun normalizeMathOcrText(raw: String): String = raw
        .replace("×", "*")
        .replace(Regex("""(\d)\s*[xX]\s*(\d)"""), "$1 * $2")
        .replace("÷", "/")
        .replace("−", "-")
        .replace("—", "-")
        .trim()
}
