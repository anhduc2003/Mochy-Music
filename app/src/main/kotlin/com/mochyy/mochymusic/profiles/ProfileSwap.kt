// ProfileSwap.kt

package com.mochyy.mochymusic.profiles

import android.app.Application
import android.content.Context
import android.util.Log
import com.mochyy.mochymusic.importer.transfer.TransferRestore
import com.mochyy.mochymusic.utils.isMainProcess
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

// moves one profile's data out of the app's folders and another's in, at the very start of a launch before anything has a file open; see docs/notes/profiles.md
object ProfileSwap {
    private const val Tag = "ProfileSwap"
    private const val NextName = "next.json"
    private const val JournalName = "swap.json"
    private const val TrashName = "trash"
    private const val IconName = "app_icon.xml"

    // the system's own folders, the shared profile folder and a waiting import stay where they are
    private val Fixed = setOf("lib", "code_cache", "profiles")

    /** asks the next start to put [from] away (or throw it out when [drop]) and open [to]; [externalLeftovers] are song folders to delete once it's done */
    fun request(context: Context, from: String, to: String, drop: Boolean, externalLeftovers: List<File> = emptyList()) {
        val json = JSONObject()
            .put("from", from)
            .put("to", to)
            .put("drop", drop)
            .put("leftovers", JSONArray(externalLeftovers.map { it.path }))
        writeAtomically(File(Profiles.root(context), NextName), json.toString())
    }

    /** called first thing in App.attachBaseContext, before any content provider or preference is opened */
    fun applyPending(app: Application) {
        // the crash screen runs in its own process and must never move anything
        if (!isMainProcess(app)) return
        Profiles.load(app)
        val root = Profiles.root(app)
        val journalFile = File(root, JournalName)
        val nextFile = File(root, NextName)
        // a stuck swap finishes first, then the request that arrived while it was stuck: both are whole moves of every
        // folder, so they run one after the other, never at once
        repeat(2) {
            val request = readJson(nextFile)?.let { rebase(it, Profiles.activeId.value) }
            val journal = readJson(journalFile) ?: request?.also {
                // the journal goes down before the request is cleared, so a cut in between still finishes this swap
                writeAtomically(journalFile, it.put("phase", 1).toString())
                nextFile.delete()
            } ?: run {
                // a request that no longer means anything ("leave the profile that was open then", or a delete of one
                // that isn't) is dropped here instead of being applied to the wrong profile
                if (request == null) nextFile.delete()
                return
            }
            val finished = runCatching { swap(app, journal, journalFile) }
                .onFailure { Log.e(Tag, "Couldn't finish switching profiles", it) }
                .isSuccess
            if (!finished) return
            emptyTrashLater(app, journal.optJSONArray("leftovers"))
        }
    }

    /**
     * A request made while an older swap was still unfinished names the profile that was open back then. Where it wanted
     * to go is still what was asked for, so it is rebased onto whichever profile is open now. A delete is never rebased:
     * it names the profile to remove, and removing the wrong one would be worse than the request being lost.
     */
    private fun rebase(request: JSONObject, active: String): JSONObject? {
        val from = request.optString("from")
        val to = request.optString("to")
        return when {
            from == active -> request
            !request.optBoolean("drop") && to != active && Profiles.byId(to) != null -> request.put("from", active)
            else -> null
        }
    }

    private fun swap(app: Application, journal: JSONObject, journalFile: File) {
        if (journal.optString("from") == journal.optString("to")) {
            journalFile.delete()
            return
        }
        // the phase this launch found: undoing every move below puts the folders back exactly as they were, so the
        // journal has to go back to this phase too, or a retry would skip the half it needs to redo
        val startedAt = journal.optInt("phase", 1)
        val data = app.dataDir
        val trash = File(Profiles.root(app), "$TrashName/${System.nanoTime()}")
        val fixed = Fixed + TransferRestore.stagingDir(app).name

        // every move this launch made, newest last, so a failure can put the data back where it was: the app then opens on
        // whole folders instead of half of each, and the journal is left for the next start to try again
        val moved = ArrayList<Pair<File, File>>()
        fun move(entry: File, folder: File) {
            val was = entry.parentFile
            if (!moveInto(entry, folder)) throw IOException("Couldn't move ${entry.name} into ${folder.name}")
            if (was != null) moved += File(folder, entry.name) to was
        }
        try {
            swapFolders(app, journal, journalFile, data, trash, fixed, ::move)
        } catch (error: Throwable) {
            for ((now, was) in moved.asReversed()) {
                if (now.exists() && !File(was, now.name).exists()) moveInto(now, was)
            }
            runCatching { writeAtomically(journalFile, journal.put("phase", startedAt).toString()) }
            throw error
        }
    }

