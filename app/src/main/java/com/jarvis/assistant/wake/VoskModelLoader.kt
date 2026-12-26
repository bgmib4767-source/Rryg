package com.jarvis.assistant.wake

import android.content.Context
import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.vosk.Model
import java.io.File
import java.io.FileOutputStream

/** Unpacks assets/model-en-us once and caches the loaded Vosk Model in memory for fast restarts. */
object VoskModelLoader {

    private const val ASSET_DIR = "model-en-us"
    private const val TARGET_DIR = "vosk-model-en-us"
    private const val MARKER_FILE = ".unpacked_v1"

    private val loadMutex = Mutex()

    @Volatile
    private var cachedModel: Model? = null

    suspend fun getOrLoadModel(context: Context): Result<Model> = withContext(Dispatchers.IO) {
        cachedModel?.let { return@withContext Result.success(it) }

        loadMutex.withLock {
            cachedModel?.let { return@withContext Result.success(it) }
            runCatching {
                val appContext = context.applicationContext
                val destDir = File(appContext.filesDir, TARGET_DIR)
                val marker = File(destDir, MARKER_FILE)

                if (!marker.exists()) {
                    if (destDir.exists()) {
                        destDir.deleteRecursively()
                    }
                    destDir.mkdirs()
                    copyAssetFolder(appContext.assets, ASSET_DIR, destDir)
                    marker.createNewFile()
                }

                Model(destDir.absolutePath).also { cachedModel = it }
            }
        }
    }

    private fun copyAssetFolder(assets: AssetManager, assetPath: String, destDir: File) {
        val entries = assets.list(assetPath) ?: return
        if (entries.isEmpty()) {
            copyAssetFile(assets, assetPath, destDir)
            return
        }
        if (!destDir.exists()) destDir.mkdirs()
        for (entry in entries) {
            val childAsset = "$assetPath/$entry"
            val childFile = File(destDir, entry)
            val subEntries = assets.list(childAsset)
            if (subEntries != null && subEntries.isNotEmpty()) {
                copyAssetFolder(assets, childAsset, childFile)
            } else {
                copyAssetFile(assets, childAsset, childFile)
            }
        }
    }

    private fun copyAssetFile(assets: AssetManager, assetPath: String, destFile: File) {
        destFile.parentFile?.mkdirs()
        assets.open(assetPath).use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    output.write(buffer, 0, count)
                }
                output.flush()
            }
        }
    }
}
