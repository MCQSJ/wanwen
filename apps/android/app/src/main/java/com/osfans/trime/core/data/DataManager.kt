/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

import android.content.res.AssetManager
import android.os.Build
import com.osfans.trime.core.CoreHost
import com.osfans.trime.util.FileUtils
import com.osfans.trime.util.appContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {
    private const val DATA_CHECKSUMS_NAME = "checksums.json"
    private const val DEPLOYED_SHARED_DIGEST_NAME = "deployed_shared_digest.txt"
    private const val PENDING_DICT_DEPLOY_NAME = "pending_dict_deploy.flag"

    private val lock = ReentrantLock()

    private val json by lazy { Json }

    private fun deserializeDataChecksums(raw: String): DataChecksums = json.decodeFromString<DataChecksums>(raw)

    private fun serializeDataChecksums(checksums: DataChecksums): String = json.encodeToString(checksums)

    // If Android version supports direct boot, we put the hierarchy in device encrypted storage
    // instead of credential encrypted storage so that data can be accessed before user unlock
    private val dataDir: File =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Timber.d("Using device protected storage")
            appContext.createDeviceProtectedStorageContext().dataDir
        } else {
            File(appContext.applicationInfo.dataDir)
        }

    private fun AssetManager.dataChecksums(): DataChecksums = open(DATA_CHECKSUMS_NAME)
        .bufferedReader()
        .use { it.readText() }
        .let { deserializeDataChecksums(it) }

    private val externalFilesDir get() = CoreHost.externalFilesDirProvider()

    val sharedDataDir = File(externalFilesDir, "shared").also { it.mkdirs() }
    val userDataDir = File(externalFilesDir, "rime").also { it.mkdirs() }

    val prebuiltDataDir = File(sharedDataDir, "build")
    val stagingDir = File(userDataDir, "build")

    /**
     * Return the absolute path of the compiled config file
     * based on given resource id.
     *
     * @param resourceId usually equals the config file name without the extension
     * @return the absolute path of the compiled config file
     */
    @JvmStatic
    fun resolveDeployedResourcePath(resourceId: String): String {
        val defaultPath = File(stagingDir, "$resourceId.yaml")
        if (!defaultPath.exists()) {
            val fallbackPath = File(prebuiltDataDir, "$resourceId.yaml")
            if (fallbackPath.exists()) return fallbackPath.absolutePath
        }
        return defaultPath.absolutePath
    }

    fun sync() = lock.withLock {
        val destChecksumsFile = File(dataDir, DATA_CHECKSUMS_NAME)
        val oldChecksums =
            destChecksumsFile
                .runCatching { deserializeDataChecksums(bufferedReader().use { it.readText() }) }
                .getOrElse { DataChecksums("", emptyMap()) }

        val newChecksums = appContext.assets.dataChecksums()

        DataDiff.diff(oldChecksums, newChecksums).sortedByDescending { it.ordinal }.forEach {
            Timber.d("Diff: $it")
            when (it) {
                is DataDiff.CreateFile,
                is DataDiff.UpdateFile,
                -> appContext.assets.copyFile(it.path)

                is DataDiff.DeleteDir,
                is DataDiff.DeleteFile,
                -> removePath(it.path).getOrThrow()
            }
        }

        destChecksumsFile.bufferedWriter().use {
            it.write(serializeDataChecksums(newChecksums))
        }

        Timber.d("Synced!")
    }

    /**
     * True whenever bundled shared YAML configs or dicts differ from the
     * snapshot recorded after the last successful `Rime.deploy()` (survives `startRime(false)`
     * calling [sync] before MainActivity runs and survives mid-deploy kills).
     */
    fun hasPendingSharedAssetDeploy(): Boolean = lock.withLock {
        runCatching {
            val current = DataDiff.sharedAssetsDigest(appContext.assets.dataChecksums())
            if (current.isEmpty()) return@withLock false
            val marker = File(dataDir, DEPLOYED_SHARED_DIGEST_NAME)
            val deployed = if (marker.isFile) marker.readText().trim() else ""
            current != deployed
        }.getOrDefault(false)
    }

    /** Persist current bundled `shared` digest after a successful `Rime.deploy()`. */
    fun markSharedAssetsDeployed() = lock.withLock {
        runCatching {
            val current = DataDiff.sharedAssetsDigest(appContext.assets.dataChecksums())
            if (current.isEmpty()) return@withLock
            val marker = File(dataDir, DEPLOYED_SHARED_DIGEST_NAME)
            marker.parentFile?.mkdirs()
            marker.writeText(current)
        }.onFailure { Timber.w(it, "failed to record deployed shared asset digest") }
    }

    /** Record that validated dict changes on disk still need a successful `Rime.deploy()`. */
    fun markPendingDictDeploy(): Unit = lock.withLock {
        runCatching {
            val marker = File(dataDir, PENDING_DICT_DEPLOY_NAME)
            marker.parentFile?.mkdirs()
            marker.writeText(System.currentTimeMillis().toString())
        }.onFailure { Timber.w(it, "failed to mark pending dict deploy") }
    }

    /** True if an earlier deferred dict update has not yet completed a successful `Rime.deploy()`. */
    fun hasPendingDictDeploy(): Boolean = lock.withLock {
        runCatching { File(dataDir, PENDING_DICT_DEPLOY_NAME).isFile }.getOrDefault(false)
    }

    /** Clear the deferred dict deploy marker strictly after a successful `Rime.deploy()`. */
    fun clearPendingDictDeploy(): Unit = lock.withLock {
        runCatching {
            val marker = File(dataDir, PENDING_DICT_DEPLOY_NAME)
            if (marker.exists()) marker.delete()
        }.onFailure { Timber.w(it, "failed to clear pending dict deploy") }
    }

    private fun AssetManager.copyFile(filename: String) {
        open(filename).use { i ->
            File(externalFilesDir, filename)
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { o -> i.copyTo(o) }
        }
    }

    private fun removePath(path: String) = FileUtils.delete(externalFilesDir.resolve(path))
}
