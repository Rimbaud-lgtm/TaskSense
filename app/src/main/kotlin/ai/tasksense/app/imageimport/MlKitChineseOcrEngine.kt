/*
 * Adapted from SnapCal OnDeviceTextRecognizer.kt, commit 9210ac1d46b46a2d985a914e49bb817324b0622a.
 * Copyright (c) 2026 Hiroyasu Tazawa. MIT; full notice in assets/legal/SnapCal-MIT.txt.
 * Changes: Chinese bundled model, bounded API26-safe decoder in repository, shared line DTO,
 * worker-thread completion (no payload logs), explicit caller-controlled bitmap lifetime.
 */
package ai.tasksense.app.imageimport

import android.graphics.Bitmap
import ai.tasksense.core.imageimport.OcrLine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.Closeable
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

interface OcrEngine:Closeable { suspend fun recognize(bitmap:Bitmap):List<OcrLine> }
class MlKitChineseOcrEngine:OcrEngine {
    private val recognizer=TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    // Await task completion even when screen cancellation occurs; recycling earlier would race native OCR.
    override suspend fun recognize(bitmap:Bitmap):List<OcrLine> = suspendCoroutine { continuation ->
        recognizer.process(InputImage.fromBitmap(bitmap,0))
            .addOnSuccessListener(Executor{it.run()}){result->
                continuation.resume(result.textBlocks.flatMap{block->block.lines.mapNotNull{line->
                    val box=line.boundingBox?:return@mapNotNull null
                    OcrLine(line.text,box.left,box.top,box.right,box.bottom)
                }})
            }.addOnFailureListener(Executor{it.run()},continuation::resumeWithException)
    }
    override fun close(){recognizer.close()}
}
