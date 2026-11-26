package io.github.dharmogata.ledgerpilot.ml

import android.content.Context
import io.github.dharmogata.ledgerpilot.domain.Category
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

@Serializable
private data class ModelMeta(val version: Int, val features: Int, val labels: List<String>, val threshold: Float)

/** The bundled TensorFlow Lite categoriser. Created off the main thread; see AppContainer. */
class TfLiteCategoryModel private constructor(
    private val interpreter: Interpreter,
    override val labels: List<Category>,
    override val threshold: Float,
) : CategoryModel {

    private val output = Array(1) { FloatArray(labels.size) }

    // Interpreter is not thread-safe; categorising is rare and fast (~0.1 ms), so a lock is enough.
    @Synchronized
    override fun probabilities(features: FloatArray): FloatArray {
        interpreter.run(arrayOf(features), output)
        return output[0].copyOf()
    }

    companion object {
        private const val MODEL = "categorizer.tflite"
        private const val META = "categorizer_meta.json"

        /** Returns null (and the app falls back to rules) if the model is missing or does not fit this build. */
        fun load(context: Context): TfLiteCategoryModel? = runCatching {
            val meta = Json { ignoreUnknownKeys = true }
                .decodeFromString<ModelMeta>(context.assets.open(META).bufferedReader().use { it.readText() })
            check(meta.features == TransactionFeatures.SIZE) { "model expects ${meta.features} features" }
            val labels = meta.labels.map { Category.valueOf(it) }
            TfLiteCategoryModel(Interpreter(map(context), Interpreter.Options().setNumThreads(1)), labels, meta.threshold)
        }.getOrNull()

        private fun map(context: Context): MappedByteBuffer =
            context.assets.openFd(MODEL).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use {
                    it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
    }
}
