package com.js8call.example.training

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File

/**
 * The scenarios the trainee can pick: those that ship with the app (assets/training/) and those
 * imported from a file (kept in the app's own storage, so the original can be deleted).
 */
object ScenarioLibrary {
    private const val TAG = "ScenarioLibrary"
    private const val ASSET_DIR = "training"
    private const val IMPORT_DIR = "training"

    data class Entry(val scenario: Scenario, val imported: Boolean)

    /** Every scenario that reads cleanly; a broken file is logged and left out. */
    fun all(context: Context): List<Entry> {
        val bundled = runCatching { context.assets.list(ASSET_DIR).orEmpty().toList() }.getOrDefault(emptyList())
            .filter { it.endsWith(".json") }
            .sorted()
            .mapNotNull { name ->
                read("asset $name") { context.assets.open("$ASSET_DIR/$name").use { it.readBytes() } }
                    ?.let { Entry(it, imported = false) }
            }
        val imported = importDir(context).listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .sortedBy { it.name }
            .mapNotNull { f -> read("imported ${f.name}") { f.readBytes() }?.let { Entry(it, imported = true) } }
        // An imported scenario with a bundled one's id replaces it (an author testing a new draft).
        val importedIds = imported.map { it.scenario.id }.toSet()
        return bundled.filterNot { it.scenario.id in importedIds } + imported
    }

    fun find(context: Context, id: String): Scenario? = all(context).firstOrNull { it.scenario.id == id }?.scenario

    /**
     * Copy a scenario file the trainee picked into the app. Returns the scenario, or throws
     * [ScenarioException] with what is wrong with it.
     */
    fun import(context: Context, uri: Uri): Scenario {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = input.readNBytesCompat(ScenarioParser.MAX_BYTES + 1)
            if (buf.size > ScenarioParser.MAX_BYTES) throw ScenarioException(listOf("the file is over 4 MB"))
            buf
        } ?: throw ScenarioException(listOf("the file couldn't be opened"))
        val scenario = ScenarioParser.parse(String(bytes, Charsets.UTF_8))
        File(importDir(context), "${scenario.id}.json").writeBytes(bytes)
        return scenario
    }

    /** Remove an imported scenario (bundled ones stay). */
    fun delete(context: Context, id: String): Boolean = File(importDir(context), "$id.json").delete()

    private fun importDir(context: Context) = File(context.filesDir, IMPORT_DIR).apply { mkdirs() }

    private fun read(what: String, bytes: () -> ByteArray): Scenario? = try {
        ScenarioParser.parse(String(bytes(), Charsets.UTF_8))
    } catch (e: ScenarioException) {
        Log.w(TAG, "$what can't be played: ${e.problems.firstOrNull()}")
        null
    } catch (e: java.io.IOException) {
        Log.w(TAG, "$what can't be read", e)
        null
    }

    /** InputStream.readNBytes is API 33+; minSdk is 26. */
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(chunk, 0, minOf(chunk.size, limit - out.size()))
            if (n < 0) break
            out.write(chunk, 0, n)
        }
        return out.toByteArray()
    }
}