    private fun swapFolders(
        app: Application,
        journal: JSONObject,
        journalFile: File,
        data: File,
        trash: File,
        fixed: Set<String>,
        move: (File, File) -> Unit,
    ) {
        val from = journal.getString("from")
        val to = journal.getString("to")
        val drop = journal.optBoolean("drop")
        val root = Profiles.root(app)

        if (journal.optInt("phase", 1) == 1) {
            // the launcher icon is the phone's, not a profile's, so its setting travels with every switch
            val icon = File(data, "shared_prefs/$IconName")
            if (icon.exists()) icon.copyTo(File(root, IconName), overwrite = true) else File(root, IconName).delete()
            val parked = Profiles.parkedDir(app, from)
            for (entry in data.listFiles().orEmpty()) {
                if (entry.name in fixed) continue
                // nobody's cache is kept: it would grow forever where android can't clear it
                val keep = !drop && entry.name != "cache"
                // one already parked is the real data, and this one what a start after a failed swap made in its place
                val parkedAlready = keep && File(parked, entry.name).exists()
                move(entry, if (keep && !parkedAlready) parked else trash)
            }
            writeAtomically(journalFile, journal.put("phase", 2).toString())
        }

        val waiting = Profiles.parkedDir(app, to)
        for (entry in waiting.listFiles().orEmpty()) {
            // anything here of the same name was made by a start that came before this swap finished, the parked one is real
            File(data, entry.name).takeIf { it.exists() }?.let { move(it, trash) }
            move(entry, data)
        }
        waiting.delete()
        File(root, IconName).takeIf { it.exists() }?.copyTo(File(data, "shared_prefs/$IconName").apply { parentFile?.mkdirs() }, overwrite = true)

        if (drop) {
            Profiles.remove(app, from)
            Profiles.deleteAvatars(app, from)
        }
        Profiles.setActive(app, to)
        journalFile.delete()
    }

    // a rename inside the app's own storage: instant, even for gigabytes of downloads; it never deletes, a clash is sorted out by the caller
    private fun moveInto(entry: File, folder: File): Boolean {
        folder.mkdirs()
        if (entry.renameTo(File(folder, entry.name))) return true
        Log.w(Tag, "Couldn't move ${entry.name} into ${folder.name}")
        return false
    }

    // thrown out data and a deleted profile's songs on a card go away in the background, the app starts without waiting for them
    private fun emptyTrashLater(context: Context, leftovers: JSONArray?) {
        val folders = buildList {
            add(File(Profiles.root(context), TrashName))
            leftovers?.let { for (i in 0 until it.length()) add(File(it.optString(i))) }
        }
        Thread({ folders.forEach { runCatching { it.deleteRecursively() } } }, "ProfileTrash").apply {
            priority = Thread.MIN_PRIORITY
            isDaemon = true
            start()
        }
    }

    /** deletes a closed profile's own folders; the same quiet thread does the work */
    fun deleteParked(context: Context, id: String, externalLeftovers: List<File>) {
        val trash = File(Profiles.root(context), "$TrashName/${System.nanoTime()}")
        Profiles.parkedDir(context, id).takeIf { it.exists() }?.let { moveInto(it, trash) }
        Profiles.deleteAvatars(context, id)
        emptyTrashLater(context, JSONArray(externalLeftovers.map { it.path }))
    }

    private fun readJson(file: File): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()
}
